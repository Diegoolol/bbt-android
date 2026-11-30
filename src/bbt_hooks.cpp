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

// ---- Aviso de Xbox Live: lo marca el hook de sub_821F63F0 (más abajo) ----
namespace bbt_live {
inline int64_t AhoraMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch()).count();
}
std::atomic<int64_t> g_ultimo_ms{0};
std::atomic<int64_t> g_inicio_ms{0};    // cuándo apareció el aviso esta vez   // última vez que se dibujó la primera línea del aviso
}

VirtualPad Read() {
  VirtualPad pad;
  AddKeyboard(pad);
  AddTouch(pad);
  AddGamepad(pad);
  // Aviso de Xbox Live en pantalla: aceptarlo pulsando y soltando A (2 lecturas sí, 2 no).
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

// ===== BBT: perfilador por muestreo interno (diagnóstico de uso de CPU) =====
// Android bloquea simpleperf en este teléfono; esto muestrea los hilos desde dentro del proceso.
// Se activa con --bbt_profile_seconds=N (0 = desactivado).
#if defined(__ANDROID__)
#include <dirent.h>
#include <dlfcn.h>
#include <signal.h>
#include <sys/syscall.h>
#include <ucontext.h>
#include <unistd.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <fstream>
#include <map>
#include <string>
#include <thread>
#include <vector>
#include <rex/cvar.h>
#include <rex/logging.h>

REXCVAR_DEFINE_INT32(bbt_profile_seconds, 0, "BBT",
                     "Perfilar SDLThread, Main XThread y GPU Commands durante N segundos (0 = no)");

namespace bbt_prof {
constexpr size_t kMax = 1 << 16;
constexpr int kDepth = 8;
constexpr uint64_t kAddrMask = 0x0000FFFFFFFFFFFFull;  // quitar la firma PAC de las direcciones
struct Sample { uint64_t pc; uint64_t ret[kDepth]; int32_t tid; };
Sample g_samples[kMax];
std::atomic<size_t> g_count{0};

// Recorre la cadena de marcos (x29) para obtener hasta kDepth direcciones de retorno.
void Handler(int, siginfo_t*, void* uctx) {
  auto* uc = static_cast<ucontext_t*>(uctx);
  size_t i = g_count.fetch_add(1, std::memory_order_relaxed);
  if (i >= kMax) return;
  Sample& smp = g_samples[i];
  smp.tid = int32_t(gettid());
  smp.pc = uc->uc_mcontext.pc;
  smp.ret[0] = uc->uc_mcontext.regs[30] & kAddrMask;
  const uint64_t sp = uc->uc_mcontext.sp;
  uint64_t fp = uc->uc_mcontext.regs[29];
  for (int d = 1; d < kDepth; ++d) smp.ret[d] = 0;
  for (int d = 1; d < kDepth; ++d) {
    if (fp < sp || fp > sp + (256u << 10) || (fp & 7)) break;  // fuera de la pila: parar
    const uint64_t* frame = reinterpret_cast<const uint64_t*>(fp);
    smp.ret[d] = frame[1] & kAddrMask;
    const uint64_t next = frame[0];
    if (next <= fp) break;
    fp = next;
  }
}

std::string ThreadName(int tid) {
  std::ifstream f("/proc/self/task/" + std::to_string(tid) + "/comm");
  std::string s;
  std::getline(f, s);
  return s;
}

std::vector<std::pair<int, std::string>> FindThreads() {
  std::vector<std::pair<int, std::string>> out;
  DIR* d = opendir("/proc/self/task");
  if (!d) return out;
  while (dirent* e = readdir(d)) {
    int tid = atoi(e->d_name);
    if (tid <= 0) continue;
    std::string n = ThreadName(tid);
    if (n.rfind("SDLThread", 0) == 0 || n.rfind("Main XThread", 0) == 0 ||
        n.rfind("GPU Commands", 0) == 0)
      out.emplace_back(tid, n);
  }
  closedir(d);
  return out;
}

// "libX.so+0xOFFSET": desplazamiento dentro del archivo, para traducirlo con llvm-addr2line.
std::string Describe(uint64_t addr) {
  Dl_info info{};
  if (dladdr(reinterpret_cast<void*>(addr), &info) && info.dli_fname) {
    const char* base = strrchr(info.dli_fname, '/');
    base = base ? base + 1 : info.dli_fname;
    char buf[300];
    snprintf(buf, sizeof buf, "%s+0x%llx", base,
             (unsigned long long)(addr - reinterpret_cast<uint64_t>(info.dli_fbase)));
    return buf;
  }
  char buf[32];
  snprintf(buf, sizeof buf, "0x%llx", (unsigned long long)addr);
  return buf;
}

void ReportStacks(int tid, int total) {
  std::map<std::vector<uint64_t>, int> stacks;
  const size_t n = std::min(g_count.load(), kMax);
  for (size_t i = 0; i < n; ++i) {
    if (g_samples[i].tid != tid) continue;
    std::vector<uint64_t> key{g_samples[i].pc & ~uint64_t(0xFF)};
    for (int d = 0; d < kDepth; ++d) key.push_back(g_samples[i].ret[d]);
    ++stacks[key];
  }
  std::vector<std::pair<int, const std::vector<uint64_t>*>> v;
  for (auto& [k, c] : stacks) v.emplace_back(c, &k);
  std::sort(v.begin(), v.end(), [](auto& a, auto& b) { return a.first > b.first; });
  for (size_t i = 0; i < v.size() && i < 10; ++i) {
    std::string line;
    for (uint64_t a : *v[i].second) {
      if (!a) break;
      if (!line.empty()) line += " < ";
      line += Describe(a);
    }
    REXLOG_INFO("BBT perf   PILA {:5.1f}%  {}", 100.0 * v[i].first / total, line);
  }
}

void Run() {
  std::this_thread::sleep_for(std::chrono::seconds(10));  // esperar a que el juego arranque
  const int seconds = REXCVAR_GET(bbt_profile_seconds);
  if (seconds <= 0) return;
  auto threads = FindThreads();
  struct sigaction sa{};
  sa.sa_sigaction = Handler;
  sa.sa_flags = SA_SIGINFO | SA_RESTART;
  sigemptyset(&sa.sa_mask);
  sigaction(SIGPROF, &sa, nullptr);
  REXLOG_INFO("BBT perf: muestreando {} hilos durante {} s", threads.size(), seconds);
  const pid_t pid = getpid();
  const auto end = std::chrono::steady_clock::now() + std::chrono::seconds(seconds);
  while (std::chrono::steady_clock::now() < end && g_count.load() < kMax) {
    for (auto& t : threads) syscall(SYS_tgkill, pid, t.first, SIGPROF);
    std::this_thread::sleep_for(std::chrono::milliseconds(1));
  }
  signal(SIGPROF, SIG_IGN);
  std::this_thread::sleep_for(std::chrono::milliseconds(50));
  const size_t n = std::min(g_count.load(), kMax);
  for (auto& t : threads) {
    int total = 0;
    for (size_t i = 0; i < n; ++i) total += (g_samples[i].tid == t.first);
    if (!total) continue;
    REXLOG_INFO("BBT perf: hilo '{}' ({} muestras)", t.second, total);
    ReportStacks(t.first, total);
  }
  REXLOG_INFO("BBT perf: fin");
}

// Arranca al cargar libmain.so; Run() espera y no hace nada si la opción vale 0.
[[maybe_unused]] const int g_start = (std::thread(Run).detach(), 0);
}  // namespace bbt_prof
#endif
// ===== fin BBT =====



// ===== BBT: aceptar automáticamente el aviso de Xbox Live =====
// El aviso ("no estás conectado a Xbox LIVE, tu ranking no se guardará") es la ventana emergente de
// tipo 2 (campo +20 del objeto). sub_821F63F0 la dibuja en cada fotograma y añade su primera línea
// (texto 77) llamando a sub_821AE6F8 desde 0x821F6A10, con el objeto en r29.
// Al aceptar "jugar sin iniciar sesión" (opción 1), el manejador del juego (sub_821F7AD8, caso 2)
// llama al método 5 del objeto (sub_821F6388), pone el tipo a 11 y llama a sub_8220B958 con el
// valor de 0x82514E2C. Hacemos lo mismo en cuanto aparece el aviso, sin pulsaciones.
REXCVAR_DEFINE_BOOL(bbt_skip_live_warning, true, "BBT",
                    "Elegir 'jugar sin iniciar sesión' automáticamente en el aviso de Xbox Live");
REX_HOOK_RAW(sub_821AE6F8) {
  const bool es_aviso = uint32_t(ctx.lr) == 0x821F6A10u;
  const uint32_t obj = ctx.r29.u32;          // objeto de la ventana emergente
  __imp__sub_821AE6F8(ctx, base);            // dibujar la línea con normalidad
  if (es_aviso && obj && REXCVAR_GET(bbt_skip_live_warning) && REX_LOAD_U32(obj + 20) == 2) {
    const PPCContext guardado = ctx;         // estamos en medio de sub_821F63F0: no tocar sus registros
    ctx.r3.u64 = obj;
    __imp__sub_821F6388(ctx, base);          // método 5 del objeto
    REX_STORE_U32(obj + 20, 11);             // tipo de ventana = 11
    ctx.r3.u64 = REX_LOAD_U32(0x82514E2Cu);
    __imp__sub_8220B958(ctx, base);
    ctx = guardado;
    REXLOG_INFO("BBT: aviso de Xbox Live omitido ('jugar sin iniciar sesión')");
  }
}
// ===== fin BBT =====
