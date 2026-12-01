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
  void BbtTituloPulsado();   // definida más abajo (namespace bbt_input)
  if (pad.buttons) BbtTituloPulsado();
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
void BbtNotaLista();                                  // definida más abajo
void BbtNotaDialogo();                                // definida más abajo
void BbtNotaSalidaMenu();                             // definida más abajo
void BbtDiagTextoDialogo(uint32_t lr, uint32_t texto);  // definida más abajo
REX_HOOK_RAW(sub_821AE6F8) {
  BbtDiagNota(3, uint32_t(ctx.lr));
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
std::atomic<int64_t> g_lista{0};          // lista de opciones de los menús (modos, ajustes...)
std::atomic<int64_t> g_pausa_cierre{0};   // menú de pausa en su animación de cierre
std::atomic<int64_t> g_salida_menu{0};
std::atomic<int64_t> g_tienda{0};
std::atomic<bool> g_titulo_superado{false};   // se pulsó un botón en "pulsa cualquier botón"         // tienda de prisioneros (es partida, aunque use el panel de pausa)    // diálogo "salir al menú" (texto 100) en pantalla
}  // namespace bbt_ctx

// ---- Descubrimiento de pantallas: desde dónde se llama a sub_821AE160 en cada una ----
REXCVAR_DEFINE_BOOL(bbt_ui_diag, false, "BBT",
                    "Registrar desde dónde se dibuja la interfaz (crear files/ui_now con una etiqueta)");
namespace bbt_ctx {
std::mutex g_mx;
std::map<uint64_t, int64_t> g_lrs;   // (función << 32 | dirección de retorno) -> última vez vista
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
  }
}
}  // namespace bbt_ctx

// Línea de tiempo: cada cambio en las señales activas (P pausa, X pausa cerrándose, C personalización,
// M menú/panel/diálogo, L lista, F escenario del teatro, W mundo).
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

REX_HOOK_RAW(sub_821AE160) {
  const uint32_t lr = uint32_t(ctx.lr);
  BbtDiagNota(1, lr);
  if (lr == 0x822354BCu || lr == 0x82235518u)   // interfaz propia de la tienda
    bbt_ctx::g_tienda.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  if (lr == 0x82296048u && REXCVAR_GET(bbt_ui_diag)) BbtPausaDiag(base, ctx.r17.u32);
  if (lr >= 0x821F63F0u && lr < 0x821F75E8u)
    bbt_ctx::g_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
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

REX_HOOK_RAW(sub_821AADA8) {
  const uint32_t lr = uint32_t(ctx.lr);
  BbtDiagNota(2, lr);
  if (lr >= 0x821F1618u && lr < 0x821F1FE8u)
    bbt_ctx::g_custom.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  else   // cualquier otro panel (ajustes y otros menús): nunca aparece jugando
    bbt_ctx::g_menu.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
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
  else if (lr == 0x82364608u)   // escenario de los menús (título, menú principal, ajustes)
    bbt_ctx::g_frontend.store(bbt_ctx::AhoraMs(), std::memory_order_relaxed);
  __imp__sub_822F01D0(ctx, base);
}

// 0 = partida, 1 = menú, 2 = pausa, 3 = personalización (4 = cinemática, pendiente).
extern "C" JNIEXPORT jint JNICALL
Java_com_bbt_recomp_TouchControlsView_nativeGetContext(JNIEnv*, jclass) {
  const int64_t t = bbt_ctx::AhoraMs();
  constexpr int64_t kVentana = 250;
  // Logos y pantalla de The Behemoth: hasta ver el escenario de los menús (el título), siempre menú.
  if (bbt_ctx::g_frontend.load(std::memory_order_relaxed) == 0) return 6;   // logos: sin botones
  // Pausa: el componente de pausa CON su lista de opciones. La tienda usa el mismo componente
  // (misma cadena de llamadas), pero sin lista: así se distinguen.
  if (t - bbt_ctx::g_pausa.load(std::memory_order_relaxed) < kVentana &&
      t - bbt_ctx::g_lista.load(std::memory_order_relaxed) < kVentana) return 2;
  // Tienda de prisioneros: partida, aunque reutilice el panel del menú de pausa.
  if (t - bbt_ctx::g_tienda.load(std::memory_order_relaxed) < kVentana) return 0;
  if (t - bbt_ctx::g_custom.load(std::memory_order_relaxed) < kVentana) return 3;
  if (t - bbt_ctx::g_menu.load(std::memory_order_relaxed) < kVentana) return 1;
  if (t - bbt_ctx::g_lista.load(std::memory_order_relaxed) < kVentana &&
      t - bbt_ctx::g_pausa_cierre.load(std::memory_order_relaxed) >= kVentana) return 1;
  // Escenario del teatro sin ningún menú encima: cinemática (o la pantalla del título).
  if (t - bbt_ctx::g_frontend.load(std::memory_order_relaxed) < kVentana)
    return bbt_ctx::g_menu.load(std::memory_order_relaxed) == 0
               ? (bbt_ctx::g_titulo_superado.load(std::memory_order_relaxed) ? 1 : 5)
               : 4;   // 5 título, 4 cinemática
  // Tras confirmar "salir al menú" hay ~1 s de transición sin interfaz: seguir en menú.
  if (t - bbt_ctx::g_salida_menu.load(std::memory_order_relaxed) < 1500) return 1;
  if (t - bbt_ctx::g_mundo.load(std::memory_order_relaxed) < kVentana) return 0;
  return 1;   // sin mundo: logos, ajustes, pantallas de carga... -> controles de menú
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
REX_HOOK_RAW(sub_822EE100) {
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
namespace bbt_input {
void BbtTituloPulsado() {
  if (bbt_ctx::g_titulo_superado.load(std::memory_order_relaxed)) return;
  if (bbt_ctx::g_frontend.load(std::memory_order_relaxed) != 0 &&
      bbt_ctx::g_menu.load(std::memory_order_relaxed) == 0)
    bbt_ctx::g_titulo_superado.store(true, std::memory_order_relaxed);
}
}  // namespace bbt_input
#endif
// ===== fin BBT =====
