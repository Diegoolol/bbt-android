#include <iterator>
#include <filesystem>
#if defined(__ANDROID__)
#include <android/log.h>
#endif
#include <ctime>
#include "bbt_lua.h"   // BBT_LUA
#include <rex/kernel/xam/module.h>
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
std::atomic<uint32_t> g_retenidos{0};          // BBT_TOQUES_CORTOS: pulsados hace poco (aunque ya se soltaran)
std::atomic<int64_t> g_retenidos_hasta{0};
std::atomic<int32_t> g_lx{0}, g_ly{0}, g_rx{0}, g_ry{0};
}  // namespace bbt_touch

// Pausa pedida: al pulsar Start (botón de pausa táctil) en partida, los controles pasan a los de pausa al instante,
// sin esperar a que el juego dibuje su menú (lo usa nativeGetContext; 0,8 s como mucho).
namespace bbt_pausa {
std::atomic<int64_t> pedida{0};
std::atomic<int> ctx{0};   // último contexto devuelto a los controles
inline int64_t Ms() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}
}  // namespace bbt_pausa

extern "C" JNIEXPORT void JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeSetTouchState(JNIEnv*, jclass, jint buttons,
                                                          jfloat lx, jfloat ly, jfloat rx, jfloat ry) {
  if ((buttons & 0x0010) && bbt_pausa::ctx.load(std::memory_order_relaxed) == 0)
    bbt_pausa::pedida.store(bbt_pausa::Ms(), std::memory_order_relaxed);
  {   // BBT_TOQUES_CORTOS: cada botón recién pulsado se retiene 50 ms (el juego lee el mando una vez por fotograma,
      // ~16 ms; un toque más corto se perdía: p. ej., la pausa no se abría pero salían sus botones).
    const uint32_t nuevos = static_cast<uint32_t>(buttons) & ~bbt_touch::g_buttons.load(std::memory_order_relaxed);
    if (nuevos) {
      bbt_touch::g_retenidos.fetch_or(nuevos, std::memory_order_relaxed);
      bbt_touch::g_retenidos_hasta.store(bbt_pausa::Ms() + 50, std::memory_order_relaxed);
    }
  }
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
  uint32_t b = bbt_touch::g_buttons.load(std::memory_order_relaxed);
  if (const uint32_t r = bbt_touch::g_retenidos.load(std::memory_order_relaxed)) {   // BBT_TOQUES_CORTOS
    const int64_t ahora = std::chrono::duration_cast<std::chrono::milliseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    if (ahora < bbt_touch::g_retenidos_hasta.load(std::memory_order_relaxed)) b |= r;
    else bbt_touch::g_retenidos.store(0, std::memory_order_relaxed);
  }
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

// ---- Fuente 3: mandos reales (USB o Bluetooth), vía SDL3. Hasta cuatro, en orden de conexión ----
// Cada mando nuevo ocupa el primer hueco libre; si se desconecta uno, los demás conservan su hueco
// (y su jugador).
SDL_Gamepad* g_gamepads[4] = {nullptr, nullptr, nullptr, nullptr};
uint32_t g_gamepad_retry = 0;

void ActualizarMandos() {
  static const bool sdl_ready = SDL_InitSubSystem(SDL_INIT_GAMEPAD);
  if (!sdl_ready) return;
  for (auto& g : g_gamepads)
    if (g && !SDL_GamepadConnected(g)) {
      SDL_CloseGamepad(g);
      g = nullptr;
    }
  if (g_gamepad_retry++ % 60 != 0) return;  // buscar mandos nuevos de vez en cuando
  int count = 0;
  SDL_JoystickID* ids = SDL_GetGamepads(&count);
  if (!ids) return;
  for (int i = 0; i < count; ++i) {
    bool abierto = false;
    for (SDL_Gamepad* g : g_gamepads)
      if (g && SDL_GetGamepadID(g) == ids[i]) abierto = true;
    if (abierto) continue;
    for (auto& g : g_gamepads)
      if (!g) {
        g = SDL_OpenGamepad(ids[i]);
        if (g) REXLOG_INFO("BBT: mando conectado en el hueco {}", &g - g_gamepads);
        break;
      }
  }
  SDL_free(ids);
}

void AddGamepad(VirtualPad& pad, SDL_Gamepad* gp) {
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
    if (SDL_GetGamepadButton(gp, m.sdl)) pad.buttons |= m.xinput;
  // En SDL el eje Y crece hacia abajo; en XInput, hacia arriba.
  pad.lx += SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_LEFTX);
  pad.ly -= SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_LEFTY);
  pad.rx += SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_RIGHTX);
  pad.ry -= SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_RIGHTY);
  auto trigger = [](int v) { return uint8_t(std::clamp(v, 0, 32767) * 255 / 32767); };
  pad.lt = std::max(pad.lt, trigger(SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_LEFT_TRIGGER)));
  pad.rt = std::max(pad.rt, trigger(SDL_GetGamepadAxis(gp, SDL_GAMEPAD_AXIS_RIGHT_TRIGGER)));
}

// ---- Aviso de Xbox Live: lo marca el hook de sub_821F63F0 (más abajo) ----
namespace bbt_live {
inline int64_t AhoraMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch()).count();
}
std::atomic<int64_t> g_ultimo_ms{0};
std::atomic<uint32_t> g_ultimos_botones{0};   // botones del mando virtual
std::atomic<int64_t> g_inicio_ms{0};    // cuándo apareció el aviso esta vez   // última vez que se dibujó la primera línea del aviso
}

// Mando de cada jugador (hasta 4):
// - Normal: jugador N = mando del hueco N-1; el jugador 1 suma además el teclado y la pantalla táctil.
// - Táctil + mandos (BBT_MP_TACTIL_MANDO=1): jugador 1 = teclado + pantalla táctil; jugadores 2 a 4 =
//   mandos de los huecos 0 a 2.
VirtualPad Read(uint32_t user, bool& conectado) {
  static const bool tactil_mando = [] {
    const char* v = std::getenv("BBT_MP_TACTIL_MANDO");
    return v && *v == '1';
  }();
  ActualizarMandos();
  VirtualPad pad;
  conectado = false;
  if (user > 3) return pad;
  SDL_Gamepad* gp = nullptr;
  if (tactil_mando) {
    if (user > 0) gp = g_gamepads[user - 1];
  } else {
    gp = g_gamepads[user];
  }
  if (user == 0) {
    AddKeyboard(pad);
    AddTouch(pad);
    conectado = true;   // el jugador 1 siempre existe (pantalla táctil)
  } else {
    conectado = gp != nullptr;
  }
  if (gp) AddGamepad(pad, gp);
  if (user == 0) {
    // Aviso de Xbox Live en pantalla: aceptarlo pulsando y soltando A (2 lecturas sí, 2 no).
    void BbtTituloPulsado();   // definida más abajo (namespace bbt_input)
    if (pad.buttons) BbtTituloPulsado();
    bbt_live::g_ultimos_botones.store(pad.buttons, std::memory_order_relaxed);
  }
  return pad;
}

VirtualPad Read() {
  bool conectado;
  return Read(0, conectado);
}

inline int16_t Clamp16(int32_t v) { return static_cast<int16_t>(std::clamp(v, -32768, 32767)); }
inline void Store16(uint8_t* p, uint16_t v) { v = __builtin_bswap16(v); std::memcpy(p, &v, 2); }
inline void Store32(uint8_t* p, uint32_t v) { v = __builtin_bswap32(v); std::memcpy(p, &v, 4); }

}  // namespace bbt_input

// XamInputGetState(user_index = r3, flags = r4, XINPUT_STATE* = r5)
extern "C" void __imp__XamInputGetState(PPCContext& ctx, uint8_t* base) {
  using namespace bbt_input;
  constexpr uint32_t kErrorSuccess = 0, kErrorDeviceNotConnected = 0x48F;

  uint32_t user = ctx.r3.u32 & 0xFF;
  if (user == 0xFF) user = 0;   // "cualquier jugador": el 1
  const uint32_t state_addr = ctx.r5.u32;
  bool conectado = false;
  const VirtualPad pad = (user < 4 && state_addr) ? Read(user, conectado) : VirtualPad{};
  if (!conectado) {
    ctx.r3.u64 = kErrorDeviceNotConnected;
    return;
  }
  {   // registro: la primera vez que el juego ve a cada jugador
    static bool visto[4] = {};
    if (!visto[user]) {
      visto[user] = true;
      REXLOG_INFO("BBT: el juego lee el mando del jugador {}", user + 1);
    }
  }

  static uint32_t packet[4] = {};
  static VirtualPad last[4];
  if (!(pad == last[user])) { last[user] = pad; ++packet[user]; }  // el juego detecta cambios así
  {   // BBT_LUA2: evento "boton" para los scripts de los mods (solo los cambios)
    static uint16_t prev[4] = {};
    static bool prev_lt[4] = {}, prev_rt[4] = {};
    const uint16_t botones = uint16_t(pad.buttons);
    const bool lt = pad.lt > 128, rt = pad.rt > 128;
    if (bbt_lua::HayEvento("boton")) {
      static const struct { uint16_t bit; const char* nombre; } kBotones[] = {
          {0x1000, "a"}, {0x2000, "b"}, {0x4000, "x"}, {0x8000, "y"}, {0x0100, "lb"}, {0x0200, "rb"},
          {0x0010, "start"}, {0x0020, "back"}, {0x0001, "arriba"}, {0x0002, "abajo"}, {0x0004, "izquierda"},
          {0x0008, "derecha"}, {0x0040, "ls"}, {0x0080, "rs"}};
      const uint16_t cambio = botones ^ prev[user];
      if (cambio)
        for (const auto& k : kBotones)
          if (cambio & k.bit) bbt_lua::Boton(user, k.nombre, (botones & k.bit) != 0);
      if (lt != prev_lt[user]) bbt_lua::Boton(user, "lt", lt);
      if (rt != prev_rt[user]) bbt_lua::Boton(user, "rt", rt);
    }
    prev[user] = botones;
    prev_lt[user] = lt;
    prev_rt[user] = rt;
  }

  // XINPUT_STATE en memoria de la 360 (big-endian):
  // +0 paquete | +4 botones | +6 LT | +7 RT | +8 LX | +10 LY | +12 RX | +14 RY
  uint8_t* st = base + state_addr;
  Store32(st + 0, packet[user]);
  Store16(st + 4, pad.buttons);
  st[6] = pad.lt;
  st[7] = pad.rt;
  Store16(st + 8,  static_cast<uint16_t>(Clamp16(pad.lx)));
  Store16(st + 10, static_cast<uint16_t>(Clamp16(pad.ly)));
  Store16(st + 12, static_cast<uint16_t>(Clamp16(pad.rx)));
  Store16(st + 14, static_cast<uint16_t>(Clamp16(pad.ry)));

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
#include <set>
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
  struct sigaction sa{};
  sa.sa_sigaction = Handler;
  sa.sa_flags = SA_SIGINFO | SA_RESTART;
  sigemptyset(&sa.sa_mask);
  sigaction(SIGPROF, &sa, nullptr);
  const char* home = getenv("HOME");
  const std::string disparador = std::string(home ? home : "/sdcard") + "/perf_now";
  REXLOG_INFO("BBT perf: esperando {} (muestreo de {} s por petición)", disparador, seconds);
  const pid_t pid = getpid();
  for (;;) {
    std::string etiqueta;
    {
      std::ifstream f(disparador);
      if (!f) {
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
        continue;
      }
      std::getline(f, etiqueta);
    }
    std::remove(disparador.c_str());
    auto threads = FindThreads();
    g_count.store(0);
    REXLOG_INFO("BBT perf: ===== {} ===== muestreando {} hilos durante {} s", etiqueta, threads.size(), seconds);
    const auto end = std::chrono::steady_clock::now() + std::chrono::seconds(seconds);
    while (std::chrono::steady_clock::now() < end && g_count.load() < kMax) {
      for (auto& t : threads) syscall(SYS_tgkill, pid, t.first, SIGPROF);
      std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    const size_t n = std::min(g_count.load(), kMax);
    for (auto& t : threads) {
      if (t.second.rfind("Main XThread", 0) != 0 && t.second.rfind("GPU Comm", 0) != 0) continue;
      int total = 0;
      for (size_t i = 0; i < n; ++i) total += (g_samples[i].tid == t.first);
      if (!total) continue;
      REXLOG_INFO("BBT perf: [{}] hilo '{}' ({} muestras)", etiqueta, t.second, total);
      ReportStacks(t.first, total);
    }
    REXLOG_INFO("BBT perf: ===== fin {} =====", etiqueta);
  }
}

// Arranca al cargar libmain.so; Run() espera y no hace nada si la opción vale 0.
[[maybe_unused]] const int g_start = (std::thread(Run).detach(), 0);
}  // namespace bbt_prof
#endif





