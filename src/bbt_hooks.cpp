// bbt - ReXGlue Recompiled Project

#include "generated/default/bbt_funcs.h"

#include <rex/hook.h>

// Hilo "SenStats Background Thread" (estadísticas en línea, servicio ya inexistente).
// El original devuelve 1 sin hacer nada cuando su bandera de activación (0x8254584D)
// vale 0. Forzamos siempre ese camino para que el hilo termine al arrancar.
REX_STUB_RETURN(sub_82446648, 1)

#if defined(__linux__) && defined(__x86_64__) && !defined(__ANDROID__)
// ===== Plan B: salida de hilos sin excepciones de C++ =====
// En Linux, rex::ThreadStop no puede atravesar el código en .ltext (modelo de código
// grande): el recorrido de excepciones se corta y el programa aborta. En su lugar,
// volvemos a la entrada del hilo con longjmp y retornamos normalmente a
// KernelThread::Execute, que toma r3 como código de salida y llama a Finish().
#include <csetjmp>
#include <cstdio>
#include <dlfcn.h>

namespace {
thread_local std::jmp_buf* g_thread_exit_jmp = nullptr;
thread_local uint32_t g_thread_exit_code = 0;
}  // namespace

REX_EXTERN(__imp__sub_822D92F8);

// Entrada de los hilos del juego (la llama directamente KernelThread::Execute).
REX_HOOK_RAW(sub_822D92F8) {
  std::jmp_buf buf;
  std::jmp_buf* prev = g_thread_exit_jmp;
  g_thread_exit_jmp = &buf;
  if (setjmp(buf) == 0) {
    __imp__sub_822D92F8(ctx, base);
  } else {
    ctx.r3.u64 = g_thread_exit_code;
  }
  g_thread_exit_jmp = prev;
}

// Reemplazo de ExTerminateThread del SDK.
extern "C" void __imp__ExTerminateThread(PPCContext& ctx, uint8_t* base) {
  if (g_thread_exit_jmp) {
    g_thread_exit_code = ctx.r3.u32;
    std::fprintf(stderr, "[BBT] ExTerminateThread(%u): salida por longjmp\n", g_thread_exit_code);
    std::longjmp(*g_thread_exit_jmp, 1);
  }
  // Hilo que no entró por sub_822D92F8: usar la implementación original del SDK.
  using Fn = void (*)(PPCContext&, uint8_t*);
  static Fn original = reinterpret_cast<Fn>(dlsym(RTLD_NEXT, "__imp__ExTerminateThread"));
  original(ctx, base);
}

#endif  // !_WIN32

// ===== Controles táctiles (Android): estado que envía TouchControlsView =====
#if defined(__ANDROID__)
#include <jni.h>
#include <atomic>
namespace bbt_touch {
std::atomic<uint32_t> g_buttons{0};
std::atomic<int32_t> g_lx{0}, g_ly{0}, g_rx{0}, g_ry{0};
}  // namespace bbt_touch

extern "C" JNIEXPORT void JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeSetTouchState(JNIEnv*, jclass, jint buttons,
                                                          jfloat lx, jfloat ly, jfloat rx, jfloat ry) {
  bbt_touch::g_buttons.store(static_cast<uint32_t>(buttons), std::memory_order_relaxed);
  bbt_touch::g_lx.store(static_cast<int32_t>(lx * 32767.0f), std::memory_order_relaxed);
  bbt_touch::g_ly.store(static_cast<int32_t>(ly * 32767.0f), std::memory_order_relaxed);
  bbt_touch::g_rx.store(static_cast<int32_t>(rx * 32767.0f), std::memory_order_relaxed);
  bbt_touch::g_ry.store(static_cast<int32_t>(ry * 32767.0f), std::memory_order_relaxed);
}
#endif

// ===== Entrada: mando virtual de Xbox 360 =====
// Varias fuentes (teclado en PC, botones táctiles en Android, mandos reales)
// escriben en un mando virtual; XamInputGetState se lo entrega al juego.
#include <SDL3/SDL.h>
#include <algorithm>
#include <cstring>