// ===== BBT: cabezas especiales por fecha, permanentes y con el aviso del juego (BBT_CABEZAS_V5) =====
// Igual que las cabezas de promoción del juego (sub_821A8478): bit en la máscara de la categoría 4 del
// registro del jugador (+520), perfil marcado para guardar (+12 |= 0x80) y aviso animado con
// sub_821A1DD0([0x82514E38], jugador, bit, texto, texto). Se hace justo después de que el juego procese a
// un jugador recién conectado (marca mgr+11132+i), en el menú principal.
// Registro del jugador = mgr + [mgr+11128]*5544 + slot*1384, slot = [mgr+11152+jugador].
// Bit n = cuadro n de kSpecialFaceClip (LittleGuyAnims.baf). Los bits 0-12 los reparte el propio juego.
// Textos en el idioma del juego: variables BBT_CABEZA_* (GameActivity, recursos lz_cabeza_*).
// Diagnóstico: BBT_CABEZA_BIT=n (env.txt) otorga solo ese bit. Es permanente: usar un perfil de prueba.
namespace bbt_cabezas_especiales {

constexpr uint32_t kGestorAvisos = 0x82514E38u;   // [dir] = r3 de sub_821A1DD0

enum Motivo { kSemana, kNavidad, kSanValentin, kPascua, kHalloween, kGracias, kPrueba, kMotivos };

constexpr uint64_t B(int n) { return 1ULL << n; }
constexpr uint64_t kCabezasNavidad = B(17) | B(18);       // Santa, Regalo
constexpr uint64_t kCabezasSanValentin = B(20) | B(21);
constexpr uint64_t kCabezasPascua = B(62);                // huevo
constexpr uint64_t kCabezasHalloween = B(40) | B(52);
constexpr uint64_t kCabezasGracias = B(16);               // pavo

// Rotación semanal: 2 por semana. Bits 13-63 sin los de temporada (16, 17, 18, 20, 21, 40, 52, 62).
static constexpr uint8_t kRotacion[] = {13, 14, 15, 19, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32,
                                        33, 34, 35, 36, 37, 38, 39, 41, 42, 43, 44, 45, 46, 47, 48,
                                        49, 50, 51, 53, 54, 55, 56, 57, 58, 59, 60, 61, 63};

struct Mascaras {
  uint64_t m[kMotivos] = {};
  uint64_t Todas() const {
    uint64_t t = 0;
    for (uint64_t v : m) t |= v;
    return t;
  }
};

static int BitDiagnostico() {
  static const int bit = [] {
    const char* e = std::getenv("BBT_CABEZA_BIT");
    if (!e || !*e) return -1;
    const int b = std::atoi(e);
    return (b >= 0 && b < 64) ? b : -1;
  }();
  return bit;
}

// Día del año (0-365) de una fecha del año "anio" (mes 1-12; normaliza días fuera de rango).
static int DiaDelAnio(int anio, int mes, int dia) {
  std::tm t{};
  t.tm_year = anio - 1900;
  t.tm_mon = mes - 1;
  t.tm_mday = dia;
  t.tm_hour = 12;
  t.tm_isdst = -1;
  std::mktime(&t);
  return t.tm_yday;
}

// Domingo de Pascua (calendario gregoriano, algoritmo anónimo): mes y día.
static void Pascua(int y, int& mes, int& dia) {
  const int a = y % 19, b = y / 100, c = y % 100, d = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
  const int h = (19 * a + b - d - g + 15) % 30, i = c / 4, k = c % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
  const int m = (a + 11 * h + 22 * l) / 451;
  mes = (h + l - 7 * m + 114) / 31;
  dia = (h + l - 7 * m + 114) % 31 + 1;
}

// Cuarto jueves de noviembre (Acción de Gracias, EE. UU.).
static int DiaAccionDeGracias(int anio) {
  std::tm t{};
  t.tm_year = anio - 1900;
  t.tm_mon = 10;
  t.tm_mday = 1;
  t.tm_hour = 12;
  t.tm_isdst = -1;
  std::mktime(&t);
  return 1 + (4 - t.tm_wday + 7) % 7 + 21;
}

static Mascaras CalcularPorFecha(std::time_t ahora) {
  Mascaras r;
  if (const int b = BitDiagnostico(); b >= 0) {
    r.m[kPrueba] = 1ULL << b;
    return r;
  }
  std::tm hoy{};
#if defined(_WIN32)
  localtime_s(&hoy, &ahora);
#else
  localtime_r(&ahora, &hoy);
#endif
  const int anio = hoy.tm_year + 1900, mes = hoy.tm_mon + 1, dia = hoy.tm_mday, yday = hoy.tm_yday;
  auto entre = [&](int m1, int d1, int m2, int d2) {   // incluye los extremos; admite cruzar el año
    const int x = mes * 100 + dia, a = m1 * 100 + d1, b = m2 * 100 + d2;
    return a <= b ? (x >= a && x <= b) : (x >= a || x <= b);
  };

  if (entre(12, 10, 1, 6)) r.m[kNavidad] = kCabezasNavidad;          // 10 dic - 6 ene
  if (entre(2, 10, 2, 18)) r.m[kSanValentin] = kCabezasSanValentin;  // 10 - 18 feb
  if (entre(10, 15, 11, 5)) r.m[kHalloween] = kCabezasHalloween;     // 15 oct - 5 nov
  {
    int pm, pd;
    Pascua(anio, pm, pd);
    const int domingo = DiaDelAnio(anio, pm, pd);
    if (yday >= domingo - 7 && yday <= domingo) r.m[kPascua] = kCabezasPascua;   // Ramos - Pascua
  }
  {
    const int jueves = DiaDelAnio(anio, 11, DiaAccionDeGracias(anio));
    if (yday >= jueves - 3 && yday <= jueves + 3) r.m[kGracias] = kCabezasGracias;   // lunes - domingo
  }

  // Rotación: semanas desde 1970 que empiezan en lunes (no se reinicia en enero). BBT_SEMANA_LOCAL: con el día
  // LOCAL (antes con ahora/86400, que es UTC: en UTC-5 la semana cambiaba el domingo a las 19:00).
  const long dias_locales = [&] {   // días desde el 1-1-1970 de la fecha local (algoritmo de H. Hinnant)
    const long y = anio - (mes <= 2), era = (y >= 0 ? y : y - 399) / 400;
    const long yoe = y - era * 400, doy = (153 * (mes + (mes > 2 ? -3 : 9)) + 2) / 5 + dia - 1;
    return era * 146097 + yoe * 365 + yoe / 4 - yoe / 100 + doy - 719468;
  }();
  const long semana = (dias_locales + 3) / 7;
  constexpr long n = long(sizeof(kRotacion));
  r.m[kSemana] = B(kRotacion[(semana * 2) % n]) | B(kRotacion[(semana * 2 + 1) % n]);
  return r;
}

// Registro del jugador en la partida actual (0 si no hay).
static uint32_t Registro(uint8_t* base, uint32_t mgr, uint32_t jugador) {
  if (mgr == 0 || jugador >= 4u) return 0;
  const uint32_t slot = REX_LOAD_U8(mgr + 11152u + jugador);
  if (slot >= 4u) return 0;
  return mgr + REX_LOAD_U32(mgr + 11128u) * 5544u + slot * 1384u;
}

// Texto de una variable de entorno (UTF-8) como UTF-16 big-endian en la memoria del juego.
static uint32_t TextoGuest(uint8_t* base, const char* variable, const char* por_defecto) {
  const char* v = std::getenv(variable);
  if (!v || !*v) v = por_defecto;
  std::vector<uint16_t> u16;
  for (const unsigned char* c = reinterpret_cast<const unsigned char*>(v); *c && u16.size() < 120;) {
    uint32_t cp;
    if (*c < 0x80) { cp = *c++; }
    else if ((*c & 0xE0) == 0xC0 && c[1]) { cp = ((c[0] & 0x1F) << 6) | (c[1] & 0x3F); c += 2; }
    else if ((*c & 0xF0) == 0xE0 && c[1] && c[2]) {
      cp = ((c[0] & 0x0F) << 12) | ((c[1] & 0x3F) << 6) | (c[2] & 0x3F); c += 3;
    } else { ++c; continue; }
    u16.push_back(uint16_t(cp));
  }
  u16.push_back(0);
  auto* ks = rex::system::kernel_state();
  if (!ks) return 0;
  const uint32_t g = ks->memory()->SystemHeapAlloc(uint32_t(u16.size() * 2));
  if (!g) return 0;
  for (size_t i = 0; i < u16.size(); ++i) {
    base[g + 2 * i] = uint8_t(u16[i] >> 8);
    base[g + 2 * i + 1] = uint8_t(u16[i] & 0xFF);
  }
  return g;
}

static uint32_t TextoMotivo(uint8_t* base, int motivo) {
  static uint32_t textos[kMotivos] = {};
  static const char* const kVar[kMotivos] = {"BBT_CABEZA_SEMANA", "BBT_CABEZA_NAVIDAD", "BBT_CABEZA_SANVALENTIN",
                                             "BBT_CABEZA_PASCUA", "BBT_CABEZA_HALLOWEEN", "BBT_CABEZA_GRACIAS",
                                             "BBT_CABEZA_PRUEBA"};
  static const char* const kDef[kMotivos] = {"Head of the week", "Christmas gift", "Valentine's Day gift",
                                             "Easter gift", "Halloween gift", "Thanksgiving gift",
                                             "BBT_CABEZA_BIT"};
  if (!textos[motivo]) textos[motivo] = TextoGuest(base, kVar[motivo], kDef[motivo]);
  return textos[motivo];
}

static void Otorgar(PPCContext& ctx, uint8_t* base, uint32_t mgr, uint32_t jugador) {
  const Mascaras m = CalcularPorFecha(std::time(nullptr));
  const uint64_t todas = m.Todas();
  if (todas == 0) return;
  const uint32_t reg = Registro(base, mgr, jugador);
  if (!reg) return;
  const uint64_t tenia = REX_LOAD_U64(reg + 520u);
  const uint64_t nuevas = todas & ~tenia;
  if (nuevas == 0) return;

  // Como el juego con las de promoción: máscara de la categoría 4 y perfil marcado para guardar.
  REX_STORE_U64(reg + 520u, tenia | nuevas);
  base[reg + 12u] |= 0x80;

  // Textos del aviso (r6 título, r7 motivo).
  static const uint32_t t_titulo = TextoGuest(base, "BBT_CABEZA_TITULO", "New special head!");
  const uint32_t avisos = REX_LOAD_U32(kGestorAvisos);
  if (avisos) {
    const PPCContext guardado = ctx;
    for (uint32_t n = 0; n < 64; ++n) {
      const uint64_t bit = 1ULL << n;
      if (!(nuevas & bit)) continue;
      int motivo = kSemana;
      for (int k = kMotivos - 1; k > kSemana; --k)
        if (m.m[k] & bit) { motivo = k; break; }
      ctx.r3.u64 = avisos;
      ctx.r4.u64 = jugador;
      ctx.r5.u64 = n;
      ctx.r6.u64 = t_titulo;
      ctx.r7.u64 = TextoMotivo(base, motivo);
      sub_821A1DD0(ctx, base);
    }
    ctx = guardado;
  }
  REXLOG_INFO("BBT cabezas especiales: jugador {} registro {:08X} 0x{:016X} + 0x{:016X} -> 0x{:016X}", jugador,
              reg, tenia, nuevas, REX_LOAD_U64(reg + 520u));
}

// BBT_LUA: cabezas desde los scripts de los mods (bbt.cabeza_especial / bbt.tiene_cabeza). Solo durante el evento
// "jugador_conectado": es cuando hay gestor de perfiles y un contexto con el que mostrar el aviso del juego.
struct ContextoScript {
  PPCContext* ctx;
  uint8_t* base;
  uint32_t mgr;
};
static thread_local ContextoScript* g_script = nullptr;

static int TieneCabezaScript(uint32_t jugador, uint32_t bit) {
  if (!g_script || bit >= 64) return -1;
  uint8_t* base = g_script->base;
  const uint32_t reg = Registro(base, g_script->mgr, jugador);
  if (!reg) return -1;
  return ((REX_LOAD_U64(reg + 520u) >> bit) & 1) ? 1 : 0;
}

static bool CabezaScript(uint32_t jugador, uint32_t bit, const std::string& texto) {
  if (!g_script || bit >= 64) return false;
  PPCContext& ctx = *g_script->ctx;
  uint8_t* base = g_script->base;
  const uint32_t reg = Registro(base, g_script->mgr, jugador);
  if (!reg) return false;
  const uint64_t tenia = REX_LOAD_U64(reg + 520u), b = 1ULL << bit;
  if (tenia & b) return false;
  REX_STORE_U64(reg + 520u, tenia | b);
  base[reg + 12u] |= 0x80;
  static const uint32_t t_titulo = TextoGuest(base, "BBT_CABEZA_TITULO", "New special head!");
  static std::map<std::string, uint32_t> textos;
  uint32_t& t = textos[texto];
  if (!t) t = TextoGuest(base, "", texto.empty() ? "Mod" : texto.c_str());
  const uint32_t avisos = REX_LOAD_U32(kGestorAvisos);
  if (avisos) {
    const PPCContext guardado = ctx;
    ctx.r3.u64 = avisos;
    ctx.r4.u64 = jugador;
    ctx.r5.u64 = bit;
    ctx.r6.u64 = t_titulo;
    ctx.r7.u64 = t;
    sub_821A1DD0(ctx, base);
    ctx = guardado;
  }
  REXLOG_INFO("BBT Lua: cabeza especial {} para el jugador {}", bit, jugador);
  return true;
}

}  // namespace bbt_cabezas_especiales

// ===== BBT_JAILBREAKER: el logro "Jail Breaker" (16, liberar 50 prisioneros en la tienda) =====
// En la versión 0.0.0.5 no salta aunque se tengan 50 o más; la TU 0.0.1.5 lo arregla, pero recompila todo el juego.
// Aquí se cuentan los prisioneros del registro de cada jugador (máscaras de 64 bits: +488 círculo, +496 triángulo,
// +504 cuadrado, +512 cilindro; +520 especiales) y, con 50 o más, se desbloquea el logro.
// Verificado (13 dic 2026): las cuentas coinciden con la personalización. Solo cuenta el jugador 0 (el perfil).
#if defined(__ANDROID__)
#include <rex/system/achievement_manager.h>
#endif
#include <chrono>
namespace bbt_jailbreaker {
constexpr bool kDesbloquear = true;   // verificado: las máscaras coinciden con la personalización
constexpr uint32_t kLogro = 16;
constexpr int kNecesarios = 50;
inline int Bits64(uint8_t* base, uint32_t dir) {
  return __builtin_popcount(REX_LOAD_U32(dir)) + __builtin_popcount(REX_LOAD_U32(dir + 4));
}
void Revisar(uint8_t* base, uint32_t mgr) {
  static int64_t ultima_ms = 0;
  static int ultimo[4] = {-1, -1, -1, -1};
  static bool hecho = false;
  const int64_t ahora = std::chrono::duration_cast<std::chrono::milliseconds>(
      std::chrono::steady_clock::now().time_since_epoch()).count();
  if (ahora - ultima_ms < 2000) return;   // como mucho cada 2 s
  ultima_ms = ahora;
  for (uint32_t j = 0; j < 4; ++j) {
    const uint32_t reg = bbt_cabezas_especiales::Registro(base, mgr, j);
    if (!reg) continue;
    int c[5];
    for (int k = 0; k < 5; ++k) c[k] = Bits64(base, reg + 488u + 8u * uint32_t(k));
    const int formas = c[0] + c[1] + c[2] + c[3];
    if (formas != ultimo[j]) {
      ultimo[j] = formas;
      REXLOG_INFO("BBT prisioneros jugador {}: círculo {} · triángulo {} · cuadrado {} · cilindro {} · especiales {} "
                  "(formas {}, total {})", j, c[0], c[1], c[2], c[3], c[4], formas, formas + c[4]);
    }
#if defined(__ANDROID__)
    if (kDesbloquear && !hecho && j == 0 && formas >= kNecesarios) {   // solo el perfil del jugador 0
      hecho = true;
      if (auto* ks = rex::system::kernel_state()) {
        if (ks->achievements().UnlockAchievement(kLogro, rex::system::AchievementNotification::kShow) ==
            rex::system::AchievementUnlockResult::kUnlocked)
          REXLOG_INFO("BBT: logro Jail Breaker desbloqueado ({} prisioneros)", formas);
      }
    }
#endif
  }
}
}  // namespace bbt_jailbreaker
// ===== fin BBT =====

REX_HOOK_RAW(sub_821A8478) {
  const uint32_t mgr = ctx.r3.u32;
  uint8_t pendiente[4] = {};
  if (mgr)
    for (uint32_t i = 0; i < 4; ++i) pendiente[i] = REX_LOAD_U8(mgr + 11132u + i);
  __imp__sub_821A8478(ctx, base);
  if (!mgr) return;
  bbt_jailbreaker::Revisar(base, mgr);   // BBT_JAILBREAKER
  // Jugador procesado por el juego en este fotograma (su marca de pendiente se ha borrado)
  for (uint32_t i = 0; i < 4; ++i)
    if (pendiente[i] && !REX_LOAD_U8(mgr + 11132u + i)) {
      bbt_cabezas_especiales::Otorgar(ctx, base, mgr, i);
      if (bbt_lua::HayEvento("jugador_conectado")) {   // BBT_LUA
        bbt_cabezas_especiales::ContextoScript cs{&ctx, base, mgr};
        bbt_cabezas_especiales::g_script = &cs;
        bbt_lua::JugadorConectado(i);
        bbt_cabezas_especiales::g_script = nullptr;
      }
    }
}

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
void BbtDiagNota(uint32_t etiqueta, uint32_t lr);   // definida más abajo
void BbtDiagTexto(uint32_t id, uint32_t ptr, uint8_t* base);   // definida más abajo
void BbtTextoLanGame(PPCContext& ctx, uint8_t* base);   // definida más abajo
uint32_t BbtTextoGuest(const char* variable, uint8_t* base);   // definida más abajo (BBT_TEXTO_LANZADOR)
void BbtNoticias(PPCContext& ctx, uint8_t* base);   // definida más abajo
void BbtNotaLista();                                  // definida más abajo
void BbtNotaDialogo();                                // definida más abajo
void BbtNotaSala();                                   // definida más abajo
void BbtNotaResultados();   // definida al final del archivo
void BbtNotaSalidaMenu();                             // definida más abajo
void BbtDiagTextoDialogo(uint32_t lr, uint32_t texto);  // definida más abajo
REX_HOOK_RAW(sub_821AE6F8) {
  const uint32_t bbt_texto_id = ctx.r4.u32;
  BbtDiagNota(3, uint32_t(ctx.lr));
  // Sala de espera en línea (normal: 0x821E59E4; ranked: 0x821E5698-0x821E58C0).
  if (uint32_t(ctx.lr) >= 0x821E5600u && uint32_t(ctx.lr) < 0x821E5A80u)
    BbtNotaSala();
  if (bbt_texto_id == 901u) BbtNotaSala();   // cartel "LB Buttons": lista de partidas y salas en línea
  if (bbt_texto_id == 648u) BbtNotaSalidaMenu();   // desconexión en LAN: salir al menú con A/B
  // Ventana de resultados ("scene clear" y "Replay Level"): se dibuja en cada fotograma desde aquí.
  if (bbt_texto_id == 639u || uint32_t(ctx.lr) == 0x821E2B8Cu || uint32_t(ctx.lr) == 0x821E2CB0u)
    BbtNotaResultados();
  if (uint32_t(ctx.lr) == 0x8225475Cu || uint32_t(ctx.lr) == 0x82254894u) BbtNotaLista();
  if (uint32_t(ctx.lr) == 0x821EA2A4u || uint32_t(ctx.lr) == 0x821EA300u ||
      uint32_t(ctx.lr) == 0x821EA344u ||
      // aviso de Xbox Live desde la pausa (estadísticas, marcadores)
      uint32_t(ctx.lr) == 0x821EA48Cu || uint32_t(ctx.lr) == 0x821EA4E8u ||
      uint32_t(ctx.lr) == 0x821EA52Cu) {
    BbtNotaDialogo();
    // Diálogo "salir al menú": su línea 0x821EA300 dibuja el texto 100.
    if (uint32_t(ctx.lr) == 0x821EA300u && ctx.r4.u32 == 100) BbtNotaSalidaMenu();
    BbtDiagTextoDialogo(uint32_t(ctx.lr), ctx.r4.u32);   // diagnóstico: número de texto
  }
  const bool es_aviso = uint32_t(ctx.lr) == 0x821F6A10u;
  const uint32_t obj = ctx.r29.u32;          // objeto de la ventana emergente
  __imp__sub_821AE6F8(ctx, base);            // dibujar la línea con normalidad
  BbtDiagTexto(bbt_texto_id, ctx.r3.u32, base);
  // 931: noticias sin Xbox Live; 1153: "el servicio no está disponible" con la sesión simulada (Teatro / LAN)
  if (bbt_texto_id == 931 || bbt_texto_id == 1153) BbtNoticias(ctx, base);
  if (bbt_texto_id == 2) BbtTextoLanGame(ctx, base);   // "Xbox LIVE Game" -> "LAN Game"
  // BBT_TEXTO_LANZADOR: salir del juego vuelve al lanzador, no al Xbox Dashboard.
  //   8 "Exit Game" (menú principal) y 177 "Exiting to the Xbox Dashboard" (al salir).
  if (bbt_texto_id == 8 || bbt_texto_id == 177) {
    const uint32_t t = BbtTextoGuest(bbt_texto_id == 8 ? "BBT_TEXTO_SALIR" : "BBT_TEXTO_SALIENDO", base);
    if (t) ctx.r3.u64 = t;
  }
  // Red LAN: salir al menú. En LAN el diálogo "guardar y salir" (texto 100) se dibuja desde otra línea:
  // se reconoce por su texto.
  if (bbt_texto_id == 100) BbtNotaSalidaMenu();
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

// ===== BBT: situación del juego, para mostrar los controles táctiles adecuados =====
// Funciones genéricas de la interfaz, llamadas directamente desde las de cada pantalla. Según quién
// las llame (dirección de retorno), sabemos qué hay en pantalla:
//   sub_821AE160 desde sub_821F63F0 (0x821F63F0-0x821F75E8): menús (ventanas emergentes)
//   sub_821AE160 desde sub_82295E98 (0x82295E98-0x822960C0): menú de pausa
//   sub_821AADA8 desde sub_821F1618 (0x821F1618-0x821F1FE8): personalización
#if defined(__ANDROID__)
#include <jni.h>
namespace bbt_ctx {
inline int64_t AhoraMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch()).count();
}
std::atomic<int64_t> g_menu{0}, g_pausa{0}, g_custom{0}, g_mundo{0}, g_frontend{0};
std::atomic<bool> g_en_editor{false};   // en el modo editor: sus listas usan el mismo cartel que la sala en línea
std::atomic<long long> g_resultados{0};   // ventana de resultados (texto 639)
std::atomic<int64_t> g_lista{0};          // lista de opciones de los menús (modos, ajustes...)
std::atomic<int64_t> g_pausa_cierre{0};   // menú de pausa en su animación de cierre
std::atomic<int64_t> g_salida_menu{0};
std::atomic<int64_t> g_tienda{0};
std::atomic<int64_t> g_sala{0};             // sala de espera en línea (textos dibujados desde sub_821E5xxx)
std::atomic<bool> g_titulo_superado{false};
std::atomic<int64_t> g_editor{0};           // paneles del editor de niveles (0 = fuera del editor)
std::atomic<int64_t> g_popup{0};            // ventana emergente (sub_821F63F0)
std::atomic<uint32_t> g_popup_tipo{0xFFFFFFFFu};   // su tipo (+20): 0 = menú principal, 12 = editor
std::atomic<int64_t> g_panel{0};            // paneles de submenús
std::atomic<bool> g_desde_menu{false};
std::atomic<bool> g_tras_custom{false};     // tras la personalización: pantalla de carga en camino      // venimos del menú principal y aún no se ha jugado   // se pulsó un botón en "pulsa cualquier botón"         // tienda de prisioneros (es partida, aunque use el panel de pausa)    // diálogo "salir al menú" (texto 100) en pantalla
}  // namespace bbt_ctx

// Papel en la partida en red local (lo pone el SDK: 1 anfitrión, 2 invitado). Débil: si no existe, 0.
extern "C" __attribute__((weak)) volatile int bbt_red_rol;
static int BbtRolRed() { return &bbt_red_rol ? bbt_red_rol : 0; }

// Las listas del editor (cargar nivel, editar playlists) usan el mismo componente y el cartel "LB Buttons" que
// la sala en línea: en el editor no cuentan como sala.
void BbtNotaSala() {
  if (bbt_ctx::g_en_editor.load(std::memory_order_relaxed)) return;
  bbt_ctx::g_sala.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
}
void BbtMarcaEditor() {
  bbt_ctx::g_editor.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  bbt_ctx::g_en_editor.store(true, std::memory_order_relaxed);
}

// ---- Descubrimiento de pantallas: desde dónde se llama a sub_821AE160 en cada una ----
REXCVAR_DEFINE_BOOL(bbt_ui_diag, false, "BBT",
                    "Registrar desde dónde se dibuja la interfaz (crear files/ui_now con una etiqueta)");