namespace bbt_input {

enum : uint16_t {
  kDpadUp = 0x0001, kDpadDown = 0x0002, kDpadLeft = 0x0004, kDpadRight = 0x0008,
  kStart = 0x0010, kBack = 0x0020, kLThumb = 0x0040, kRThumb = 0x0080,
  kLB = 0x0100, kRB = 0x0200, kA = 0x1000, kB = 0x2000, kX = 0x4000, kY = 0x8000,
};

struct VirtualPad {
  uint16_t buttons = 0;
  uint8_t lt = 0, rt = 0;
  int32_t lx = 0, ly = 0, rx = 0, ry = 0;  // se recortan a 16 bits al entregarlos
  bool operator==(const VirtualPad&) const = default;
};

// ---- Fuente 1: teclado (desarrollo y pruebas en PC) ----
struct KeyBinding { SDL_Scancode key; uint16_t button; };
constexpr KeyBinding kKeyBindings[] = {
  {SDL_SCANCODE_UP, kDpadUp},     {SDL_SCANCODE_DOWN, kDpadDown},
  {SDL_SCANCODE_LEFT, kDpadLeft}, {SDL_SCANCODE_RIGHT, kDpadRight},
  {SDL_SCANCODE_RETURN, kStart},  {SDL_SCANCODE_BACKSPACE, kBack},
  {SDL_SCANCODE_Z, kA}, {SDL_SCANCODE_C, kB}, {SDL_SCANCODE_X, kX}, {SDL_SCANCODE_V, kY},
  {SDL_SCANCODE_A, kLB}, {SDL_SCANCODE_S, kRB},
};

void AddKeyboard(VirtualPad& pad) {
  const bool* k = SDL_GetKeyboardState(nullptr);
  if (!k) return;
  for (const auto& b : kKeyBindings)
    if (k[b.key]) pad.buttons |= b.button;
  if (k[SDL_SCANCODE_RIGHT]) pad.lx += 32767;
  if (k[SDL_SCANCODE_LEFT])  pad.lx -= 32767;
  if (k[SDL_SCANCODE_UP])    pad.ly += 32767;
  if (k[SDL_SCANCODE_DOWN])  pad.ly -= 32767;
  if (k[SDL_SCANCODE_Q]) pad.lt = 255;
  if (k[SDL_SCANCODE_W]) pad.rt = 255;
}

// ---- Fuente 2: controles táctiles (Android) ----
// Aquí se sumarán los botones en pantalla y el joystick táctil.
void AddTouch(VirtualPad& pad) {
#if defined(__ANDROID__)
  const uint32_t b = bbt_touch::g_buttons.load(std::memory_order_relaxed);
  pad.buttons |= static_cast<uint16_t>(b & 0xFFFF);
  if (b & 0x10000) pad.lt = 255;   // LT (bit propio de TouchControlsView)
  if (b & 0x20000) pad.rt = 255;   // RT
  pad.lx += bbt_touch::g_lx.load(std::memory_order_relaxed);
  pad.ly += bbt_touch::g_ly.load(std::memory_order_relaxed);
  pad.rx += bbt_touch::g_rx.load(std::memory_order_relaxed);   // cámara
  pad.ry += bbt_touch::g_ry.load(std::memory_order_relaxed);
#else
  (void)pad;
#endif
}

// ---- Fuente 3: mando real (USB o Bluetooth), vía SDL3 ----
SDL_Gamepad* g_gamepad = nullptr;
uint32_t g_gamepad_retry = 0;

void AddGamepad(VirtualPad& pad) {
  static const bool sdl_ready = SDL_InitSubSystem(SDL_INIT_GAMEPAD);
  if (!sdl_ready) return;
  if (g_gamepad && !SDL_GamepadConnected(g_gamepad)) {
    SDL_CloseGamepad(g_gamepad);
    g_gamepad = nullptr;
  }
  if (!g_gamepad) {
    if (g_gamepad_retry++ % 60 != 0) return;  // buscar un mando ~1 vez por segundo
    int count = 0;
    SDL_JoystickID* ids = SDL_GetGamepads(&count);
    if (ids) {
      if (count > 0) g_gamepad = SDL_OpenGamepad(ids[0]);
      SDL_free(ids);
    }
    if (!g_gamepad) return;
  }
  struct Map { SDL_GamepadButton sdl; uint16_t xinput; };
  static constexpr Map kMap[] = {
    {SDL_GAMEPAD_BUTTON_SOUTH, kA}, {SDL_GAMEPAD_BUTTON_EAST, kB},
    {SDL_GAMEPAD_BUTTON_WEST, kX},  {SDL_GAMEPAD_BUTTON_NORTH, kY},
    {SDL_GAMEPAD_BUTTON_LEFT_SHOULDER, kLB}, {SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER, kRB},
    {SDL_GAMEPAD_BUTTON_BACK, kBack}, {SDL_GAMEPAD_BUTTON_START, kStart},
    {SDL_GAMEPAD_BUTTON_LEFT_STICK, kLThumb}, {SDL_GAMEPAD_BUTTON_RIGHT_STICK, kRThumb},
    {SDL_GAMEPAD_BUTTON_DPAD_UP, kDpadUp}, {SDL_GAMEPAD_BUTTON_DPAD_DOWN, kDpadDown},
    {SDL_GAMEPAD_BUTTON_DPAD_LEFT, kDpadLeft}, {SDL_GAMEPAD_BUTTON_DPAD_RIGHT, kDpadRight},
  };
  for (const Map& m : kMap)
    if (SDL_GetGamepadButton(g_gamepad, m.sdl)) pad.buttons |= m.xinput;
  // En SDL el eje Y crece hacia abajo; en XInput, hacia arriba.
  pad.lx += SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_LEFTX);
  pad.ly -= SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_LEFTY);
  pad.rx += SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_RIGHTX);
  pad.ry -= SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_RIGHTY);
  auto trigger = [](int v) { return uint8_t(std::clamp(v, 0, 32767) * 255 / 32767); };
  pad.lt = std::max(pad.lt, trigger(SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_LEFT_TRIGGER)));
  pad.rt = std::max(pad.rt, trigger(SDL_GetGamepadAxis(g_gamepad, SDL_GAMEPAD_AXIS_RIGHT_TRIGGER)));
}