namespace bbt_ctx {
std::mutex g_mx;
std::map<uint64_t, int64_t> g_lrs;   // (función << 32 | dirección de retorno) -> última vez vista
}  // namespace bbt_ctx
std::string BbtBotonesResumen(int64_t desde);   // definida más abajo
namespace bbt_ctx {
void DiagLoop() {
  const char* home = getenv("HOME");
  const std::string disparador = std::string(home ? home : "/sdcard") + "/ui_now";
  REXLOG_INFO("BBT ui: esperando {}", disparador);
  for (;;) {
    std::string etiqueta;
    {
      std::ifstream f(disparador);
      if (!f) { std::this_thread::sleep_for(std::chrono::milliseconds(500)); continue; }
      std::getline(f, etiqueta);
    }
    std::remove(disparador.c_str());
    const int64_t inicio = AhoraMs();
    std::this_thread::sleep_for(std::chrono::seconds(3));
    std::string lista;
    {
      std::lock_guard<std::mutex> lock(g_mx);
      for (auto& [k, t] : g_lrs)
        if (t >= inicio) lista += fmt::format(" {}:{:08X}", uint32_t(k >> 32), uint32_t(k));
    }
    REXLOG_INFO("BBT ui: [{}]{}", etiqueta, lista);
    REXLOG_INFO("BBT botones: [{}]{}", etiqueta, BbtBotonesResumen(inicio));
  }
}
}  // namespace bbt_ctx

// Línea de tiempo: cada cambio en las señales activas (P pausa, X pausa cerrándose, C personalización,
// M menú/panel/diálogo, L lista, F escenario del teatro, W mundo).
bool BbtConsultasDePartida(int64_t desde);   // definida más abajo
bool BbtAccionesSostenidas(int64_t ahora, int64_t ms);   // definida más abajo
void TimelineLoop() {
  std::string previo;
  for (;;) {
    std::this_thread::sleep_for(std::chrono::milliseconds(50));
    const int64_t t = bbt_ctx::AhoraMs();
    constexpr int64_t V = 250;
    std::string m;
    if (t - bbt_ctx::g_pausa.load() < V) m += 'P';
    if (t - bbt_ctx::g_tienda.load() < V) m += 'T';
    if (t - bbt_ctx::g_pausa_cierre.load() < V) m += 'X';
    if (t - bbt_ctx::g_custom.load() < V) m += 'C';
    if (t - bbt_ctx::g_menu.load() < V) m += 'M';
    if (t - bbt_ctx::g_lista.load() < V) m += 'L';
    if (t - bbt_ctx::g_frontend.load() < V) m += 'F';
    if (t - bbt_ctx::g_mundo.load() < V) m += 'W';
    if (BbtConsultasDePartida(t - 300)) m += 'J';   // consultando botones de acción
    if (bbt_ctx::g_editor.load() != 0 && t - bbt_ctx::g_editor.load() < 1500) m += 'E';
    if (m.empty()) m = "-";
    if (m != previo) {
      previo = m;
      REXLOG_INFO("BBT señales: {}", m);
    }
  }
}

// Etiquetas: 1 = sub_821AE160, 2 = sub_821AADA8, 3 = sub_821AE6F8, 4 = sub_822F01D0.
void BbtDiagNota(uint32_t etiqueta, uint32_t lr) {
  if (!REXCVAR_GET(bbt_ui_diag)) return;
  static std::once_flag hilo;
  std::call_once(hilo, [] {
    std::thread(bbt_ctx::DiagLoop).detach();
    std::thread(TimelineLoop).detach();
  });
  std::lock_guard<std::mutex> lock(bbt_ctx::g_mx);
  bbt_ctx::g_lrs[(uint64_t(etiqueta) << 32) | lr] = bbt_ctx::AhoraMs();
}

// Diagnóstico: campos del objeto del menú de pausa (r17 en sub_82295E98), cuando cambien.
void BbtPausaDiag(uint8_t* base, uint32_t obj) {
  static uint32_t previo[32] = {};
  static uint32_t obj_previo = 0;
  uint32_t actual[32];
  bool cambio = obj != obj_previo;
  for (int i = 0; i < 32; ++i) {
    actual[i] = REX_LOAD_U32(obj + 4 * i);
    if (actual[i] != previo[i]) cambio = true;
  }
  if (!cambio) return;
  std::string linea;
  for (int i = 0; i < 32; ++i) linea += fmt::format("{}{:08X}", (i % 8 == 0) ? " | " : " ", actual[i]);
  REXLOG_INFO("BBT pausa {:08X}:{}", obj, linea);
  std::memcpy(previo, actual, sizeof(previo));
  obj_previo = obj;
}

// Textos de la lista de opciones (llamadas a sub_821AE6F8 desde 0x8225475C y 0x82254894).
void BbtNotaLista() { bbt_ctx::g_lista.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed); }
// Diálogos de confirmación de la pausa (salir, reiniciar...): textos desde 0x821EA2A4/300/344.
void BbtNotaDialogo() { bbt_ctx::g_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed); }
void BbtNotaSalidaMenu() { bbt_ctx::g_salida_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed); }
// Diagnóstico: cada combinación (línea del diálogo, número de texto) distinta, una sola vez.
void BbtDiagTextoDialogo(uint32_t lr, uint32_t texto) {
  if (!REXCVAR_GET(bbt_ui_diag)) return;
  static std::mutex mx;
  static std::set<uint64_t> vistos;
  std::lock_guard<std::mutex> lock(mx);
  if (vistos.insert((uint64_t(lr) << 32) | texto).second)
    REXLOG_INFO("BBT diálogo: línea {:08X} texto {}", lr, texto);
}

// Diagnóstico: cada texto de la interfaz que pide el juego (número y contenido), una sola vez.
// sub_821AE6F8 devuelve en r3 la dirección de la frase, en UTF-16 big-endian.
void BbtDiagTexto(uint32_t id, uint32_t ptr, uint8_t* base) {
  if (!REXCVAR_GET(bbt_ui_diag) || !ptr) return;
  static std::mutex mx;
  static std::vector<uint32_t> vistos;
  std::lock_guard<std::mutex> lock(mx);
  if (std::find(vistos.begin(), vistos.end(), id) != vistos.end()) return;
  vistos.push_back(id);
  std::string texto;
  for (uint32_t i = 0; i < 160; ++i) {
    const uint32_t c = (uint32_t(base[ptr + 2 * i]) << 8) | base[ptr + 2 * i + 1];
    if (c == 0) break;
    if (c < 0x80) texto += char(c);
    else if (c < 0x800) { texto += char(0xC0 | (c >> 6)); texto += char(0x80 | (c & 0x3F)); }
    else { texto += char(0xE0 | (c >> 12)); texto += char(0x80 | ((c >> 6) & 0x3F)); texto += char(0x80 | (c & 0x3F)); }
  }
  REXLOG_INFO("BBT texto {} en {:08X}: {}", id, ptr, texto);
}

REX_HOOK_RAW(sub_821AE160) {
  const uint32_t lr = uint32_t(ctx.lr);
  BbtDiagNota(1, lr);
  if (lr == 0x822354BCu || lr == 0x82235518u)   // interfaz propia de la tienda
    bbt_ctx::g_tienda.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  if (lr == 0x82296048u && REXCVAR_GET(bbt_ui_diag)) BbtPausaDiag(base, ctx.r17.u32);
  if (lr >= 0x821F63F0u && lr < 0x821F75E8u) {
    bbt_ctx::g_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
    if (REXCVAR_GET(bbt_ui_diag)) {   // diagnóstico: tipo de la ventana emergente (r29 = objeto)
      static uint32_t tipo_anterior = 0xFFFFFFFFu;
      const uint32_t obj = ctx.r29.u32;
      const uint32_t tipo = obj ? REX_LOAD_U32(obj + 20) : 0xFFFFFFFFu;
      if (tipo != tipo_anterior) {
        tipo_anterior = tipo;
        REXLOG_INFO("BBT ventana: tipo {} (objeto {:08X})", tipo, obj);
      }
    }
    bbt_ctx::g_popup.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
    if (ctx.r29.u32) {
      const uint32_t tipo = REX_LOAD_U32(ctx.r29.u32 + 20);
      bbt_ctx::g_popup_tipo.store(tipo, std::memory_order_relaxed);
      // La ventana de tipo 12 es el menú del editor de niveles: activa la zona del editor.
      if (tipo == 12) BbtMarcaEditor();
    }
  }
  else if (lr >= 0x82295E98u && lr < 0x822960C0u) {
    // Objeto del menú de pausa en r17. +24: 1 = abierto, 2 = cerrado. +40: 79 mientras está abierto;
    // al elegir "continuar" baja hasta 0 durante la animación de cierre (1,3 s). Solo cuenta abierto.
    // La tienda reutiliza este componente. El menú de pausa de verdad lo llama sub_82216400
    // (0x82216400-0x82216508): lo comprobamos con la dirección de retorno de sub_82295E98.
    bool pausa_real = true;
    {
      const uint32_t sp = ctx.r1.u32;              // marco de sub_82295E98
      const uint32_t prev = REX_LOAD_U32(sp);      // marco de quien la llamó
      if (prev > sp && prev - sp < 0x100000u) {
        const uint32_t ret = REX_LOAD_U32(prev - 8);
        pausa_real = ret >= 0x82216400u && ret < 0x82216508u;
      }
    }
    if (REXCVAR_GET(bbt_ui_diag)) {   // diagnóstico: cadenas de llamadas distintas del componente
      uint32_t r[3] = {0, 0, 0};
      uint32_t sp2 = ctx.r1.u32;
      for (int i = 0; i < 3; ++i) {
        const uint32_t pv = REX_LOAD_U32(sp2);
        if (!(pv > sp2 && pv - sp2 < 0x100000u)) break;
        r[i] = REX_LOAD_U32(pv - 8);
        if ((pv & 0xFFF) == 0) break;
        sp2 = pv;
      }
      static std::mutex mx;
      static std::set<uint64_t> vistos;
      std::lock_guard<std::mutex> lk(mx);
      if (vistos.insert((uint64_t(r[1]) << 32) ^ r[2] ^ (uint64_t(r[0]) << 16)).second)
        REXLOG_INFO("BBT pausa llamada: {:08X} < {:08X} < {:08X}", r[0], r[1], r[2]);
    }
    const uint32_t obj = ctx.r17.u32;
    // +40: 79 en reposo; al mover el cursor baja a 68 y vuelve a 79 (0,2 s); al cerrarse sigue hasta 0.
    if (pausa_real && obj && REX_LOAD_U32(obj + 24) == 1 && REX_LOAD_U32(obj + 40) >= 68u)
    {
      bbt_ctx::g_pausa.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
      bbt_ctx::g_salida_menu.store(0, std::memory_order_relaxed);   // se dijo "no" al diálogo
    }
    else if (pausa_real) {
      bbt_ctx::g_pausa_cierre.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
      bbt_ctx::g_pausa.store(0, std::memory_order_relaxed);   // cerrándose: dejar de ser pausa ya
    }
  }
  __imp__sub_821AE160(ctx, base);
}

// ===== BBT: pantalla ancha (prueba) =====
// sub_821C4EE0 crea el dispositivo gráfico: pide el modo de vídeo, limita el ancho a 1280 (y el alto a 720), rellena
// en su pila la configuración de la superficie de dibujo (+0 ancho, +4 alto), crea el dispositivo con sub_822EBBD8
// (r7 = configuración, r8 = su objeto, que guarda el ancho en +8) y monta la proyección con sub_821C2A10 usando
// valores fijos (f3 = -f4 parecen los bordes izquierdo y derecho). Con un modo de vídeo más ancho (el lanzador pasa
// --video_mode_width), aquí se quita el límite y se ensancha la proyección en la misma proporción.
namespace bbt_ancho {
uint32_t g_ancho = 0;

// Cuánto se ensancha cada cámara: el 100 % extra (ancho/1280) con su ancho habitual, y menos cuanto más la aleja el
// juego (varios jugadores), hasta nada cuando ya ve 1,25 veces su ancho habitual: así nunca se sale del escenario.
// El ancho habitual es el más pequeño que ha usado (se reinicia cuando la cámara se coloca de golpe, sub_8220AE88).
std::unordered_map<uint32_t, float> g_wmin;

float FactorObjetivo(uint32_t rect, float w) {
  const float k = static_cast<float>(g_ancho / 1280.0);
  w = std::fabs(w);
  if (w <= 0.f) return k;
  auto it = g_wmin.find(rect);
  const float m = it == g_wmin.end() ? w : it->second;
  return std::min(k, std::max(1.f, k * m / w));
}

// El factor que se usa de verdad es uno solo para todas las cámaras y se acerca poco a poco al que toca: al pasar de
// una cámara a otra (volver al editor, jugadores que se separan) se ve un zoom suave en vez de un salto.
float g_kd = -1.f;

float FactorLeer(uint32_t rect, float w) { return g_kd > 0.f ? g_kd : FactorObjetivo(rect, w); }

float FactorActualizar(uint32_t rect, float w, bool reiniciar) {
  w = std::fabs(w);
  auto it = g_wmin.find(rect);
  if (reiniciar || it == g_wmin.end()) g_wmin[rect] = w;
  else it->second = std::min(it->second * 1.0001f, w);   // sube muy despacio por si el nivel cambia de zoom base
  const float objetivo = FactorObjetivo(rect, w);
  g_kd = g_kd > 0.f ? g_kd + (objetivo - g_kd) * 0.08f : objetivo;
  return g_kd;
}

// Los ganchos de pantalla ancha solo actúan si existe $HOME/bbt_ancho_prueba.txt (investigación); sin él, la opción
// "Estirar imagen" del lanzador solo cambia el modo de vídeo y la emulación estira la imagen por igual.
inline bool Prueba() {
  // Pantalla ancha activa: el launcher crea bbt_pantalla_ancha.txt con el modo "Pantalla ancha (experimental)";
  // bbt_ancho_prueba.txt sigue sirviendo para las pruebas. Se mira una sola vez al arrancar.
  static const bool activo = [] {
    const char* home = std::getenv("HOME");
    const std::string h = home ? home : "";
    return static_cast<bool>(std::ifstream(h + "/bbt_pantalla_ancha.txt")) ||
           static_cast<bool>(std::ifstream(h + "/bbt_ancho_prueba.txt"));
  }();
  return activo;
}

// Busca en las constantes del ejecutable los números que usaría una cámara 2D en píxeles.
void Escanear(uint8_t* base) {
  struct V { uint32_t bits; const char* n; };
  const V vals[] = {{0x44A00000u, "1280.0"}, {0x44340000u, "720.0"}, {0x44200000u, "640.0"}, {0x43B40000u, "360.0"},
                    {0x3ACCCCCDu, "1/640"},  {0x3B360B61u, "1/360"}, {0x3A4CCCCDu, "1/1280"}, {0x3AB60B61u, "1/720"},
                    {0x3FE38E39u, "16/9"},   {0x3F100000u, "9/16"}};
  const uint32_t rangos[2][2] = {{0x82000000u, 0x82170000u}, {0x824D0000u, 0x82510000u}};
  for (const V& v : vals) {
    std::string t;
    int n = 0;
    for (const auto& r : rangos)
      for (uint32_t a = r[0]; a < r[1]; a += 4)
        if (REX_LOAD_U32(a) == v.bits) {
          if (n < 24) {
            char h[12];
            std::snprintf(h, sizeof h, " %08X", a);
            t += h;
          }
          ++n;
        }
    REXLOG_INFO("BBT ancho: {} aparece {} veces:{}", v.n, n, t);
  }
}
}

REX_HOOK_RAW(sub_822EBBD8) {
  if (bbt_ancho::Prueba() && static_cast<uint32_t>(ctx.lr) == 0x821C4FB0u) {
    static bool escaneado = false;
    if (!escaneado) { escaneado = true; bbt_ancho::Escanear(base); }
    const uint32_t modo = REX_LOAD_U32(ctx.r1.u32 + 80);   // ancho del modo de vídeo, en la pila de quien llama
    const uint32_t conf = ctx.r7.u32, obj = ctx.r8.u32;
    REXLOG_INFO("BBT ancho: dispositivo {}x{}, modo de vídeo {} de ancho", REX_LOAD_U32(conf), REX_LOAD_U32(conf + 4), modo);
    if (modo > 1280 && modo <= 2560) {
      bbt_ancho::g_ancho = modo;
      REX_STORE_U32(conf + 0, modo);
      REX_STORE_U32(obj + 8, modo);
      REXLOG_INFO("BBT ancho: superficie de dibujo a {} de ancho", modo);
    }
  }
  __imp__sub_822EBBD8(ctx, base);
}

REX_HOOK_RAW(sub_821C2A10) {
  // Proyección ortográfica (r3 = matriz; f1 arriba, f2 abajo, f3 izquierda, f4 derecha). Toda cámara 16:9 se ensancha
  // alrededor del centro al ancho de la pantalla (los fondos de los menús los rellena el mod de fondos). En la cámara de
  // los niveles (sub_8220AAD0 -> 8220AB48 y sub_8220AE88 -> 8220AF2C) se ensancha menos y se recorta un poco el alto
  // cuando la cámara se aleja, para no ver fuera del escenario.
  const uint32_t lr = static_cast<uint32_t>(ctx.lr);
  const double iz = ctx.f3.f64, de = ctx.f4.f64, alto = std::fabs(ctx.f1.f64 - ctx.f2.f64);
  const bool es169 = alto > 0.0 && std::fabs(std::fabs(de - iz) / alto - 16.0 / 9.0) < 0.02;
  if (bbt_ancho::Prueba() && bbt_ancho::g_ancho > 1280 && es169) {
    const double k = bbt_ancho::g_ancho / 1280.0;
    double kx = k;
    if (lr == 0x8220AB48u || lr == 0x8220AF2Cu)
      kx = bbt_ancho::FactorLeer(ctx.r3.u32 - 24, static_cast<float>(de - iz));   // rect = matriz - 24
    const double centro = (iz + de) * 0.5, medio = (de - iz) * 0.5 * kx;
    ctx.f3.f64 = centro - medio;
    ctx.f4.f64 = centro + medio;
    if (kx < k) {
      const double cy = (ctx.f1.f64 + ctx.f2.f64) * 0.5, my = (ctx.f1.f64 - ctx.f2.f64) * 0.5 * (kx / k);
      ctx.f1.f64 = cy + my;
      ctx.f2.f64 = cy - my;
    }
  }
  __imp__sub_821C2A10(ctx, base);
}
// Diagnóstico: sub_821722D0 monta un rectángulo de 16:9 centrado en la superficie donde se dibuja (pide su tamaño
// con sub_821C3748). Se apuntan el tamaño de la superficie y la estructura que deja, para ver dónde sigue en 1280.
REX_HOOK_RAW(sub_821C3748) {
  const uint32_t pw = ctx.r4.u32, ph = ctx.r5.u32, lr = static_cast<uint32_t>(ctx.lr);
  __imp__sub_821C3748(ctx, base);
  static int avisos = 0;
  if (bbt_ancho::Prueba() && lr == 0x82172364u && avisos < 40) {
    ++avisos;
    REXLOG_INFO("BBT ancho: superficie {}x{} (objeto {:08X})", REX_LOAD_U32(pw), REX_LOAD_U32(ph), ctx.r3.u32);
  }
}

REX_HOOK_RAW(sub_821722D0) {
  const uint32_t obj = ctx.r3.u32, lr = static_cast<uint32_t>(ctx.lr);
  __imp__sub_821722D0(ctx, base);
  static int avisos = 0;
  if (bbt_ancho::Prueba() && avisos < 40) {
    ++avisos;
    std::string t;
    char h[24];
    for (uint32_t o = 8; o <= 84; o += 4) {
      uint32_t b = REX_LOAD_U32(obj + o);
      float f;
      std::memcpy(&f, &b, sizeof f);
      std::snprintf(h, sizeof h, " +%u=%g", o, f);
      t += h;
    }
    REXLOG_INFO("BBT ancho: rectángulo 16:9 (lr {:08X}, objeto {:08X}):{}", lr, obj, t);
  }
}
// El juego no dibuja lo que queda fuera del rectángulo de la cámara (+8 de la cámara: izquierda, derecha, arriba,
// abajo). Para que la franja nueva no parpadee, el rectángulo se ensancha DESPUÉS de que sub_8220AAD0 (cámara que se
// mueve suave) y sub_8220AE88 (cámara fija) lo actualicen, y ANTES de la siguiente actualización se le devuelve su
// ancho original si sigue tal cual lo dejamos: así la cámara suave parte de lo de siempre y no se acumula.
namespace bbt_ancho {
struct Rect { float iz, de, iz_ancho, de_ancho, factor; };
std::unordered_map<uint32_t, Rect> g_rects;

float LeerF(uint8_t* base, uint32_t a) {
  uint32_t b = REX_LOAD_U32(a);
  float f;
  std::memcpy(&f, &b, sizeof f);
  return f;
}

void EscribirF(uint8_t* base, uint32_t a, float f) {
  uint32_t b;
  std::memcpy(&b, &f, sizeof b);
  REX_STORE_U32(a, b);
}

void Restaurar(uint8_t* base, uint32_t rect) {
  auto it = g_rects.find(rect);
  if (it == g_rects.end()) return;
  const float iz = LeerF(base, rect), de = LeerF(base, rect + 4);
  if (!std::isfinite(iz) || !std::isfinite(de)) return;
  if (iz == it->second.iz_ancho && de == it->second.de_ancho) {
    EscribirF(base, rect, it->second.iz);
    EscribirF(base, rect + 4, it->second.de);
    return;
  }
  // Alguien lo cambió entre fotogramas (el editor de niveles al hacer zoom o moverse, partiendo del rectángulo ya
  // ensanchado): se deshace nuestro ensanchado alrededor de su centro actual, conservando su cambio.
  // Si su ancho se parece más al original que al ensanchado, son valores nuevos del juego (al pasar de probar el nivel
  // a editarlo, por ejemplo): no se tocan, y después del fotograma se ensanchan como siempre.
  const float w = de - iz, wo = it->second.de - it->second.iz, wa = it->second.de_ancho - it->second.iz_ancho;
  const bool nuevos = std::fabs(w - wo) < std::fabs(w - wa);
  if (!nuevos && it->second.factor > 1.f) {
    const float centro = (iz + de) * 0.5f, medio = (de - iz) * 0.5f / it->second.factor;
    EscribirF(base, rect, centro - medio);
    EscribirF(base, rect + 4, centro + medio);
  }
  static int avisos = 0;
  if (avisos < 12) {
    ++avisos;
    REXLOG_INFO("BBT ancho: rect cambiado entre fotogramas {:08X}: {} {} (lo dejamos en {} {}), {}", rect, iz,
                de, it->second.iz_ancho, it->second.de_ancho, nuevos ? "son valores nuevos: no se tocan" : "se deshace");
  }
}

void Ensanchar(uint8_t* base, uint32_t rect, bool reiniciar) {
  const float iz = LeerF(base, rect), de = LeerF(base, rect + 4);
  if (!std::isfinite(iz) || !std::isfinite(de) || de <= iz) return;
  const float factor = FactorActualizar(rect, de - iz, reiniciar);
  const float centro = (iz + de) * 0.5f, medio = (de - iz) * 0.5f * factor;
  const float niz = centro - medio, nde = centro + medio;
  EscribirF(base, rect, niz);
  EscribirF(base, rect + 4, nde);
  g_rects[rect] = {iz, de, niz, nde, factor};
}
}  // namespace bbt_ancho

REX_HOOK_RAW(sub_8220AAD0) {
  const uint32_t rect = ctx.r3.u32 + 8;
  const bool activo = bbt_ancho::Prueba() && bbt_ancho::g_ancho > 1280;
  if (activo) bbt_ancho::Restaurar(base, rect);
  __imp__sub_8220AAD0(ctx, base);
  if (activo) bbt_ancho::Ensanchar(base, rect, false);
}

REX_HOOK_RAW(sub_8220AE88) {
  // Cámara que se coloca de golpe (el editor de niveles la coloca así con valores calculados a partir del rectángulo
  // que lee): su rectángulo guardado no se ensancha, solo su proyección (sub_821C2A10, no se guarda). Se olvida lo que
  // quedara de antes y su ancho de referencia se reinicia, así su proyección se ensancha siempre del todo.
  const uint32_t rect = ctx.r3.u32 + 8;
  const bool activo = bbt_ancho::Prueba() && bbt_ancho::g_ancho > 1280;
  if (activo) bbt_ancho::g_rects.erase(rect);
  __imp__sub_8220AE88(ctx, base);
  if (activo) {   // ancho de referencia: el del rectángulo ya colocado (derecha - izquierda)
    const float iz = bbt_ancho::LeerF(base, rect), de = bbt_ancho::LeerF(base, rect + 4);
    if (std::isfinite(iz) && std::isfinite(de) && de > iz) bbt_ancho::FactorActualizar(rect, de - iz, true);
  }
}
// ===== fin BBT pantalla ancha =====

// ===== BBT: mochila por capas (mod), solo en los jugadores =====
#include <cstdlib>
#include <fstream>
#include <mutex>
#include <string>
#include <unordered_map>
// Mochila siempre visible sin tocar ningún .baf: el hueco de la espalda (kWingClip1 reposo, kWingClip2 movimiento,
// cuadros 0 alas, 1 mochila cohete, 2 hélice, 3/4 copas, 5 bola, 6 gema, 7 sombrero, 8 prisionero, 9 propia de un mod) existe en todos
// los personajes, y sub_82259DE0 lo OCULTA (sub_82170BA8 visible=0) cuando no llevan nada. Aquí, si es un jugador,
// se deja visible con el cuadro elegido. Si el juego pone un objeto, lo muestra él y manda; al quitarlo vuelve la
// mochila. En enemigos (kHeadClip cuadro 5) no se fuerza. Añadir capas a los sprites del cuerpo hacía desaparecer
// personajes de fondo, adornos y miniaturas en los menús, por eso no se toca el .baf.
// El cuadro sale de $HOME/bbt_mochila.txt (-1 = apagada, también si no existe; lo escribe el lanzador).
#include <cmath>
namespace bbt_mochila {
constexpr uint32_t kCabeza = 0x824FD270u, kAla1 = 0x824FD3FCu, kAla2 = 0x824FD400u;
int g_cuadro = -2;
int g_avisos = 0;
std::mutex g_mutex;
std::unordered_map<uint32_t, bool> g_bibliotecas;   // tabla de clips -> ¿es la de los personajes?
std::unordered_map<uint32_t, uint32_t> g_cabeza;    // instancia -> último cuadro de la cabeza
std::unordered_map<uint32_t, int> g_jugador;        // instancia -> número de jugador (0 = jugador 1), si se sabe
std::unordered_map<uint32_t, bool> g_forzada;       // instancia -> la espalda la estamos mostrando nosotros

int g_cuadros[4] = {-1, -1, -1, -1};   // la espalda de cada jugador (bbt_mochila.txt: hasta 4 números)

// Carga la elección de cada jugador la primera vez; devuelve la del jugador 1.
int Cuadro() {
  if (g_cuadro != -2) return g_cuadro;
  if (const char* h = std::getenv("HOME")) {
    std::ifstream f(std::string(h) + "/bbt_mochila.txt");
    for (int k = 0; k < 4; ++k) {
      int v;
      if (!(f >> v)) break;
      g_cuadros[k] = (v < 0 || v > 9) ? -1 : v;
    }
  }
  g_cuadro = g_cuadros[0];
  REXLOG_INFO("BBT mochila: espalda de los jugadores 1-4 = {} {} {} {} (-1 = apagada)", g_cuadros[0], g_cuadros[1],
              g_cuadros[2], g_cuadros[3]);
  return g_cuadro;
}

// La espalda elegida para el jugador de esa instancia (si no se sabe de quién es, la del jugador 1). Con g_mutex tomado.
int CuadroDe(uint32_t inst) {
  Cuadro();
  // Solo el jugador local 1 (plaza 0). Los personajes que no pasan por la espalda de un jugador local (los
  // remotos en LAN) no se anotan: sin mochila nuestra (cada celular solo decide la de su propio jugador).
  auto it = g_jugador.find(inst);
  if (it == g_jugador.end() || it->second != 0) return -1;
  return g_cuadros[0];
}



uint32_t BuscarClip(uint32_t inst, const char* nombre, uint8_t* base) {
  const uint32_t tabla = REX_LOAD_U32(inst + 72), n = REX_LOAD_U32(inst + 76);
  if (!tabla || n == 0 || n > 4096) return 0;
  for (uint32_t k = 0; k < n; ++k) {
    const uint32_t e = tabla + k * 0x44;
    uint32_t i = 0;
    while (nombre[i] && REX_LOAD_U8(e + 4 + i) == static_cast<uint8_t>(nombre[i])) ++i;
    if (!nombre[i] && REX_LOAD_U8(e + 4 + i) == 0) return REX_LOAD_U32(e);
  }
  return 0;
}

bool Personajes(uint32_t inst, uint8_t* base) {
  const uint32_t tabla = REX_LOAD_U32(inst + 72);
  if (!tabla) return false;
  auto it = g_bibliotecas.find(tabla);
  if (it != g_bibliotecas.end()) return it->second;
  const uint32_t ala1 = REX_LOAD_U32(kAla1);
  const bool si = ala1 && BuscarClip(inst, "kWingClip1", base) == ala1;
  g_bibliotecas[tabla] = si;
  if (g_bibliotecas.size() <= 16)
    REXLOG_INFO("BBT mochila: biblioteca {:08X} ({} clips) -> {}", tabla, REX_LOAD_U32(inst + 76),
                si ? "personajes" : "no se toca");
  return si;
}

void Visible(uint32_t inst, uint32_t id, bool visible, uint8_t* base) {
  if (!id || id >= REX_LOAD_U32(inst + 32)) return;
  const uint32_t e = REX_LOAD_U32(inst + 36) + id * 24;
  if (REX_LOAD_U16(e) != id) return;
  REX_STORE_U8(e + 11, visible ? 1 : 0);
}
}  // namespace bbt_mochila

REX_HOOK_RAW(sub_82170A80) {
  const uint32_t inst = ctx.r3.u32, clip = ctx.r4.u32, cuadro = ctx.r5.u32;
  {
    // Con la espalda vacía, sub_82259DE0 la oculta y DESPUÉS elige un cuadro igualmente (el primero, las alas): si
    // esa espalda la estamos mostrando nosotros, se cambia por el cuadro elegido antes de aplicarlo.
    using namespace bbt_mochila;
    static int avisos = 0;
    const uint32_t ala1 = REX_LOAD_U32(kAla1), ala2 = REX_LOAD_U32(kAla2);
    if (inst && ala1 && (clip == ala1 || clip == ala2)) {
      std::lock_guard<std::mutex> l(g_mutex);
      auto it = g_forzada.find(inst);
      const int c = CuadroDe(inst);
      if (it != g_forzada.end() && it->second && c >= 0 && cuadro != static_cast<uint32_t>(c)) {
        if (avisos < 6) {
          ++avisos;
          REXLOG_INFO("BBT mochila: el juego pedía el cuadro {} en la espalda vacía (clip {}) -> {}", cuadro, clip, c);
        }
        ctx.r5.u64 = static_cast<uint32_t>(c);
      }
    }
  }
  __imp__sub_82170A80(ctx, base);
  using namespace bbt_mochila;
  {   // Gema (cuadro 6 de la espalda): su sprite es el clip kBackpackGemClip, de 4 cuadros (0 la mochila de gemas,
      // 1-2 imágenes sueltas, 3 el sombrero dorado). En partida acaba en el 3; con la espalda forzada se mantiene en
      // kCuadroGema. El juego elige cuadros de cada personaje en cada fotograma, así que basta con corregirlo aquí.
    constexpr uint32_t kCuadroGema = 0;
    static std::unordered_map<uint32_t, uint32_t> gema_por_tabla;   // tabla de clips -> número de kBackpackGemClip
    static int avisos_g = 0;
    uint32_t g = 0, actual = 0;
    bool corregir = false;
    {
      std::lock_guard<std::mutex> l(g_mutex);
      if (inst && CuadroDe(inst) == 6) {
        auto fz = g_forzada.find(inst);
        if (fz != g_forzada.end() && fz->second) {
          const uint32_t tabla = REX_LOAD_U32(inst + 72);
          auto it = gema_por_tabla.find(tabla);
          if (it == gema_por_tabla.end()) it = gema_por_tabla.emplace(tabla, BuscarClip(inst, "kBackpackGemClip", base)).first;
          g = it->second;
          if (g && g < REX_LOAD_U32(inst + 32)) {
            const uint32_t e = REX_LOAD_U32(inst + 36) + g * 24;
            if (REX_LOAD_U16(e) == g) {
              actual = REX_LOAD_U32(e + 4);
              corregir = actual != kCuadroGema + 1;   // el estado guarda el cuadro contando desde 1
            }
          }
        }
      }
    }
    if (corregir) {
      if (avisos_g < 12) {
        ++avisos_g;
        REXLOG_INFO("BBT mochila: gema {:08X} (clip {}) estaba en el cuadro {} -> {}", inst, g, actual - 1, kCuadroGema);
      }
      const uint64_t r3 = ctx.r3.u64, r4 = ctx.r4.u64, r5 = ctx.r5.u64;
      ctx.r3.u64 = inst; ctx.r4.u64 = g; ctx.r5.u64 = kCuadroGema;
      __imp__sub_82170A80(ctx, base);
      ctx.r3.u64 = r3; ctx.r4.u64 = r4; ctx.r5.u64 = r5;
    }
  }
  const uint32_t cabeza = REX_LOAD_U32(kCabeza);
  if (!inst || !cabeza || clip != cabeza) return;
  std::lock_guard<std::mutex> l(g_mutex);
  g_cabeza[inst] = cuadro;
  if (cuadro != 5) return;
  auto it = g_forzada.find(inst);
  if (it == g_forzada.end() || !it->second) return;
  it->second = false;                                 // era un enemigo: quitarle la mochila que le pusimos
  Visible(inst, REX_LOAD_U32(kAla1), false, base);
  Visible(inst, REX_LOAD_U32(kAla2), false, base);
  if (g_avisos < 20) { ++g_avisos; REXLOG_INFO("BBT mochila: instancia {:08X} es enemigo -> mochila quitada", inst); }
}

REX_HOOK_RAW(sub_82170BA8) {
  const uint32_t inst = ctx.r3.u32, clip = ctx.r4.u32, vis = ctx.r5.u32;
  __imp__sub_82170BA8(ctx, base);
  using namespace bbt_mochila;
  const uint32_t ala1 = REX_LOAD_U32(kAla1), ala2 = REX_LOAD_U32(kAla2);
  if (!inst || !ala1 || (clip != ala1 && clip != ala2)) return;
  std::lock_guard<std::mutex> l(g_mutex);
  if (vis) { g_forzada[inst] = false; return; }       // el juego pone un objeto en la espalda: manda él
  const int c = CuadroDe(inst);
  if (c < 0) { g_forzada[inst] = false; return; }   // ese jugador no lleva mochila
  if (!Personajes(inst, base)) return;
  auto it = g_cabeza.find(inst);
  if (it != g_cabeza.end() && it->second == 5) return;   // enemigo
  if (c >= 9) {   // cuadro de un mod: solo si el hueco de la espalda lo tiene (+2 de su estado = cuántos cuadros)
    static int avisos9 = 0;
    if (clip >= REX_LOAD_U32(inst + 32)) return;
    const uint32_t e = REX_LOAD_U32(inst + 36) + clip * 24;
    if (REX_LOAD_U16(e) != clip) return;
    const uint32_t n = REX_LOAD_U16(e + 2);
    if (avisos9 < 4) { ++avisos9; REXLOG_INFO("BBT mochila: clip {} tiene {} cuadros", clip, n); }
    if (static_cast<uint32_t>(c) >= n) return;
  }
  ctx.r3.u64 = inst; ctx.r4.u64 = clip; ctx.r5.u64 = 1;
  __imp__sub_82170BA8(ctx, base);
  ctx.r3.u64 = inst; ctx.r4.u64 = clip; ctx.r5.u64 = static_cast<uint32_t>(c);
  __imp__sub_82170A80(ctx, base);
  g_forzada[inst] = true;
  if (g_avisos < 20) { ++g_avisos; REXLOG_INFO("BBT mochila: instancia {:08X} clip {} -> mochila (cuadro {})", inst, clip, c); }
}
// sub_82259DE0 (lógica de la espalda) recibe el soporte de la animación (+4 = instancia). Quien la llama sabe qué
// jugador es: en un nivel (vuelve a 8229DF40) el número de jugador está en r29, en la zona de niveles (821EE380) en
// r28, empezando en 0. Se apunta para que la mochila solo la lleve el jugador 1.
REX_HOOK_RAW(sub_82259DE0) {
  const uint32_t pj = ctx.r3.u32, lr = static_cast<uint32_t>(ctx.lr);
  int jugador = -1;
  if (lr == 0x8229DF40u) jugador = static_cast<int>(ctx.r29.u32);
  else if (lr == 0x821EE380u) jugador = static_cast<int>(ctx.r28.u32);
  // En LAN los personajes remotos también pasan por aquí como plaza 0. El local tiene su objeto de control en +0x10
  // del objeto del jugador (r31); el remoto (lo mueve la red) no: sin objeto de control -> no es nuestro jugador.
  if (lr == 0x8229DF40u && BbtRolRed() != 0 && ctx.r31.u32 >= 0x10000u && REX_LOAD_U32(ctx.r31.u32 + 16) == 0) {
    if (pj >= 0x10000u) {
      std::lock_guard<std::mutex> l(bbt_mochila::g_mutex);
      if (bbt_mochila::g_jugador.erase(REX_LOAD_U32(pj + 4))) {
        static int avisos_r = 0;
        if (avisos_r < 8) { ++avisos_r; REXLOG_INFO("BBT mochila: instancia {:08X} es remota (sin control)", REX_LOAD_U32(pj + 4)); }
      }
    }
    jugador = -1;
  }
  if (pj >= 0x10000u && jugador >= 0 && jugador < 4) {
    const uint32_t inst = REX_LOAD_U32(pj + 4);
    std::lock_guard<std::mutex> l(bbt_mochila::g_mutex);
    const auto r = bbt_mochila::g_jugador.insert_or_assign(inst, jugador);
    static int avisos = 0;
    if (r.second && avisos < 16) {
      ++avisos;
      REXLOG_INFO("BBT mochila: instancia {:08X} es el jugador {} (lr {:08X})", inst, jugador + 1, lr);
    }
  }
  __imp__sub_82259DE0(ctx, base);
}
// ===== fin BBT mochila =====