VirtualPad Read() {
  VirtualPad pad;
  AddKeyboard(pad);
  AddTouch(pad);
  AddGamepad(pad);
  return pad;
}

inline int16_t Clamp16(int32_t v) { return static_cast<int16_t>(std::clamp(v, -32768, 32767)); }
inline void Store16(uint8_t* p, uint16_t v) { v = __builtin_bswap16(v); std::memcpy(p, &v, 2); }
inline void Store32(uint8_t* p, uint32_t v) { v = __builtin_bswap32(v); std::memcpy(p, &v, 4); }

}  // namespace bbt_input

// XamInputGetState(user_index = r3, flags = r4, XINPUT_STATE* = r5)
extern "C" void __imp__XamInputGetState(PPCContext& ctx, uint8_t* base) {
  using namespace bbt_input;
  constexpr uint32_t kErrorSuccess = 0, kErrorDeviceNotConnected = 0x48F;

  const uint32_t user = ctx.r3.u32;
  const uint32_t state_addr = ctx.r5.u32;
  if (user != 0 || state_addr == 0) {  // solo el jugador 1 tiene mando
    ctx.r3.u64 = kErrorDeviceNotConnected;
    return;
  }

  static uint32_t packet = 0;
  static VirtualPad last;
  const VirtualPad pad = Read();
  if (!(pad == last)) { last = pad; ++packet; }  // el juego detecta cambios por este contador

  // XINPUT_STATE en memoria de la 360 (big-endian):
  // +0 paquete | +4 botones | +6 LT | +7 RT | +8 LX | +10 LY | +12 RX | +14 RY
  uint8_t* s = base + state_addr;
  Store32(s + 0, packet);
  Store16(s + 4, pad.buttons);
  s[6] = pad.lt;
  s[7] = pad.rt;
  Store16(s + 8,  static_cast<uint16_t>(Clamp16(pad.lx)));
  Store16(s + 10, static_cast<uint16_t>(Clamp16(pad.ly)));
  Store16(s + 12, static_cast<uint16_t>(Clamp16(pad.rx)));
  Store16(s + 14, static_cast<uint16_t>(Clamp16(pad.ry)));

  ctx.r3.u64 = kErrorSuccess;
}