void BbtNotaPanel(uint32_t lr);   // definida más abajo
REX_HOOK_RAW(sub_821AADA8) {
  const uint32_t lr = uint32_t(ctx.lr);
  BbtNotaPanel(lr);
  // Paneles del editor de niveles (medidos con --bbt_ui_diag).
  if (lr == 0x821F4978u || lr == 0x821F4AC4u || lr == 0x821F55C8u || lr == 0x821CE774u ||
      lr == 0x821CE830u || lr == 0x821CEAB4u || lr == 0x821D4DE0u)
    BbtMarcaEditor();
  BbtDiagNota(2, lr);
  if (lr >= 0x821F1618u && lr < 0x821F1FE8u) {
    bbt_ctx::g_custom.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
    // Pantalla de carga con solo el botón de saltar: únicamente si se llega a la personalización desde
    // el menú principal (no desde la tienda ni desde la pausa, ya jugando).
    if (bbt_ctx::g_desde_menu.load(std::memory_order_relaxed))
      bbt_ctx::g_tras_custom.store(true, std::memory_order_relaxed);
    bbt_ctx::g_desde_menu.store(false, std::memory_order_relaxed);   // tras la personalización ya se juega
    { bbt_ctx::g_editor.store(0, std::memory_order_relaxed); bbt_ctx::g_en_editor.store(false, std::memory_order_relaxed); }   // se sale del editor al pasar por la personalización
  }
  else {   // cualquier otro panel (ajustes y otros menús): nunca aparece jugando
    bbt_ctx::g_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
    bbt_ctx::g_panel.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  }
  __imp__sub_821AADA8(ctx, base);
}

// Dibujo del mundo del juego: sub_822F01D0 llamada desde sub_821C4C60 (0x821C4C60-0x821C4D70).
REX_HOOK_RAW(sub_822F01D0) {
  const uint32_t lr = uint32_t(ctx.lr);
  BbtDiagNota(4, lr);
  if (lr == 0x821C4D2Cu) {
    bbt_ctx::g_mundo.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
    // Diagnóstico: fotogramas por segundo que dibuja el juego (una vez por fotograma).
    if (REXCVAR_GET(bbt_ui_diag)) {
      static int64_t fps_inicio = 0;
      static int fps_cuenta = 0;
      const int64_t ahora = bbt_ctx::AhoraMs();
      if (fps_inicio == 0) fps_inicio = ahora;
      ++fps_cuenta;
      if (ahora - fps_inicio >= 1000) {
        REXLOG_INFO("BBT dibujos de escena por segundo: {:.0f}", fps_cuenta * 1000.0 / double(ahora - fps_inicio));
        fps_inicio = ahora;
        fps_cuenta = 0;
      }
    }
  }
  else if (lr == 0x82364608u) {   // escenario de los menús (título, menú principal, ajustes)
    bbt_ctx::g_frontend.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  }
  __imp__sub_822F01D0(ctx, base);
}

// 0 = partida, 1 = menú, 2 = pausa, 3 = personalización (4 = cinemática, pendiente).
static jint BbtContextoCalculado() {
  const int64_t t = bbt_ctx::AhoraMs();
  constexpr int64_t kVentana = 150;
  // Logos y pantalla de The Behemoth: hasta ver el escenario de los menús (el título), siempre menú.
  if (bbt_ctx::g_frontend.load(std::memory_order_relaxed) == 0) return 6;   // logos: sin botones
  // Pausa: el componente de pausa CON su lista de opciones. La tienda usa el mismo componente
  // (misma cadena de llamadas), pero sin lista: así se distinguen.
  if (t - bbt_ctx::g_pausa.load(std::memory_order_relaxed) < kVentana) {
    static int64_t pausa_con_lista = 0;
    if (t - bbt_ctx::g_lista.load(std::memory_order_relaxed) < kVentana) {
      pausa_con_lista = t;
      return 2;
    }
    // Al cambiar de submenú la lista desaparece un instante; en línea el juego no se detiene y parecería la
    // partida. Si la lista se vio hace poco y el menú no se está cerrando, sigue siendo la pausa.
    // (En la zona de la tienda el componente de pausa sigue dibujándose sin lista; si ya se consultan acciones en
    //  partida, la pausa se cerró: no se espera. También en red: con la LAN siempre activa, la historia normal
    //  también tiene sesión de anfitrión.)
    if (t - pausa_con_lista < 600 && t - bbt_ctx::g_pausa_cierre.load(std::memory_order_relaxed) >= kVentana &&
        !BbtConsultasDePartida(t - 300))
      return 2;
  }
  // Sala de espera en línea: antes que la cinemática (dibuja el mundo sin consultar acciones).
  // El invitado ve la misma sala con otros controles (descargar playlist, cancelar, recorrer playlists).
  // Pantallas en línea: sin partida aún = lista de partidas (11), anfitrión = sala (9), invitado = su sala (10).
  if (t - bbt_ctx::g_sala.load(std::memory_order_relaxed) < 400) {
    const int rol = BbtRolRed();
    return rol == 2 ? 10 : rol == 1 ? 9 : 11;
  }
  // Personalización antes que la tienda: al salir de ella puede abrirse la personalización.
  if (t - bbt_ctx::g_custom.load(std::memory_order_relaxed) < kVentana) return 3;
  // Tienda de prisioneros: partida, aunque reutilice el panel del menú de pausa.
  if (t - bbt_ctx::g_tienda.load(std::memory_order_relaxed) < kVentana) return 0;
  // Editor de niveles: sus menús, y 1,5 s tras cerrar cada panel (transiciones entre ellos).
  // (salvo que el juego ya consulte botones de acción: entonces ya se está jugando o editando)
  if (t - bbt_ctx::g_editor.load(std::memory_order_relaxed) < 1500 &&
      !BbtAccionesSostenidas(t, 250)) return 7;
  // Menú principal: escenario del teatro + ventana emergente, sin paneles ni listas (submenús).
  if (t - bbt_ctx::g_frontend.load(std::memory_order_relaxed) < kVentana &&
      t - bbt_ctx::g_popup.load(std::memory_order_relaxed) < kVentana &&
      bbt_ctx::g_popup_tipo.load(std::memory_order_relaxed) == 0 &&
      t - bbt_ctx::g_panel.load(std::memory_order_relaxed) >= kVentana &&
      t - bbt_ctx::g_lista.load(std::memory_order_relaxed) >= kVentana) {
    // Menú principal (o una ventana idéntica, como la pausa de crear nivel): aún no se ha jugado.
    bbt_ctx::g_desde_menu.store(true, std::memory_order_relaxed);
    bbt_ctx::g_tras_custom.store(false, std::memory_order_relaxed);
    return 8;
  }
  // Dentro de la zona del editor, cualquier menú es "editor" (botones automáticos).
  const bool en_editor = bbt_ctx::g_editor.load(std::memory_order_relaxed) != 0;
  if (t - bbt_ctx::g_menu.load(std::memory_order_relaxed) < kVentana) return en_editor ? 7 : 1;
  if (t - bbt_ctx::g_lista.load(std::memory_order_relaxed) < kVentana &&
      t - bbt_ctx::g_pausa_cierre.load(std::memory_order_relaxed) >= kVentana) return en_editor ? 7 : 1;
  // Escenario del teatro sin ningún menú encima: cinemática (o la pantalla del título).
  if (t - bbt_ctx::g_frontend.load(std::memory_order_relaxed) < kVentana)
    return bbt_ctx::g_menu.load(std::memory_order_relaxed) == 0
               ? (bbt_ctx::g_titulo_superado.load(std::memory_order_relaxed) ? 1 : 5)
               : 4;   // 5 título, 4 cinemática
  // Tras confirmar "salir al menú" hay ~1 s de transición sin interfaz: seguir en menú.
  {   // tras "salir al menú" hay una transición sin interfaz: seguir en menú
    const int64_t ds = t - bbt_ctx::g_salida_menu.load(std::memory_order_relaxed);
    // Local: 1,5 s. LAN (el juego sigue corriendo detrás del diálogo): hasta 4 s mientras no pida
    // acciones de partida; si se dijo "no", las vuelve a pedir y se juega de nuevo.
    if (BbtRolRed() == 0 ? ds < 1500 : (ds < 4000 && !BbtAccionesSostenidas(t, 250))) return 1;
  }
  // Red LAN: la pausa se cierra antes de abrir la ventana elegida; mientras se cierra,
  // si su lista de opciones sigue en pantalla no se eligió "continuar": seguir con los botones de pausa.
  if (BbtRolRed() != 0 &&
      t - bbt_ctx::g_pausa_cierre.load(std::memory_order_relaxed) < kVentana &&
      t - bbt_ctx::g_lista.load(std::memory_order_relaxed) < kVentana) return 2;
  if (t - bbt_ctx::g_mundo.load(std::memory_order_relaxed) < kVentana) {
    // En la zona del editor, o justo después del menú principal, la escena sola no basta: hace
    // falta que el juego consulte botones de acción. La primera vez que lo hace, se juega ya.
    const bool acciones = BbtConsultasDePartida(t - 300);
    if (acciones) bbt_ctx::g_desde_menu.store(false, std::memory_order_relaxed);
    // La marca de la pantalla de carga solo se apaga con acciones sostenidas: la primera vez,
    // el juego consulta acciones un instante mientras prepara la partida.
    const bool acciones_firmes = BbtAccionesSostenidas(t, 250);
    if (acciones_firmes) bbt_ctx::g_tras_custom.store(false, std::memory_order_relaxed);
    if (!BbtAccionesSostenidas(t, 250) && (bbt_ctx::g_editor.load(std::memory_order_relaxed) != 0 ||
                      bbt_ctx::g_desde_menu.load(std::memory_order_relaxed)))
      return 7;
    // Pantalla de carga tras la personalización (se salta con Start): solo el botón Skip.
    if (!acciones_firmes && bbt_ctx::g_tras_custom.load(std::memory_order_relaxed)) return 4;
    return 0;
  }
  return 1;   // sin mundo: logos, ajustes, pantallas de carga... -> controles de menú
}

// Contexto para los controles táctiles. Mientras una ventana del sistema (Xbox Live: estadísticas, tarjetas...)
// está abierta, o se cerró hace menos de 500 ms, el juego deja de dibujar su menú y el cálculo daría "partida" un
// instante: se mantiene el último contexto que no era partida (por ejemplo, la pausa).
static jint BbtContextoTactil() {
  static std::atomic<int64_t> ui_hasta{0};
  static std::atomic<int> ultimo{1};
  const int64_t t = bbt_ctx::AhoraMs();
  if (rex::kernel::xam::xeXamIsUIActive()) ui_hasta.store(t + 500, std::memory_order_relaxed);
  static std::atomic<int64_t> ultimo_ms{0};
  const jint c = BbtContextoCalculado();
  if (c == 5 || c == 6 || c == 8) bbt_ctx::g_en_editor.store(false, std::memory_order_relaxed);   // fuera del editor
  // Ventana de resultados al terminar un nivel (también en LAN): solo Y (reiniciar).
  if (c == 0 || c == 9 || c == 10) {
      const auto r = bbt_ctx::g_resultados.load(std::memory_order_relaxed);
      if (r != 0 && (long long)(bbt_ctx::AhoraMs() - r) < 500) return 12;
  }
  if (c == 0 && t < ui_hasta.load(std::memory_order_relaxed)) return ultimo.load(std::memory_order_relaxed);
  // Al salir de la pausa hacia "partida", se sigue en pausa hasta que el juego consulte los botones de acción: al
  // reanudar lo hace enseguida; al abrir otra pantalla desde la pausa (Player Stats...), en la transición no se dibuja
  // ningún menú ni se consultan acciones, y sin esto saldrían los botones de partida. Como mucho 3 s.
  // (Vale para la pausa y para cualquier pantalla abierta desde ella: estadísticas, leaderboards y sus listas.)
  static std::atomic<bool> desde_pausa{false};
  if (c == 2) desde_pausa.store(true, std::memory_order_relaxed);
  else if (c == 5 || c == 6 || c == 8) desde_pausa.store(false, std::memory_order_relaxed);   // título, logos, menú principal
  if (c == 0 && desde_pausa.load(std::memory_order_relaxed)) {
    if (BbtConsultasDePartida(t - 300) || t - ultimo_ms.load(std::memory_order_relaxed) >= 3000)
      desde_pausa.store(false, std::memory_order_relaxed);   // se reanudó la partida
    else
      return ultimo.load(std::memory_order_relaxed);
  }
  if (c != 0) {
    ultimo.store(c, std::memory_order_relaxed);
    ultimo_ms.store(t, std::memory_order_relaxed);
  }
  return c;
}

extern "C" int64_t BbtUltimaConsulta(uint32_t id);   // definida al final del archivo

// BBT_LUA2: evento "situacion" para los scripts de los mods (nativeGetContext se consulta sin parar desde Java).
static void BbtLuaSituacion(int c) {
  static int actual = -1, candidata = -1;
  static int64_t desde = 0;
  const int64_t t = bbt_ctx::AhoraMs();
  if (c != candidata) {
    candidata = c;
    desde = t;
    return;
  }
  if (c != actual && t - desde >= 250) {
    const int anterior = actual;
    actual = c;
    if (bbt_lua::HayEvento("situacion")) bbt_lua::Situacion(c, anterior);
  }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeGetContext(JNIEnv*, jclass) {
  jint c = BbtContextoTactil();
  // BBT_CTX_TRANSICIONES: la pausa pedida (botones de pausa al instante al pulsar Start) solo si el juego estaba
  // consultando acciones: en una transición o donde no se puede pausar, Start no abre la pausa y no deben salir sus
  // botones un momento.
  if (c == 0 && bbt_pausa::Ms() - bbt_pausa::pedida.load(std::memory_order_relaxed) < 800 &&
      BbtConsultasDePartida(bbt_ctx::AhoraMs() - 300)) c = 2;   // pausa pedida
  // Telón: solo ocultar botones (c = 6) si el juego lleva >800ms sin consultar
  // NINGUNA acción/movimiento de partida (IDs 13..31), evitando falsos positivos en barandales.
  if (c == 0 && !bbt_ctx::g_en_editor.load(std::memory_order_relaxed)) {
    const int64_t ahora = bbt_ctx::AhoraMs();
    // Telón (salir o reiniciar un nivel, entrar o salir de un capítulo): sin consultar acciones, se ocultan los
    // botones. 1,2 s: salir de la tienda (~0,85 s) ya no los oculta; el telón y la carga de los niveles sí.
    constexpr int64_t kTelonMs = 1200;
    if (BbtUltimaConsulta(31) != 0 && !BbtConsultasDePartida(ahora - kTelonMs)) c = 6;
  }
  bbt_pausa::ctx.store(c, std::memory_order_relaxed);
  BbtLuaSituacion(c);
  return c;
}
#endif
// ===== fin BBT =====

// ===== BBT: espera eficiente a la GPU =====
// Idea de ring_wait.cpp, de BattleBlockRecomp-NX (DashX - Andres Arevalo, GPL-3.0), con las
// direcciones de BattleBlock Theater (las de ese archivo son de otro juego).
// sub_822EB330 es una vuelta del bucle con el que el Direct3D del juego espera a que la GPU consuma
// su anillo de órdenes: r3 = estado de la espera, cuya primera palabra es el dispositivo. La función
// hace una pausa con db16cyc (que recompilada no pausa nada), mira el progreso de la GPU en la
// palabra apuntada por [dispositivo + 11024] y devuelve 1 para seguir esperando o 0 para parar.
// Cuando devuelve 1, dormimos hasta que esa palabra cambie o pase 1 ms, en lugar de girar.
REXCVAR_DEFINE_BOOL(bbt_ring_wait_sleep, true, "BBT",
                    "Dormir mientras el juego espera a la GPU, en lugar de ocupar un núcleo");
REXCVAR_DEFINE_INT32(bbt_ring_wait_spin, 100, "BBT",
                     "Comprobaciones rápidas antes de dormir en la espera a la GPU");
REXCVAR_DEFINE_INT32(bbt_ring_wait_step_us, 20, "BBT",
                     "Microsegundos de cada paso de espera a la GPU");
REX_HOOK_RAW(sub_822EB330) {
  if (!REXCVAR_GET(bbt_ring_wait_sleep)) {
    __imp__sub_822EB330(ctx, base);
    return;
  }
  const uint32_t estado = ctx.r3.u32;
  const uint32_t dispositivo = estado ? REX_LOAD_U32(estado) : 0;
  const uint32_t palabra = dispositivo ? REX_LOAD_U32(dispositivo + 11024) : 0;
  const uint32_t antes = palabra ? REX_LOAD_U32(palabra) : 0;
  __imp__sub_822EB330(ctx, base);
  if (ctx.r3.u32 == 1 && palabra) {
    static bool registrado = false;
    if (!registrado) {
      registrado = true;
      REXLOG_INFO("BBT: espera eficiente a la GPU activa (palabra vigilada {:08X})", palabra);
    }
    const int giros = REXCVAR_GET(bbt_ring_wait_spin);
    const int paso_us = std::max(1, int(REXCVAR_GET(bbt_ring_wait_step_us)));
    for (int i = 0; i < giros && REX_LOAD_U32(palabra) == antes; ++i)
      std::this_thread::yield();
    for (int t = 0; t < 1000 && REX_LOAD_U32(palabra) == antes; t += paso_us)
      std::this_thread::sleep_for(std::chrono::microseconds(paso_us));
  }
}
// ===== fin BBT =====

// ===== BBT: diagnóstico de fotogramas por segundo =====
// sub_822EE100 es la única función del juego que llama a VdSwap: se ejecuta una vez por fotograma presentado.
// Fotogramas por segundo (x10), siempre, para el contador de la capa táctil (Ajustes > Pantalla).
std::atomic<int> g_bbt_fps_x10{0};
REX_HOOK_RAW(sub_822EE100) {
  {
    static int64_t inicio = 0;
    static int cuenta = 0;
    const int64_t ahora = bbt_input::bbt_live::AhoraMs();
    if (inicio == 0) inicio = ahora;
    ++cuenta;
    if (ahora - inicio >= 500) {
      g_bbt_fps_x10.store(int(cuenta * 10000.0 / double(ahora - inicio)), std::memory_order_relaxed);
      inicio = ahora;
      cuenta = 0;
    }
  }
  if (REXCVAR_GET(bbt_ui_diag)) {
    static int64_t inicio = 0;
    static int cuenta = 0;
    const int64_t ahora = bbt_ctx::AhoraMs();
    if (inicio == 0) inicio = ahora;
    ++cuenta;
    if (ahora - inicio >= 1000) {
      REXLOG_INFO("BBT fps del juego: {:.1f}", cuenta * 1000.0 / double(ahora - inicio));
      inicio = ahora;
      cuenta = 0;
    }
  }
  __imp__sub_822EE100(ctx, base);
}
// ===== fin BBT =====

// ===== BBT: hilos principales en los núcleos rápidos =====
// Android movía a menudo el hilo principal del juego a los núcleos pequeños (usa ~30% de un núcleo,
// pero en ráfagas al principio de cada fotograma), y en escenas con más dibujos (animaciones de las
// puertas de nivel) los fotogramas pasaban de 16,7 ms: el juego bajaba de 60 a 30 fps.
// Con --bbt_big_cores=true, los hilos "Main XThread" y "GPU Commands" se fijan en todos los núcleos
// salvo los del grupo más lento (en el Pixel 8 Pro: 4-8).
#if defined(__ANDROID__)
#include <sched.h>
#include <dirent.h>
#include <climits>
#include <fstream>
#include <vector>
#include <algorithm>
REXCVAR_DEFINE_BOOL(bbt_big_cores, false, "BBT",
                    "Mantener los hilos principales del juego en los núcleos medianos y grandes");
namespace bbt_nucleos {
cpu_set_t MascaraRapidos() {
  cpu_set_t m;
  CPU_ZERO(&m);
  std::vector<std::pair<int, long>> frecuencias;
  long minima = LONG_MAX;
  for (int c = 0; c < CPU_SETSIZE && c < 64; ++c) {
    std::ifstream in("/sys/devices/system/cpu/cpu" + std::to_string(c) + "/cpufreq/cpuinfo_max_freq");
    long f;
    if (!(in >> f)) continue;
    frecuencias.push_back({c, f});
    minima = std::min(minima, f);
  }
  for (auto& [c, f] : frecuencias)
    if (f > minima) CPU_SET(c, &m);
  return m;
}
void Bucle() {
  std::this_thread::sleep_for(std::chrono::seconds(8));
  if (!REXCVAR_GET(bbt_big_cores)) return;
  const cpu_set_t mascara = MascaraRapidos();
  if (CPU_COUNT(&mascara) == 0) return;
  std::vector<int> hechos;
  for (;;) {
    if (DIR* d = opendir("/proc/self/task")) {
      while (dirent* e = readdir(d)) {
        const int tid = atoi(e->d_name);
        if (tid <= 0 || std::find(hechos.begin(), hechos.end(), tid) != hechos.end()) continue;
        std::ifstream comm(std::string("/proc/self/task/") + e->d_name + "/comm");
        std::string nombre;
        std::getline(comm, nombre);
        if (nombre.rfind("Main XThread", 0) == 0 || nombre.rfind("GPU Commands", 0) == 0) {
          if (sched_setaffinity(tid, sizeof(mascara), &mascara) == 0)
            REXLOG_INFO("BBT: hilo '{}' ({}) fijado en {} núcleos rápidos", nombre, tid, CPU_COUNT(&mascara));
          hechos.push_back(tid);
        }
      }
      closedir(d);
    }
    std::this_thread::sleep_for(std::chrono::seconds(5));
  }
}
struct Arranque {
  Arranque() { std::thread(Bucle).detach(); }
} arranque;
}  // namespace bbt_nucleos
#endif
// ===== fin BBT =====

// ===== BBT: salir del título en cuanto se pulse un botón =====
// El título solo lleva al menú principal, que tarda ~1 s en empezar a dibujarse: en cuanto se pulse
// un botón (táctil o mando) con el escenario del teatro en pantalla y sin menús vistos, pasamos ya a
// los controles de menú.
#if defined(__ANDROID__)
void BbtDesbloquearLogrosOnline();   // definida más abajo
namespace bbt_input {
void BbtTituloPulsado() {
  if (bbt_ctx::g_titulo_superado.load(std::memory_order_relaxed)) return;
  if (bbt_ctx::g_frontend.load(std::memory_order_relaxed) != 0 &&
      bbt_ctx::g_menu.load(std::memory_order_relaxed) == 0)
  {
    bbt_ctx::g_titulo_superado.store(true, std::memory_order_relaxed);
    BbtDesbloquearLogrosOnline();
  }
}
}  // namespace bbt_input
#endif
// ===== fin BBT =====

// ===== BBT: pantalla de logros =====
// Al elegir "Logros" en el menú, el juego llama a XamShowAchievementsUI (un esbozo vacío en el runtime)
// desde sub_822D76F8. Interceptamos esa llamada y enviamos la lista de logros del gestor del
// runtime a GameActivity.showAchievementList, que la muestra en una pantalla de Android.
#if defined(__ANDROID__)
#include <SDL3/SDL_system.h>
#include <jni.h>
#include <rex/kernel/xboxkrnl/video.h>
#include <rex/system/achievement_manager.h>
#include <rex/system/kernel_state.h>
namespace bbt_logros {
// BBT_ICONOS_LISTA: imagen del logro (PNG de la sección de imágenes del XDBF) en base64.
std::string ImagenBase64(uint32_t image_id) {
  if (!image_id) return {};
  auto* ks = rex::system::kernel_state();
  if (!ks) return {};
  const auto db = ks->title_xdbf();
  if (!db.is_valid()) return {};
  const auto b = db.GetEntry(rex::system::util::XdbfSection::kImage, static_cast<uint64_t>(image_id));
  if (!b || b.size == 0 || b.size > 512 * 1024) return {};
  static const char* k = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
  std::string r;
  r.reserve((b.size + 2) / 3 * 4);
  for (size_t i = 0; i < b.size; i += 3) {
    uint32_t v = uint32_t(b.buffer[i]) << 16;
    if (i + 1 < b.size) v |= uint32_t(b.buffer[i + 1]) << 8;
    if (i + 2 < b.size) v |= b.buffer[i + 2];
    r += k[(v >> 18) & 63];
    r += k[(v >> 12) & 63];
    r += i + 1 < b.size ? k[(v >> 6) & 63] : '=';
    r += i + 2 < b.size ? k[v & 63] : '=';
  }
  return r;
}
std::string Escapar(const std::string& texto) {
  std::string r;
  for (char c : texto) {
    if (c == '"' || c == '\\') { r += '\\'; r += c; }
    else if (c == '\n') r += "\\n";
    else if (static_cast<unsigned char>(c) >= 0x20) r += c;
  }
  return r;
}
void MostrarLista() {
  auto* ks = rex::system::kernel_state();
  if (!ks) return;
  auto* gestor = &ks->achievements();
  if (!gestor) return;
  std::string json = "[";
  bool primero = true;
  static bool listado = false;
  for (const auto& a : gestor->ListAchievements()) {
    if (!listado) REXLOG_INFO("BBT logro {}: {} ({} G) - {}", a.id, a.label, a.gamerscore, a.description);
    const bool hecho = gestor->IsUnlocked(a.id);
    const std::string& desc =
        (hecho || a.unachieved_description.empty()) ? a.description : a.unachieved_description;
    json += fmt::format("{}{{\"n\":\"{}\",\"d\":\"{}\",\"g\":{},\"u\":{},\"i\":\"{}\"}}", primero ? "" : ",",
                        Escapar(a.label), Escapar(desc), a.gamerscore, hecho ? 1 : 0, ImagenBase64(a.image_id));
    primero = false;
  }
  listado = true;
  json += "]";
  JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  jobject actividad = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !actividad) return;
  jclass clase = env->GetObjectClass(actividad);
  jmethodID metodo = env->GetMethodID(clase, "showAchievementList", "(Ljava/lang/String;)V");
  if (metodo) {
    jstring texto = env->NewStringUTF(json.c_str());
    env->CallVoidMethod(actividad, metodo, texto);
    env->DeleteLocalRef(texto);
  }
  if (env->ExceptionCheck()) env->ExceptionClear();
  env->DeleteLocalRef(clase);
  env->DeleteLocalRef(actividad);
  REXLOG_INFO("BBT: pantalla de logros abierta");
}
}  // namespace bbt_logros
REX_HOOK_RAW(sub_822D76F8) {
  bbt_logros::MostrarLista();
  __imp__sub_822D76F8(ctx, base);
}
#endif
// ===== fin BBT =====

// ===== BBT: mensaje de noticias personalizado =====
// El texto 931 de la tabla de textos del juego es el mensaje de las noticias del menú ("Sign in to
// Xbox LIVE for messages and news..."). Lo sustituimos por el de BBT_NEWS_TEXT (UTF-8, lo pone
// GameActivity: el de los ajustes o uno traducido por defecto), copiado una vez a memoria del juego.
#if defined(__ANDROID__)
#include <rex/system/xmemory.h>
void BbtNoticias(PPCContext& ctx, uint8_t* base) {
  static uint32_t texto_guest = 0;
  static bool intentado = false;
  if (!intentado) {
    intentado = true;
    const char* v = std::getenv("BBT_NEWS_TEXT");
    if (!v || !*v) return;
    // UTF-8 -> UTF-16 (solo el plano básico, suficiente para cualquier idioma del juego).
    std::vector<uint16_t> u16;
    for (const unsigned char* c = reinterpret_cast<const unsigned char*>(v); *c && u16.size() < 400;) {
      uint32_t cp;
      if (*c < 0x80) { cp = *c++; }
      else if ((*c & 0xE0) == 0xC0 && c[1]) { cp = ((c[0] & 0x1F) << 6) | (c[1] & 0x3F); c += 2; }
      else if ((*c & 0xF0) == 0xE0 && c[1] && c[2]) {
        cp = ((c[0] & 0x0F) << 12) | ((c[1] & 0x3F) << 6) | (c[2] & 0x3F); c += 3;
      } else { ++c; continue; }
      u16.push_back(uint16_t(cp));
    }
    u16.push_back(0);
    auto* ks = rex::system::kernel_state();
    if (!ks) return;
    texto_guest = ks->memory()->SystemHeapAlloc(uint32_t(u16.size() * 2));
    if (!texto_guest) return;
    for (size_t i = 0; i < u16.size(); ++i) {
      base[texto_guest + 2 * i] = uint8_t(u16[i] >> 8);      // big-endian, como la Xbox
      base[texto_guest + 2 * i + 1] = uint8_t(u16[i] & 0xFF);
    }
    REXLOG_INFO("BBT: mensaje de noticias personalizado ({} caracteres)", u16.size() - 1);
  }
  if (texto_guest) ctx.r3.u64 = texto_guest;
}
// "Xbox LIVE Game" (texto 2) en el menú principal: con la LAN activada, el texto que pone el lanzador
// (BBT_LAN_GAME_TEXT, ya traducido). Sin LAN o sin texto, el original.
void BbtTextoLanGame(PPCContext& ctx, uint8_t* base) {
  static uint32_t texto_guest = 0;
  static bool intentado = false;
  if (!intentado) {
    intentado = true;
    const char* lan = std::getenv("BBT_RED_PRUEBA");
    const char* v = std::getenv("BBT_LAN_GAME_TEXT");
    if (!lan || lan[0] != '1' || !v || !*v) return;
    std::vector<uint16_t> u16;
    for (const unsigned char* c = reinterpret_cast<const unsigned char*>(v); *c && u16.size() < 64;) {
      uint32_t cp;
      if (*c < 0x80) { cp = *c++; }
      else if ((*c & 0xE0) == 0xC0 && c[1]) { cp = ((c[0] & 0x1F) << 6) | (c[1] & 0x3F); c += 2; }
      else if ((*c & 0xF0) == 0xE0 && c[1] && c[2]) {
        cp = ((c[0] & 0x0F) << 12) | ((c[1] & 0x3F) << 6) | (c[2] & 0x3F); c += 3;
      } else { ++c; continue; }
      u16.push_back(uint16_t(cp));
    }
    u16.push_back(0);
    auto* ks = rex::system::kernel_state();
    if (!ks) return;
    texto_guest = ks->memory()->SystemHeapAlloc(uint32_t(u16.size() * 2));
    if (!texto_guest) return;
    for (size_t i = 0; i < u16.size(); ++i) {
      base[texto_guest + 2 * i] = uint8_t(u16[i] >> 8);
      base[texto_guest + 2 * i + 1] = uint8_t(u16[i] & 0xFF);
    }
  }
  if (texto_guest) ctx.r3.u64 = texto_guest;
}
#endif
// ===== fin BBT =====

#include <map>
#include <mutex>
#include <string>
#include <vector>
// BBT_TEXTO_LANZADOR: frase propia para el juego (UTF-16 big-endian en memoria del juego), tomada de una variable de
// entorno que pone GameActivity en el idioma del lanzador. Se crea una vez por variable; 0 si no está definida.
uint32_t BbtTextoGuest(const char* variable, uint8_t* base) {
  static std::mutex mx;
  static std::map<std::string, uint32_t> cache;
  std::lock_guard<std::mutex> lock(mx);
  auto it = cache.find(variable);
  if (it != cache.end()) return it->second;
  uint32_t g = 0;
  const char* v = std::getenv(variable);
  if (v && *v) {
    std::vector<uint16_t> u16;
    for (const unsigned char* c = reinterpret_cast<const unsigned char*>(v); *c && u16.size() < 96;) {
      uint32_t cp;
      if (*c < 0x80) { cp = *c++; }
      else if ((*c & 0xE0) == 0xC0 && c[1]) { cp = ((c[0] & 0x1F) << 6) | (c[1] & 0x3F); c += 2; }
      else if ((*c & 0xF0) == 0xE0 && c[1] && c[2]) {
        cp = ((c[0] & 0x0F) << 12) | ((c[1] & 0x3F) << 6) | (c[2] & 0x3F); c += 3;
      } else { ++c; continue; }
      u16.push_back(uint16_t(cp));
    }
    u16.push_back(0);
    if (auto* ks = rex::system::kernel_state()) {
      g = ks->memory()->SystemHeapAlloc(uint32_t(u16.size() * 2));
      if (g) {
        for (size_t i = 0; i < u16.size(); ++i) {
          base[g + 2 * i] = uint8_t(u16[i] >> 8);
          base[g + 2 * i + 1] = uint8_t(u16[i] & 0xFF);
        }
      }
    }
  }
  cache[variable] = g;
  return g;
}
// ===== fin BBT =====

// ===== BBT: logros del modo en línea =====
// Sin modo en línea, estos logros son imposibles: se desbloquean en silencio al superar el título.
//   21 Global Trader, 24 Chicken Toucher, 29 Theater Critic, 30 Theater Manager.
#if defined(__ANDROID__)
void BbtDesbloquearLogrosOnline() {
  static bool hecho = false;
  if (hecho) return;
  hecho = true;
  auto* ks = rex::system::kernel_state();
  if (!ks) return;
  auto& gestor = ks->achievements();
  for (uint32_t id : {21u, 24u, 29u, 30u}) {
    if (gestor.UnlockAchievement(id, rex::system::AchievementNotification::kSuppress) ==
        rex::system::AchievementUnlockResult::kUnlocked)
      REXLOG_INFO("BBT: logro del modo en línea {} desbloqueado", id);
  }
}
#endif
// ===== fin BBT =====

// ===== BBT: botones que consulta el juego =====
// sub_821ACE38 y sub_821ACEA8 responden "¿está pulsado el botón N?" (N en r4; se considera pulsado si
// devuelven r3 = 0 y el byte apuntado por r6 no es 0). Cada pantalla pregunta solo por los botones que
// usa. Con --bbt_ui_diag=true se anota la última consulta de cada N y, cuando el juego lo ve pulsado,
// qué botones del mando virtual estaban pulsados (así se aprende a qué botón corresponde cada N).
namespace bbt_botones {
std::atomic<int64_t> g_consulta[128];
std::atomic<uint32_t> g_mapa[128];
void Nota(uint32_t id, bool pulsado) {
  if (id >= 128) return;
  g_consulta[id].store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  if (pulsado) {
    const uint32_t b = bbt_input::bbt_live::g_ultimos_botones.load(std::memory_order_relaxed);
    if (b) g_mapa[id].fetch_or(b, std::memory_order_relaxed);
  }
}
}  // namespace bbt_botones
std::string BbtBotonesResumen(int64_t desde) {
  std::string r;
  for (uint32_t id = 0; id < 128; ++id)
    if (bbt_botones::g_consulta[id].load(std::memory_order_relaxed) >= desde)
      r += fmt::format(" {}({:04X})", id, bbt_botones::g_mapa[id].load(std::memory_order_relaxed));
  return r.empty() ? " (ninguno)" : r;
}
REX_HOOK_RAW(sub_821ACE38) {
  const uint32_t id = ctx.r4.u32, salida = ctx.r6.u32;
  __imp__sub_821ACE38(ctx, base);
  bbt_botones::Nota(id, REXCVAR_GET(bbt_ui_diag) && ctx.r3.u32 == 0 && salida &&
                             REX_LOAD_U8(salida) != 0);
}
REX_HOOK_RAW(sub_821ACEA8) {
  const uint32_t id = ctx.r4.u32, salida = ctx.r6.u32;
  __imp__sub_821ACEA8(ctx, base);
  bbt_botones::Nota(id, REXCVAR_GET(bbt_ui_diag) && ctx.r3.u32 == 0 && salida &&
                             REX_LOAD_U8(salida) != 0);
}
// ===== fin BBT =====

// ===== BBT: botones que consulta la pantalla actual, para la capa táctil =====
// Números de botón del juego (medidos con --bbt_ui_diag): 1 A, 2 B, 3 abajo, 4 arriba, 5 derecha,
// 6 izquierda, 7 LB, 71 X, 73 Y. Devuelve, en formato XInput, los consultados en los últimos 250 ms.
#if defined(__ANDROID__)
uint64_t BbtFirmaPantalla(int64_t desde);   // definida más abajo
extern "C" JNIEXPORT jint JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeGetMenuButtons(JNIEnv*, jclass) {
  // Botones consultados desde que se entró en la pantalla actual (identificada por la firma de sus
  // paneles), y como mínimo en los últimos 450 ms. Así se mantienen los que una pantalla consulta solo
  // al entrar o de vez en cuando (LB en "cargar nivel"), y se olvidan al cambiar de pantalla.
  const int64_t ahora = bbt_ctx::AhoraMs();
  // Solo cuentan los cambios de firma estables (>= 250 ms): un panel que parpadea no es otra
  // pantalla. El momento del cambio es cuando empezó la firma nueva.
  static uint64_t firma_aceptada = ~uint64_t(0), firma_candidata = ~uint64_t(0);
  static int64_t candidata_desde = 0, firma_desde = 0;
  const uint64_t firma = BbtFirmaPantalla(ahora - 300);
  if (firma != firma_candidata) {
    firma_candidata = firma;
    candidata_desde = ahora;
  }
  if (firma_candidata != firma_aceptada && ahora - candidata_desde >= 250) {
    firma_aceptada = firma_candidata;
    firma_desde = candidata_desde;
  }
  int64_t cambio = 0;
  { extern int64_t BbtCambioPantalla(); cambio = BbtCambioPantalla(); }
  // Cambio de pantalla: el más reciente entre "apareció un panel" (lo detecta el runtime) y "cambió
  // la firma" (detecta también los paneles que desaparecen, al salir de un submenú).
  const int64_t desde = std::min(ahora - 450, std::max(cambio, firma_desde) - 200);
  static const struct { uint32_t id, bits; } tabla[] = {
      {1, 0x1000}, {2, 0x2000}, {7, 0x0100}, {71, 0x4000}, {73, 0x8000}};
  jint r = 0;
  for (const auto& t : tabla)
    if (bbt_botones::g_consulta[t.id].load(std::memory_order_relaxed) >= desde) r |= jint(t.bits);
  return r;
}
#endif
// ===== fin BBT =====

// ===== BBT: señal de partida por los botones de acción =====
// La partida (y el hub) consultan botones propios que ningún menú usa: 13, 14, 17-19, 21-29 y 31
// (saltar, atacar, lanzar...). Medido con --bbt_ui_diag y files/ui_now.
bool BbtConsultasDePartida(int64_t desde) {
  for (uint32_t id = 13; id <= 31; ++id)
    if (bbt_botones::g_consulta[id].load(std::memory_order_relaxed) >= desde) return true;
  return false;
}
// ===== fin BBT =====

// ===== BBT: firma de la pantalla actual (paneles que se están dibujando) =====
namespace bbt_firma {
struct Entrada {
  std::atomic<uint32_t> lr{0};
  std::atomic<int64_t> t{0};
};
Entrada g_paneles[32];
std::atomic<int64_t> g_cambio_pantalla{0};
}  // namespace bbt_firma
void BbtNotaPanel(uint32_t lr) {
  const int64_t ahora = bbt_ctx::AhoraMs();
  bbt_firma::Entrada* antigua = &bbt_firma::g_paneles[0];
  for (auto& e : bbt_firma::g_paneles) {
    if (e.lr.load(std::memory_order_relaxed) == lr) {
      if (ahora - e.t.load(std::memory_order_relaxed) > 1500)   // reaparece tras 1,5 s: otra pantalla
        bbt_firma::g_cambio_pantalla.store(ahora, std::memory_order_relaxed);
      e.t.store(ahora, std::memory_order_relaxed);
      return;
    }
    if (e.t.load(std::memory_order_relaxed) < antigua->t.load(std::memory_order_relaxed)) antigua = &e;
  }
  bbt_firma::g_cambio_pantalla.store(ahora, std::memory_order_relaxed);   // panel nuevo: otra pantalla
  antigua->lr.store(lr, std::memory_order_relaxed);
  antigua->t.store(ahora, std::memory_order_relaxed);
}
uint64_t BbtFirmaPantalla(int64_t desde) {
  uint64_t firma = 0;
  for (auto& e : bbt_firma::g_paneles)
    if (e.t.load(std::memory_order_relaxed) >= desde)
      firma += uint64_t(e.lr.load(std::memory_order_relaxed)) * 2654435761ull;
  return firma;
}
// ===== fin BBT =====

// Momento del último cambio de pantalla detectado por los paneles (para los botones automáticos).
int64_t BbtCambioPantalla() { return bbt_firma::g_cambio_pantalla.load(std::memory_order_relaxed); }

// Acciones sostenidas: el juego consulta botones de acción de forma continuada desde hace al menos
// `ms` milisegundos (en el editor, consultas sueltas durante una transición no son partida).
bool BbtAccionesSostenidas(int64_t ahora, int64_t ms) {
  static int64_t inicio = 0;
  if (!BbtConsultasDePartida(ahora - 150)) {
    inicio = 0;
    return false;
  }
  if (inicio == 0) inicio = ahora;
  return ahora - inicio >= ms;
}

// ===== BBT: vibración =====
// El juego pide vibración con XamInputSetState (r3 = jugador, r5 = X_INPUT_VIBRATION: dos uint16
// big-endian, motor izquierdo y derecho). Con mando conectado, vibra el mando; si no, el teléfono.
// BBT_VIBRATION (0 = desactivada) y BBT_VIBRATION_LEVEL (0-100) vienen de los ajustes de la app.
#if defined(__ANDROID__)
namespace bbt_vibracion {
void Aplicar(uint16_t izq, uint16_t der) {
  static const bool activada = [] {
    const char* v = std::getenv("BBT_VIBRATION");
    return !v || std::string(v) != "0";
  }();
  static const int nivel = [] {
    const char* v = std::getenv("BBT_VIBRATION_LEVEL");
    return std::clamp(v ? std::atoi(v) : 100, 0, 100);
  }();
  if (!activada) return;
  const uint32_t l = uint32_t(izq) * nivel / 100, r = uint32_t(der) * nivel / 100;

  // Con mando conectado: su vibración, cada motor por separado.
  int n = 0;
  SDL_JoystickID* ids = SDL_GetGamepads(&n);
  if (ids && n > 0) {
    SDL_Gamepad* gp = SDL_GetGamepadFromID(ids[0]);
    if (!gp) gp = SDL_OpenGamepad(ids[0]);
    SDL_free(ids);
    if (gp) SDL_RumbleGamepad(gp, Uint16(l), Uint16(r), (l || r) ? 1000 : 0);
    return;
  }
  if (ids) SDL_free(ids);

  // Sin mando: el motor del teléfono (amplitud 0-255), solo al cambiar de nivel o cada 800 ms.
  const int amplitud = int(std::max(l, r) >> 8);
  const int nivel_amp = amplitud == 0 ? 0 : std::max(1, (amplitud / 32) * 32);
  static int ultimo = -1;
  static int64_t enviado = 0;
  const int64_t ahora = bbt_ctx::AhoraMs();
  if (nivel_amp == ultimo && (nivel_amp == 0 || ahora - enviado < 800)) return;
  ultimo = nivel_amp;
  enviado = ahora;
  JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  jobject actividad = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !actividad) return;
  jclass clase = env->GetObjectClass(actividad);
  jmethodID metodo = env->GetMethodID(clase, "vibrar", "(I)V");
  if (metodo) env->CallVoidMethod(actividad, metodo, jint(nivel_amp));
  if (env->ExceptionCheck()) env->ExceptionClear();
  env->DeleteLocalRef(clase);
  env->DeleteLocalRef(actividad);
}
}  // namespace bbt_vibracion

// XamInputSetState(user_index = r3, unk = r4, X_INPUT_VIBRATION* = r5)
extern "C" void __imp__XamInputSetState(PPCContext& ctx, uint8_t* base) {
  const uint32_t usuario = ctx.r3.u32 & 0xFF;
  const uint32_t ptr = ctx.r5.u32;
  if (!ptr) {
    ctx.r3.u64 = 0xA0;   // X_ERROR_BAD_ARGUMENTS
    return;
  }
  if (usuario != 0 && usuario != 0xFF) {
    ctx.r3.u64 = 1167;   // X_ERROR_DEVICE_NOT_CONNECTED (solo hay un jugador)
    return;
  }
  const uint16_t izq = uint16_t((base[ptr] << 8) | base[ptr + 1]);
  const uint16_t der = uint16_t((base[ptr + 2] << 8) | base[ptr + 3]);
  {   // diagnóstico: la primera llamada y cada cambio de intensidad
    static uint32_t anterior = 0xFFFFFFFFu;
    const uint32_t actual = (uint32_t(izq) << 16) | der;
    if (actual != anterior) {
      anterior = actual;
      REXLOG_INFO("BBT vibración: jugador {} izquierdo {} derecho {}", usuario, izq, der);
    }
  }
  bbt_vibracion::Aplicar(izq, der);
  ctx.r3.u64 = 0;   // X_ERROR_SUCCESS
}
#endif
// ===== fin BBT =====

// ===== BBT: ¿estamos en la zona del editor de niveles? (para la vibración al tocar) =====
#if defined(__ANDROID__)
extern "C" JNIEXPORT jboolean JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeEnEditor(JNIEnv*, jclass) {
  // Editando un nivel: zona del editor y sin acciones de juego. Al probar el nivel, el juego consulta
  // las mismas acciones que en una partida (13, 14, 17-19, 21-29, 31); al editar, las de construcción
  // (15, 16, 35-51). Medido con --bbt_ui_diag.
  if (bbt_ctx::g_editor.load(std::memory_order_relaxed) == 0) return JNI_FALSE;
  const int64_t desde = bbt_ctx::AhoraMs() - 400;
  static const uint32_t acciones[] = {13, 14, 17, 18, 19, 21, 22, 23, 24, 25, 26, 27, 28, 29, 31};
  for (uint32_t id : acciones)
    if (bbt_botones::g_consulta[id].load(std::memory_order_relaxed) >= desde) return JNI_FALSE;
  return JNI_TRUE;
}
#endif
// ===== fin BBT =====

// ===== BBT: fps para la capa táctil =====
#if defined(__ANDROID__)
extern "C" JNIEXPORT jint JNICALL Java_com_bbt_recomp_TouchControlsView_nativeGetFps(JNIEnv*, jclass) {
  return g_bbt_fps_x10.load(std::memory_order_relaxed);
}
#endif
// ===== fin BBT =====

// ===== BBT: sonidos del juego (para vibraciones por evento) =====
// Tabla de nombres: 824F88B0 (308 punteros a "Sounds\\..."). Tabla de descriptores: 824F8D80, entradas de
// 16 bytes {número, ?, variable del sonido cargado, puntero a su entrada en la tabla de nombres}.
// sub_82206620(f1 = volumen, r3 = sistema de sonido, r4 = número) reproduce un sonido; 822062F8 y 82206A70
// usan la misma tabla. Con --bbt_ui_diag se registra cada sonido con su nombre.
std::string BbtNombreSonido(uint32_t id, uint8_t* base) {
  if (id >= 400) return "";
  const uint32_t desc = 0x824F8D80u + id * 16;
  const uint32_t entrada = REX_LOAD_U32(desc + 12);
  if (entrada < 0x824F88B0u || entrada > 0x824F8D7Cu) return "";
  const uint32_t texto = REX_LOAD_U32(entrada);
  if (texto < 0x82000000u || texto > 0x82600000u) return "";
  std::string nombre;
  for (uint32_t i = 0; i < 64; ++i) {
    const char c = char(base[texto + i]);
    if (!c) break;
    nombre += c;
  }
  if (nombre.rfind("Sounds\\", 0) == 0) nombre = nombre.substr(7);
  return nombre;
}
void BbtNotaSonido(uint32_t funcion, uint32_t lr, uint32_t r4, uint32_t r5, uint8_t* base) {
  if (!REXCVAR_GET(bbt_ui_diag)) return;
  std::string nombre = BbtNombreSonido(r4, base);
  if (nombre.empty()) nombre = "(r5) " + BbtNombreSonido(r5, base);
  REXLOG_INFO("BBT sonido: {} [sub_{:08X} r4={} r5={} desde {:08X}]", nombre, funcion, r4, r5, lr);
}
REX_HOOK_RAW(sub_822062F8) {
  BbtNotaSonido(0x822062F8u, uint32_t(ctx.lr), ctx.r4.u32, ctx.r5.u32, base);
  __imp__sub_822062F8(ctx, base);
}
// Vibración por evento: según el sonido que reproduce el juego. Tipos: 1 morir, 2 golpe recibido,
// 3 explosión, 4 aterrizar, 5 recoger, 6 explotar con Y, 7 terminar el nivel, 8 barras, 9 impulso, 10 aleteo,
// 11 punto de control, 12 roca, 13 teletransporte, 14 redoble de la explosión, 15 salto. La intensidad sigue al volumen del sonido
// (lo lejano vibra menos). La vibración la hace GameActivity.vibrarEvento(tipo, intensidad).
#if defined(__ANDROID__)
// Vibración de un evento en un mando: {motor grave, motor agudo (0-65535), duración en ms}.
void BbtRumbleEvento(SDL_Gamepad* gp, uint8_t tipo, float fuerza) {
  struct Efecto { float grave, agudo; uint32_t ms; };
  static const Efecto efectos[14] = {
      {0, 0, 0},                // 0 (sin uso)
      {0.80f, 0.55f, 130},      // 1 morir
      {0.55f, 0.30f, 70},       // 2 golpe recibido
      {0.75f, 0.20f, 220},      // 3 explosión
      {0.12f, 0.06f, 30},       // 4 aterrizar
      {0.00f, 0.40f, 60},       // 5 recoger
      {0.95f, 0.65f, 190},      // 6 explotar con Y
      {0.55f, 0.65f, 420},      // 7 terminar el nivel
      {0.08f, 0.15f, 30},       // 8 barras
      {0.60f, 0.35f, 180},      // 9 impulso
      {0.00f, 0.18f, 25},       // 10 aleteo
      {0.20f, 0.45f, 120},      // 11 punto de control
      {0.85f, 0.10f, 110},      // 12 roca
      {0.35f, 0.35f, 160},      // 13 teletransporte
  };
  if (tipo >= 14 || !gp) return;
  const Efecto& e = efectos[tipo];
  const auto motor = [&](float v) { return Uint16(std::clamp(v * fuerza, 0.0f, 1.0f) * 65535.0f); };
  SDL_RumbleGamepad(gp, motor(e.grave), motor(e.agudo), e.ms);
}
#endif
void BbtVibrarSonido(uint32_t id, double volumen, uint8_t* base) {
#if defined(__ANDROID__)
  static uint8_t tipos[400];
  static bool tipos_listos[400];
  if (id >= 400) return;
  if (!tipos_listos[id]) {
    const std::string n = BbtNombreSonido(id, base);
    auto empieza = [&](const char* prefijo) { return n.rfind(prefijo, 0) == 0; };
    uint8_t t = 0;
    if (empieza("player_fall_over_death") || empieza("player_zap_death") || empieza("DeathDrown") ||
        empieza("block_player_drown") || empieza("block_sawblade_kill") || empieza("sfx_player_stabbed_spikes"))
      t = 1;
    else if (empieza("PlayerSmacked") || empieza("player_clunk_hit") || empieza("PlayerStunned") ||
             empieza("wep_bubblegun_hitplayer") || empieza("wep_fireball_playerhit"))
      t = 2;
    else if (empieza("sfx_suicidepop"))
      t = 6;
    else if (empieza("sfx_suicide_drums"))
      t = 14;   // redoble: empieza la explosión con Y (no suena al entrar en una puerta)
    else if (empieza("sfx_player_jump"))
      t = 15;   // salto real
    else if (empieza("wep_grenade_explode") || empieza("BulletExplode") || empieza("wep_frog_explode") ||
             empieza("wep_forceball_explode") || empieza("wep_paperplane_explode") || empieza("sfx_frisbee_explode") ||
             empieza("npc_duck_explode") || empieza("block_horse_explosion") || empieza("sfx_block_regular_explode") ||
             empieza("block_zap_blast"))
      t = 3;
    else if (empieza("PlayerLand"))
      t = 4;
    else if (empieza("block_exit") || empieza("menu_scene_clear") || empieza("sceneclear_audience"))
      t = 7;   // terminar el nivel
    else if (empieza("sfx_monkeybars_squeaky"))
      t = 8;   // agarrarse y moverse por una barra
    else if (empieza("pickup_jetpack_launch") || empieza("sfx_lavablock_launchesplayer") ||
             empieza("wep_fan_launch") || empieza("block_catapult_activate"))
      t = 9;    // impulso
    else if (empieza("sfx_player_wingflap") || empieza("pickup_whirlybird_trigger"))
      t = 10;   // aleteo
    else if (empieza("sfx_checkpoint_flag"))
      t = 11;   // punto de control
    else if (empieza("sfx_player_boulder_drop"))
      t = 12;   // roca
    else if (empieza("sfx_teleporter_enter") || empieza("sfx_teleporter_exit"))
      t = 13;   // teletransporte
    else if (empieza("sfx_gem_green_collected") || empieza("sfx_gem_yellow_collected") || empieza("sfx_getcoin") ||
             empieza("pickup_yarnball") || empieza("pickup_gem_last"))
      t = 5;
    tipos[id] = t;
    tipos_listos[id] = true;
  }
  const uint8_t tipo = tipos[id];
  if (!tipo) return;
  // El mismo evento puede sonar varias veces seguidas: como mucho una vibración de cada tipo cada 80 ms.
  static int64_t ultimo[16];
  const int64_t ahora = bbt_input::bbt_live::AhoraMs();
  if (ahora - ultimo[tipo] < (tipo == 7 ? 2000 : tipo == 14 ? 500 : (tipo == 8 || tipo == 10) ? 120 : 80)) return;
  ultimo[tipo] = ahora;
  const float intensidad = (volumen > 0.0 && volumen <= 1.5) ? float(std::min(volumen, 1.0)) : 1.0f;
  static const bool activada = [] { const char* v = std::getenv("BBT_VIB_TOQUE"); return !v || *v != '0'; }();
  static const float nivel = [] {
    const char* v = std::getenv("BBT_VIB_NIVEL");
    return std::clamp(v ? std::atoi(v) : 100, 0, 100) / 100.0f;
  }();
  static const bool tactil_mando = [] { const char* v = std::getenv("BBT_MP_TACTIL_MANDO"); return v && *v == '1'; }();
  if (!activada) return;
  bool hay_mando = false;
  for (SDL_Gamepad* gp : bbt_input::g_gamepads)
    if (gp) hay_mando = true;
  // Destino: 1 teléfono, 2 mandos, 3 los dos (modo táctil + mandos).
  const int destino = hay_mando ? (tactil_mando ? 3 : 2) : 1;
  // Mandos: también por SDL, que con algunos mandos por cable (p. ej. Stadia por USB) llega a su motor
  // aunque Android no exponga su vibrador.
  if (destino & 2)
    for (SDL_Gamepad* gp : bbt_input::g_gamepads)
      if (gp) BbtRumbleEvento(gp, tipo, intensidad * nivel);
  JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  jobject actividad = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !actividad) return;
  jclass clase = env->GetObjectClass(actividad);
  jmethodID metodo = env->GetMethodID(clase, "vibrarEvento", "(IFI)V");
  if (metodo) env->CallVoidMethod(actividad, metodo, jint(tipo), jfloat(intensidad), jint(destino));
  if (env->ExceptionCheck()) env->ExceptionClear();
  env->DeleteLocalRef(clase);
  env->DeleteLocalRef(actividad);
#else
  (void)id; (void)volumen; (void)base;
#endif
}
REX_HOOK_RAW(sub_82206620) {
  BbtNotaSonido(0x82206620u, uint32_t(ctx.lr), ctx.r4.u32, ctx.r5.u32, base);
  BbtVibrarSonido(ctx.r4.u32, ctx.f1.f64, base);
  if (bbt_lua::HayEvento("sonido")) bbt_lua::Sonido(ctx.r4.u32, BbtNombreSonido(ctx.r4.u32, base), ctx.f1.f64);   // BBT_LUA
  __imp__sub_82206620(ctx, base);
}
REX_HOOK_RAW(sub_82206A70) {
  BbtNotaSonido(0x82206A70u, uint32_t(ctx.lr), ctx.r4.u32, ctx.r5.u32, base);
  __imp__sub_82206A70(ctx, base);
}
// ===== fin BBT =====

// Salir al lanzador: el juego pide volver al panel de la Xbox (botón Salir del menú principal). El SDK llama a esta
// función (débil) antes de cerrar el título; aquí se le pide a GameActivity que vuelva al lanzador.
extern "C" void rex_on_exit_to_dashboard() {
  REXLOG_INFO("BBT: el juego pide salir; se vuelve al lanzador");
  JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  jobject actividad = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !actividad) return;
  jclass clase = env->GetObjectClass(actividad);
  jmethodID metodo = env->GetMethodID(clase, "volverAlLanzador", "()V");
  if (metodo) env->CallVoidMethod(actividad, metodo);
  else REXLOG_ERROR("BBT: no encontré GameActivity.volverAlLanzador");
  if (env->ExceptionCheck()) env->ExceptionClear();
}


// ---- Red local: tipo de NAT (sub_823095A8; 1 abierta, 2 moderada, 3 estricta). En la red local siempre abierta. ----
#include <cstdlib>
REX_HOOK_RAW(sub_823095A8) {
  static const bool lan = [] { const char* s = std::getenv("BBT_RED_PRUEBA"); return s && s[0] == '1'; }();
  __imp__sub_823095A8(ctx, base);
  if (lan) ctx.r3.u64 = 1;
}

// ---- Diagnóstico (BBT_JUEGO_DICE=1 en env.txt): mensajes de depuración del propio juego (sub_8225C830) ----
#include <cstdlib>
#include <mutex>
#include <string>
REX_HOOK_RAW(sub_8225C830) {
  static const bool activo = [] { const char* v = std::getenv("BBT_JUEGO_DICE"); return v && v[0] == '1'; }();
  if (activo) {
    const uint32_t a = ctx.r3.u32;
    if (a >= 0x82000000u && a < 0x82700000u) {   // solo textos fijos del ejecutable
      std::string t;
      bool legible = true;
      for (uint32_t i = 0; i < 200; ++i) {
        const unsigned char c = REX_LOAD_U8(a + i);
        if (!c) break;
        if (c == '\n' || c == '\r' || c == '\t') { t += ' '; continue; }
        if (c < 0x20 || c > 0x7E) { legible = false; break; }
        t += static_cast<char>(c);
      }
      if (legible && t.size() > 2) {
        static std::mutex m;
        static std::string ultimo;
        static int64_t cuando = 0;
        const int64_t ahora = bbt_ctx::AhoraMs();
        std::lock_guard<std::mutex> g(m);
        if (t != ultimo || ahora - cuando > 2000) {
          ultimo = t;
          cuando = ahora;
          REXLOG_INFO("BBT juego dice: {} [{:08X} {:08X} {:08X} {:08X}] desde {:08X}", t, ctx.r4.u32, ctx.r5.u32,
                      ctx.r6.u32, ctx.r7.u32, static_cast<uint32_t>(ctx.lr));
        }
      }
    }
  }
  __imp__sub_8225C830(ctx, base);
}

// ---- Sen (servicios en línea de The Behemoth, ya sin servidores) ----
// sub_821C8ED8 pide el tamaño de la configuración dinámica (SenDynamicConfigGetSize, sub_82447618) y deja su objeto
// en el estado 23 hasta que responda sub_821C8990. El hilo que atiende Sen (sub_82446648) está apagado, así que la
// respuesta solo llegaba al agotarse el tiempo (0x80580008), ~13 s de pantalla de carga al arrancar con la sesión de
// Xbox Live simulada y al entrar a las arenas. Se deja lo que dejaría esa respuesta con "sin conexión": resultado
// 0x80580003, estado de salida 9 y objeto terminado (22).
REX_HOOK_RAW(sub_821C8ED8) {
  const uint32_t obj = ctx.r3.u32;
  __imp__sub_821C8ED8(ctx, base);
  if (obj && REX_LOAD_U32(obj + 16) == 23u) {
    REX_STORE_U32(obj + 20, 0x80580003u);
    REX_STORE_U32(obj + 24, 9u);
    REX_STORE_U32(obj + 16, 22u);
    static int avisos = 0;
    if (avisos < 3) {
      ++avisos;
      REXLOG_INFO("BBT Sen: configuración dinámica sin servidor -> terminada al momento");
    }
  }
}

// ---- Sen en el Teatro de la comunidad: autómata sub_821C8FA8 (paso en +0, peticiones pendientes en +4,
// resultado en +8, desenlace en +12). Espera mientras +4 no sea 0, y Sen solo respondía al agotarse el tiempo
// (~13 s por petición: SenUserIsInRole al entrar, SenUGCGetFeed al buscar). Las pendientes se dan por terminadas
// con "sin conexión" (0x80580003): el autómata sigue al momento por su camino de error. Si Sen respondiera tarde,
// el contador quedaría distinto de 0 y se cierra de nuevo aquí.
REX_HOOK_RAW(sub_821C8FA8) {
  const uint32_t obj = ctx.r3.u32;
  if (obj && REX_LOAD_U32(obj + 4) != 0) {
    REX_STORE_U32(obj + 8, 0x80580003u);
    REX_STORE_U32(obj + 4, 0u);
    static int avisos = 0;
    if (avisos < 5) {
      ++avisos;
      REXLOG_INFO("BBT Sen: Teatro de la comunidad, paso {} sin servidor -> terminado al momento",
                  static_cast<uint32_t>(REX_LOAD_U32(obj + 0)));
    }
  }
  __imp__sub_821C8FA8(ctx, base);
}

// ---- Red local: plazas privadas. sub_821BC318(sesión, invitados que entran) devuelve las plazas libres para quien
// se une, descontando las privadas aún reservadas para invitaciones de Xbox Live (+172 totales, +176 usadas). En la
// red local no hay invitaciones: con una playlist sin subir (partida solo privada) el anfitrión rechazaba al que
// llegaba desde la lista. Se cuenta como si todos trajeran invitación: no se reserva nada; el máximo por equipo y
// los jugadores dentro se siguen respetando.
#include <cstdlib>
REX_HOOK_RAW(sub_821BC318) {
  static const bool lan = [] { const char* v = std::getenv("BBT_RED_PRUEBA"); return v && v[0] == '1'; }();
  if (lan) ctx.r4.u64 = 0xFFFFu;
  __imp__sub_821BC318(ctx, base);
}

// ---- Red local: plazas privadas del lado del invitado. sub_821C0858 (entrada de un jugador) calcula
// equipos x jugadores por equipo - jugadores dentro y, si quien entra no trae invitación, descuenta las privadas
// sin usar (+172 totales, +176 usadas): con una partida solo privada daba 0 ("no more available slots", motivo 25).
// Durante la llamada la sesión se ve sin plazas privadas y después se deja como estaba.
REX_HOOK_RAW(sub_821C0858) {
  static const bool lan = [] { const char* v = std::getenv("BBT_RED_PRUEBA"); return v && v[0] == '1'; }();
  const uint32_t ses = ctx.r3.u32;
  uint32_t privadas = 0;
  if (lan && ses) {
    privadas = REX_LOAD_U32(ses + 172);
    REX_STORE_U32(ses + 172, 0u);
  }
  __imp__sub_821C0858(ctx, base);
  if (lan && ses && privadas) REX_STORE_U32(ses + 172, privadas);
}


// ===== BBT: crédito del port en los créditos del menú =====
// Help & Options > Credits: el juego pinta (sub_821AE0C8, frase en r10) desde 0x821D80C0 una tabla de frases
// del ejecutable. La tercera es una línea vacía (0x820CBCC4) que separa el copyright: ahí va el crédito.
// Solo si de verdad está vacía (si el juego fuera otro, no se toca nada).

// ===== BBT: parches de datos desde parches.json de cada mod activo (BBT_PARCHES_V2) =====
// Lee $HOME/mods_activos.txt (de menos a más prioridad) y escribe en la memoria del juego los valores
// declarados en parches.json de cada mod activo. SOLO DATOS (textos, constantes, tablas): el código del
// juego está recompilado a C++, así que cambiar instrucciones PowerPC en memoria no tiene efecto, y las
// direcciones de código se rechazan con un aviso en el log.
// Se aplica una vez, la primera vez que el juego dibuja un texto (antes del menú principal).
// Formato (una entrada por objeto; "valor" en decimal o 0x...):
//   { "dir": "0x82014580", "tipo": "f32",   "valor": 1.5 }
//   { "dir": "0x824F0000", "tipo": "u32",   "valor": "0x00000010" }
//   { "dir": "0x820CBCC4", "tipo": "bytes", "valor": "486F6C6100" }
// Tipos: u8, u16, u32, f32, bytes (hexadecimal, número par de cifras).
namespace bbt_parches {

// Imagen del ejecutable: datos de solo lectura, código y datos.
constexpr uint32_t kImagenIni = 0x82000000u;
constexpr uint32_t kCodigoIni = 0x82170000u;
constexpr uint32_t kCodigoFin = 0x824D0000u;
constexpr uint32_t kImagenFin = 0x825B0000u;

inline std::string Trim(std::string v) {
  while (!v.empty() && (v.back() == ' ' || v.back() == '\t' || v.back() == '\r' || v.back() == '\n' || v.back() == ',')) v.pop_back();
  size_t i = 0;
  while (i < v.size() && (v[i] == ' ' || v[i] == '\t' || v[i] == '\r' || v[i] == '\n')) ++i;
  return v.substr(i);
}

inline std::string ExtraerCampo(const std::string& obj, const std::string& clave) {
  const std::string patron = "\"" + clave + "\"";
  size_t pos = obj.find(patron);
  if (pos == std::string::npos) return "";
  pos = obj.find(':', pos + patron.size());
  if (pos == std::string::npos) return "";
  ++pos;
  while (pos < obj.size() && (obj[pos] == ' ' || obj[pos] == '\t')) ++pos;
  if (pos >= obj.size()) return "";
  if (obj[pos] == '"') {
    size_t fin = obj.find('"', pos + 1);
    return fin != std::string::npos ? obj.substr(pos + 1, fin - pos - 1) : "";
  }
  size_t fin = obj.find_first_of(",}\r\n", pos);
  return Trim(obj.substr(pos, fin == std::string::npos ? std::string::npos : fin - pos));
}

// Número entero completo (sin basura al final) y que quepa en "max".
inline bool LeerEntero(const std::string& s, uint32_t max, uint32_t& out) {
  try {
    size_t usados = 0;
    const unsigned long long v = std::stoull(s, &usados, 0);
    if (usados != s.size() || v > max) return false;
    out = uint32_t(v);
    return true;
  } catch (...) {
    return false;
  }
}

inline int Hex(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

void AplicarArchivo(uint8_t* base, const std::filesystem::path& ruta, const std::string& nombre_mod) {
  std::ifstream f(ruta, std::ios::binary);
  if (!f) return;
  std::string json((std::istreambuf_iterator<char>(f)), std::istreambuf_iterator<char>());
  if (json.empty() || json.size() > 1024 * 1024) return;

  int aplicados = 0, rechazados = 0;
  auto rechazar = [&](const std::string& dir, const char* motivo) {
    ++rechazados;
    REXLOG_INFO("BBT mods: '{}' parches.json: entrada {} ignorada ({})", nombre_mod, dir, motivo);
  };

  size_t cursor = 0;
  while ((cursor = json.find('{', cursor)) != std::string::npos) {
    size_t fin = json.find('}', cursor);
    if (fin == std::string::npos) break;
    const std::string bloque = json.substr(cursor + 1, fin - cursor - 1);
    cursor = fin + 1;

    const std::string s_dir = ExtraerCampo(bloque, "dir");
    const std::string s_tipo = ExtraerCampo(bloque, "tipo");
    const std::string s_val = ExtraerCampo(bloque, "valor");
    if (s_dir.empty() && s_tipo.empty() && s_val.empty()) continue;   // objeto envolvente u otro
    if (s_dir.empty() || s_tipo.empty() || s_val.empty()) { rechazar(s_dir, "faltan dir, tipo o valor"); continue; }

    uint32_t dir = 0;
    if (!LeerEntero(s_dir, 0xFFFFFFFFu, dir)) { rechazar(s_dir, "dirección no válida"); continue; }

    // Bytes a escribir y su contenido (en big-endian, como la memoria de la 360).
    std::vector<uint8_t> datos;
    uint32_t v = 0;
    if (s_tipo == "u8" || s_tipo == "u16" || s_tipo == "u32") {
      const uint32_t n = s_tipo == "u8" ? 1 : s_tipo == "u16" ? 2 : 4;
      const uint32_t max = n == 4 ? 0xFFFFFFFFu : (1u << (8 * n)) - 1u;
      if (!LeerEntero(s_val, max, v)) { rechazar(s_dir, "valor no válido para el tipo"); continue; }
      for (uint32_t i = 0; i < n; ++i) datos.push_back(uint8_t(v >> (8 * (n - 1 - i))));
    } else if (s_tipo == "f32") {
      float fv = 0;
      try {
        size_t usados = 0;
        fv = std::stof(s_val, &usados);
        if (usados != s_val.size()) throw 0;
      } catch (...) { rechazar(s_dir, "valor f32 no válido"); continue; }
      v = __builtin_bit_cast(uint32_t, fv);
      for (int i = 3; i >= 0; --i) datos.push_back(uint8_t(v >> (8 * i)));
    } else if (s_tipo == "bytes") {
      bool ok = s_val.size() % 2 == 0;
      for (size_t i = 0; ok && i < s_val.size(); i += 2) {
        const int a = Hex(s_val[i]), b = Hex(s_val[i + 1]);
        if (a < 0 || b < 0) ok = false; else datos.push_back(uint8_t(a * 16 + b));
      }
      if (!ok || datos.empty()) { rechazar(s_dir, "bytes: hexadecimal con número par de cifras"); continue; }
    } else {
      rechazar(s_dir, "tipo desconocido (u8, u16, u32, f32, bytes)");
      continue;
    }

    const uint64_t ini = dir, fin_dir = uint64_t(dir) + datos.size();
    if (ini < kImagenIni || fin_dir > kImagenFin) { rechazar(s_dir, "fuera de la imagen del juego"); continue; }
    if (ini < kCodigoFin && fin_dir > kCodigoIni) {
      rechazar(s_dir, "zona de código: está recompilado, cambiarlo no tiene efecto");
      continue;
    }
    std::memcpy(base + dir, datos.data(), datos.size());
    ++aplicados;
  }
  if (aplicados > 0 || rechazados > 0) {
    REXLOG_INFO("BBT mods: '{}' parches.json: {} aplicado(s), {} ignorado(s)", nombre_mod, aplicados, rechazados);
  }
}

void AplicarTodos(uint8_t* base) {
  static std::once_flag once;
  std::call_once(once, [base]() {
    const char* home = std::getenv("HOME");
    if (!home) return;
    std::vector<std::filesystem::path> mods;
    if (std::ifstream f(std::string(home) + "/mods_activos.txt"); f) {
      std::string linea;
      while (std::getline(f, linea)) {
        std::string l = Trim(linea);
        if (l.empty() || l[0] == '#') continue;
        mods.push_back(l[0] == '/' ? std::filesystem::path(l) : std::filesystem::path(home) / "mods" / l);
      }
    }
    // De menos a más prioridad, igual que el sistema de archivos virtual: el último escrito gana.
    for (auto it = mods.rbegin(); it != mods.rend(); ++it) {
      const std::filesystem::path p = *it / "parches.json";
      std::error_code ec;
      if (std::filesystem::is_regular_file(p, ec)) AplicarArchivo(base, p, it->filename().string());
    }
  });
}
}  // namespace bbt_parches

void BbtCreditoPort(PPCContext& ctx, uint8_t* base) {
  bbt_parches::AplicarTodos(base);
  // BBT_LUA: scripts de los mods (una vez, al primer texto que dibuja el juego).
  bbt_lua::FijarFunciones([](const std::string& t) { REXLOG_INFO("{}", t); },
                          bbt_cabezas_especiales::CabezaScript, bbt_cabezas_especiales::TieneCabezaScript);
  bbt_lua::Iniciar(base);
  constexpr uint32_t kVacia = 0x820CBCC4u;
  if (uint32_t(ctx.lr) != 0x821D80C0u || ctx.r10.u32 != kVacia) return;
  if (base[kVacia] || base[kVacia + 1]) return;
  static uint32_t texto = 0;
  if (!texto) {
    static const char kTexto[] = "Android port: Curved (Diegoolol)";
    auto* ks = rex::system::kernel_state();
    if (!ks) return;
    const uint32_t n = uint32_t(sizeof(kTexto));   // incluye el 0 final
    const uint32_t g = ks->memory()->SystemHeapAlloc(n * 2);
    if (!g) return;
    for (uint32_t i = 0; i < n; ++i) { base[g + 2 * i] = 0; base[g + 2 * i + 1] = uint8_t(kTexto[i]); }
    texto = g;
  }
  ctx.r10.u64 = texto;
}
REX_HOOK_RAW(sub_821AE0C8) {
  BbtCreditoPort(ctx, base);
  __imp__sub_821AE0C8(ctx, base);
}

// BBT_LOGOS_ESRB: logos del arranque. La secuencia (constructor sub_821FFA20, vtable 0x820CD73C):
//   - crea cada logo con sub_821C22E8 (r5 = ruta de la textura, f1/f2 = ancho y alto): en +40 el de Xbox LIVE Arcade
//     (o el de ESRB, según la región) y en +36 el de Microsoft;
//   - los actualiza en sub_822001A8 (+28 tiempo, +32 estado: 0 = +40, 1 = Microsoft, 2 en adelante = The Behemoth);
//   - los dibuja en sub_821FFDA8 (en los estados 0 y 1 solo dibuja ese logo).
// Mientras salen, el juego carga el perfil en segundo plano: saltarlos deja llegar al menú sin el perfil cargado
// (cabezas por defecto, logros que tardan), así que por defecto se mantiene el tiempo original.
// BBT_LOGOS (variable de entorno, env.txt):
//   sin definir o "esrb" = ESRB en lugar de Xbox LIVE Arcade y después Microsoft (tiempo original)
//   "esrb_solo"           = Xbox LIVE Arcade en negro y ESRB en lugar de Microsoft
//   "negro"               = los dos en negro          "ms" = Xbox LIVE Arcade en negro y Microsoft visible
//   "rapido"              = salta el primero (¡perfil sin cargar!)   "ninguno" = salta los dos
//   "todos"               = como el original
namespace bbt_logos {
constexpr uint32_t kMs = 0x820CD6C8u, kEsrb = 0x820CD6ECu, kXbla = 0x820CD714u;
inline bool Modo(const char* m) {
  const char* v = std::getenv("BBT_LOGOS");
  if (!v || !*v) v = "esrb";
  return std::strcmp(v, m) == 0;
}
}  // namespace bbt_logos

REX_HOOK_RAW(sub_821C22E8) {   // creación de cada logo: cambiar la textura
  const uint32_t ruta = ctx.r5.u32;
  if (ruta == bbt_logos::kXbla && bbt_logos::Modo("esrb")) {
    ctx.r5.u64 = bbt_logos::kEsrb;   // mismo hueco y tamaño que usa el juego para ESRB
    REXLOG_INFO("BBT logos: ESRB en lugar de Xbox LIVE Arcade");
  } else if (ruta == bbt_logos::kMs && bbt_logos::Modo("esrb_solo")) {
    ctx.r5.u64 = bbt_logos::kEsrb;
    ctx.f1.f64 = 2.0;   // el tamaño con el que el juego crea el de ESRB (2 x 1)
    ctx.f2.f64 = 1.0;
    REXLOG_INFO("BBT logos: ESRB en lugar de Microsoft");
  }
  __imp__sub_821C22E8(ctx, base);
}

REX_HOOK_RAW(sub_822001A8) {   // actualización: saltar logos solo si se pide
  const uint32_t obj = ctx.r3.u32;
  const uint32_t estado = REX_LOAD_U32(obj + 32);
  if (estado <= 1 && ((bbt_logos::Modo("rapido") && estado == 0) || bbt_logos::Modo("ninguno"))) {
    const float alto = 1000.0f;
    uint32_t bits;
    std::memcpy(&bits, &alto, 4);
    REX_STORE_U32(obj + 28, bits);
  }
  __imp__sub_822001A8(ctx, base);
}

REX_HOOK_RAW(sub_821FFDA8) {   // dibujo: logos en negro
  const uint32_t estado = REX_LOAD_U32(ctx.r3.u32 + 32);
  const bool negro = (estado == 0 && (bbt_logos::Modo("esrb_solo") || bbt_logos::Modo("negro") || bbt_logos::Modo("ms"))) ||
                     (estado == 1 && bbt_logos::Modo("negro"));
  if (negro) {
    ctx.r3.u64 = 0;   // el método no dibuja nada más en estos estados y siempre devuelve 0
    return;
  }
  __imp__sub_821FFDA8(ctx, base);
}
// ===== fin BBT =====

// Resultados del nivel: el juego pide el texto 639 ("Replay Level").
void BbtNotaResultados() {
    bbt_ctx::g_resultados.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
}

// Última vez que el juego preguntó por el botón N (para la capa táctil).
extern "C" int64_t BbtUltimaConsulta(uint32_t id) {
  return id < 128 ? bbt_botones::g_consulta[id].load(std::memory_order_relaxed) : 0;
}
