// BBT: scripts Lua de los mods. Cada mod activo con scripts/main.lua tiene su propio estado de Lua (aislado de
// los demás). Los scripts registran funciones para eventos del juego con bbt.al(evento, función) y usan la API
// "bbt" (memoria del juego, cabezas especiales, fecha, registro, ajustes). Ver docs/MODS_LUA.md.
// Eventos: inicio, jugador_conectado, sonido, situacion, boton.
#include "bbt_lua.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <vector>

extern "C" {
#include "lauxlib.h"
#include "lua.h"
#include "lualib.h"
}

namespace bbt_lua {
namespace {

struct Mod {
  std::string nombre;
  std::filesystem::path dir;
  lua_State* L = nullptr;
  std::map<std::string, std::string> ajustes;   // files/mods_ajustes/<carpeta>.txt (los escribe el lanzador)
  int errores = 0;
  bool apagado = false;   // demasiados errores: se dejan de llamar sus funciones
};

constexpr int kMaxErrores = 20;
std::vector<Mod*> g_mods;
std::set<std::string> g_eventos;          // eventos con alguna función registrada
std::recursive_mutex g_mutex;             // los estados de Lua no admiten varios hilos a la vez
uint8_t* g_base = nullptr;
std::string g_home;
FnLog g_log = nullptr;
FnCabeza g_cabeza = nullptr;
FnTieneCabeza g_tiene = nullptr;

void Log(const std::string& t) {
  if (g_log) g_log(t);
  else std::fprintf(stderr, "%s\n", t.c_str());
}

Mod* ModDe(lua_State* L) {
  lua_getfield(L, LUA_REGISTRYINDEX, "bbt_mod");
  Mod* m = static_cast<Mod*>(lua_touserdata(L, -1));
  lua_pop(L, 1);
  return m;
}

// ---- Memoria del juego (big-endian, como la Xbox 360). Direcciones de 32 bits. ----
uint32_t Dir(lua_State* L, int i, uint32_t tam) {
  lua_Integer d = luaL_checkinteger(L, i);
  if (!g_base) luaL_error(L, "la memoria del juego aún no está disponible");
  if (d < 0x10000 || d + tam > 0x100000000LL) luaL_error(L, "dirección fuera de rango: 0x%08X", (unsigned) d);
  return uint32_t(d);
}
int LeerU8(lua_State* L) { lua_pushinteger(L, g_base[Dir(L, 1, 1)]); return 1; }
int LeerU16(lua_State* L) {
  uint32_t d = Dir(L, 1, 2);
  lua_pushinteger(L, (g_base[d] << 8) | g_base[d + 1]);
  return 1;
}
int LeerU32(lua_State* L) {
  uint32_t d = Dir(L, 1, 4), v;
  std::memcpy(&v, g_base + d, 4);
  lua_pushinteger(L, __builtin_bswap32(v));
  return 1;
}
int LeerF32(lua_State* L) {
  uint32_t d = Dir(L, 1, 4), v;
  std::memcpy(&v, g_base + d, 4);
  v = __builtin_bswap32(v);
  float f;
  std::memcpy(&f, &v, 4);
  lua_pushnumber(L, f);
  return 1;
}
int EscribirU8(lua_State* L) { g_base[Dir(L, 1, 1)] = uint8_t(luaL_checkinteger(L, 2)); return 0; }
int EscribirU16(lua_State* L) {
  uint32_t d = Dir(L, 1, 2);
  uint32_t v = uint32_t(luaL_checkinteger(L, 2));
  g_base[d] = uint8_t(v >> 8);
  g_base[d + 1] = uint8_t(v);
  return 0;
}
int EscribirU32(lua_State* L) {
  uint32_t d = Dir(L, 1, 4);
  uint32_t v = __builtin_bswap32(uint32_t(luaL_checkinteger(L, 2)));
  std::memcpy(g_base + d, &v, 4);
  return 0;
}
int EscribirF32(lua_State* L) {
  uint32_t d = Dir(L, 1, 4);
  float f = float(luaL_checknumber(L, 2));
  uint32_t v;
  std::memcpy(&v, &f, 4);
  v = __builtin_bswap32(v);
  std::memcpy(g_base + d, &v, 4);
  return 0;
}

// ---- Registro, eventos, fecha y cabezas ----
int Registrar(lua_State* L) {   // bbt.log(...)
  Mod* m = ModDe(L);
  std::string t = "[" + (m ? m->nombre : std::string("?")) + "] ";
  int n = lua_gettop(L);
  for (int i = 1; i <= n; ++i) {
    if (i > 1) t += " ";
    t += luaL_tolstring(L, i, nullptr);
    lua_pop(L, 1);
  }
  Log("BBT Lua " + t);
  return 0;
}

int Al(lua_State* L) {   // bbt.al(evento, funcion)
  const char* ev = luaL_checkstring(L, 1);
  luaL_checktype(L, 2, LUA_TFUNCTION);
  lua_getfield(L, LUA_REGISTRYINDEX, "bbt_eventos");
  if (lua_getfield(L, -1, ev) != LUA_TTABLE) {
    lua_pop(L, 1);
    lua_newtable(L);
    lua_pushvalue(L, -1);
    lua_setfield(L, -3, ev);
  }
  lua_pushvalue(L, 2);
  lua_rawseti(L, -2, lua_rawlen(L, -2) + 1);
  lua_pop(L, 2);
  g_eventos.insert(ev);
  return 0;
}

int Fecha(lua_State* L) {   // bbt.fecha(): {anio, mes, dia, hora, minuto, dia_semana (0 domingo), dia_anio}
  std::time_t t = std::time(nullptr);
  std::tm tm{};
  localtime_r(&t, &tm);
  lua_newtable(L);
  auto campo = [&](const char* k, int v) { lua_pushinteger(L, v); lua_setfield(L, -2, k); };
  campo("anio", tm.tm_year + 1900);
  campo("mes", tm.tm_mon + 1);
  campo("dia", tm.tm_mday);
  campo("hora", tm.tm_hour);
  campo("minuto", tm.tm_min);
  campo("dia_semana", tm.tm_wday);
  campo("dia_anio", tm.tm_yday + 1);
  return 1;
}

int Cabeza(lua_State* L) {   // bbt.cabeza_especial(jugador, bit, texto) -> true si la dio (solo en jugador_conectado)
  uint32_t j = uint32_t(luaL_checkinteger(L, 1)), b = uint32_t(luaL_checkinteger(L, 2));
  std::string texto = luaL_optstring(L, 3, "");
  if (b >= 64) return luaL_error(L, "bit de cabeza fuera de rango (0-63): %d", (int) b);
  lua_pushboolean(L, g_cabeza && g_cabeza(j, b, texto));
  return 1;
}

int TieneCabeza(lua_State* L) {   // bbt.tiene_cabeza(jugador, bit) -> true/false/nil (nil: no disponible ahora)
  uint32_t j = uint32_t(luaL_checkinteger(L, 1)), b = uint32_t(luaL_checkinteger(L, 2));
  int r = g_tiene && b < 64 ? g_tiene(j, b) : -1;
  if (r < 0) lua_pushnil(L);
  else lua_pushboolean(L, r != 0);
  return 1;
}

int Ajuste(lua_State* L) {   // bbt.ajuste(clave, defecto): valor elegido en el lanzador, del tipo del defecto
  Mod* m = ModDe(L);
  const char* k = luaL_checkstring(L, 1);
  lua_settop(L, 2);
  auto it = m ? m->ajustes.find(k) : std::map<std::string, std::string>::iterator();
  if (!m || it == m->ajustes.end()) return 1;   // sin valor guardado: el defecto (o nil)
  const std::string& v = it->second;
  const int tipo = lua_type(L, 2);
  if (tipo == LUA_TBOOLEAN || ((tipo == LUA_TNIL) && (v == "true" || v == "false"))) {
    lua_pushboolean(L, v == "true" || v == "1");
  } else if (tipo == LUA_TNUMBER || tipo == LUA_TNIL) {
    if (!lua_stringtonumber(L, v.c_str())) {
      if (tipo == LUA_TNUMBER) lua_pushvalue(L, 2);
      else lua_pushstring(L, v.c_str());
    }
  } else {
    lua_pushstring(L, v.c_str());
  }
  return 1;
}

const char* NombreSituacion(int c) {
  switch (c) {
    case 0: return "partida";
    case 1: return "menu";
    case 2: return "pausa";
    case 3: return "personalizacion";
    case 4: return "cinematica";
    case 5: return "titulo";
    case 6: return "sin_controles";
    case 7: return "editor";
    case 8: return "menu_principal";
    case 9: return "sala_lan";
    case 10: return "sala_lan_invitado";
    case 11: return "lista_lan";
    case 12: return "resultados";
    default: return "desconocida";
  }
}

// Llama a las funciones registradas para un evento. Los argumentos ya están en la pila de cada estado (empujar()).
template <typename Empujar>
void Lanzar(const char* ev, Empujar empujar) {
  std::lock_guard<std::recursive_mutex> lock(g_mutex);
  if (!g_eventos.count(ev)) return;
  for (Mod* m : g_mods) {
    if (m->apagado) continue;
    lua_State* L = m->L;
    lua_getfield(L, LUA_REGISTRYINDEX, "bbt_eventos");
    if (lua_getfield(L, -1, ev) != LUA_TTABLE) {
      lua_pop(L, 2);
      continue;
    }
    lua_Integer n = lua_rawlen(L, -1);
    for (lua_Integer i = 1; i <= n && !m->apagado; ++i) {
      lua_rawgeti(L, -1, i);
      int nargs = empujar(L);
      if (lua_pcall(L, nargs, 0, 0) != LUA_OK) {
        Log("BBT Lua [" + m->nombre + "] error en '" + ev + "': " + lua_tostring(L, -1));
        lua_pop(L, 1);
        if (++m->errores >= kMaxErrores) {
          m->apagado = true;
          Log("BBT Lua [" + m->nombre + "] demasiados errores: sus scripts se desactivan hasta reiniciar");
        }
      }
    }
    lua_pop(L, 2);
  }
}

std::string Trim(std::string v) {
  while (!v.empty() && (v.back() == ' ' || v.back() == '\t' || v.back() == '\r' || v.back() == '\n')) v.pop_back();
  size_t i = 0;
  while (i < v.size() && (v[i] == ' ' || v[i] == '\t')) ++i;
  return v.substr(i);
}

void CargarMod(const std::filesystem::path& dir) {
  std::error_code ec;
  const auto script = dir / "scripts" / "main.lua";
  if (!std::filesystem::is_regular_file(script, ec)) return;
  Mod* m = new Mod();
  m->nombre = dir.filename().string();
  m->dir = dir;
  {   // valores de sus ajustes (el lanzador los guarda como "clave=valor")
    std::ifstream fa(g_home + "/mods_ajustes/" + m->nombre + ".txt");
    std::string l;
    while (std::getline(fa, l)) {
      l = Trim(l);
      const size_t igual = l.find('=');
      if (l.empty() || l[0] == '#' || igual == std::string::npos) continue;
      m->ajustes[Trim(l.substr(0, igual))] = Trim(l.substr(igual + 1));
    }
  }
  lua_State* L = luaL_newstate();
  if (!L) { delete m; return; }
  m->L = L;
  // Bibliotecas seguras: sin io ni os (el juego no necesita que un mod toque archivos o procesos).
  luaL_requiref(L, LUA_GNAME, luaopen_base, 1);
  luaL_requiref(L, LUA_TABLIBNAME, luaopen_table, 1);
  luaL_requiref(L, LUA_STRLIBNAME, luaopen_string, 1);
  luaL_requiref(L, LUA_MATHLIBNAME, luaopen_math, 1);
  luaL_requiref(L, LUA_UTF8LIBNAME, luaopen_utf8, 1);
  luaL_requiref(L, LUA_COLIBNAME, luaopen_coroutine, 1);
  luaL_requiref(L, LUA_LOADLIBNAME, luaopen_package, 1);
  lua_pop(L, 7);
  // require("x") busca scripts/x.lua del propio mod; nada de bibliotecas nativas.
  lua_getglobal(L, "package");
  lua_pushstring(L, ((dir / "scripts" / "?.lua").string()).c_str());
  lua_setfield(L, -2, "path");
  lua_pushstring(L, "");
  lua_setfield(L, -2, "cpath");
  lua_getfield(L, -1, "searchers");   // quitar los buscadores de C (3 y 4)
  lua_pushnil(L); lua_rawseti(L, -2, 4);
  lua_pushnil(L); lua_rawseti(L, -2, 3);
  lua_pop(L, 2);
  for (const char* quitar : {"dofile", "loadfile"}) { lua_pushnil(L); lua_setglobal(L, quitar); }

  lua_pushlightuserdata(L, m);
  lua_setfield(L, LUA_REGISTRYINDEX, "bbt_mod");
  lua_newtable(L);
  lua_setfield(L, LUA_REGISTRYINDEX, "bbt_eventos");

  static const luaL_Reg api[] = {
      {"log", Registrar},          {"al", Al},                  {"ajuste", Ajuste},
      {"fecha", Fecha},            {"cabeza_especial", Cabeza}, {"tiene_cabeza", TieneCabeza},
      {"leer_u8", LeerU8},         {"leer_u16", LeerU16},       {"leer_u32", LeerU32},   {"leer_f32", LeerF32},
      {"escribir_u8", EscribirU8}, {"escribir_u16", EscribirU16}, {"escribir_u32", EscribirU32},
      {"escribir_f32", EscribirF32}, {nullptr, nullptr}};
  luaL_newlib(L, api);
  lua_pushstring(L, m->nombre.c_str());
  lua_setfield(L, -2, "mod");
  lua_pushinteger(L, 1);
  lua_setfield(L, -2, "version_api");
  lua_setglobal(L, "bbt");
  lua_pushcfunction(L, Registrar);   // print() también va al registro
  lua_setglobal(L, "print");

  g_mods.push_back(m);
  if (luaL_loadfile(L, script.string().c_str()) != LUA_OK || lua_pcall(L, 0, 0, 0) != LUA_OK) {
    Log("BBT Lua [" + m->nombre + "] no se pudo cargar main.lua: " + lua_tostring(L, -1));
    lua_pop(L, 1);
    m->apagado = true;
    return;
  }
  Log("BBT Lua [" + m->nombre + "] cargado");
}

}  // namespace

void FijarFunciones(FnLog log, FnCabeza cabeza, FnTieneCabeza tiene) {
  g_log = log;
  g_cabeza = cabeza;
  g_tiene = tiene;
}

void Iniciar(uint8_t* base) {
  static std::once_flag once;
  std::call_once(once, [base]() {
    std::lock_guard<std::recursive_mutex> lock(g_mutex);
    g_base = base;
    const char* home = std::getenv("HOME");
    if (!home) return;
    g_home = home;
    std::vector<std::filesystem::path> mods;   // de más a menos prioridad, como mods_activos.txt
    std::ifstream f(std::string(home) + "/mods_activos.txt");
    std::string linea;
    while (std::getline(f, linea)) {
      std::string l = Trim(linea);
      if (l.empty() || l[0] == '#') continue;
      mods.push_back(l[0] == '/' ? std::filesystem::path(l) : std::filesystem::path(home) / "mods" / l);
    }
    // Se cargan de menos a más prioridad: el de más prioridad recibe los eventos el último (tiene la última palabra).
    for (auto it = mods.rbegin(); it != mods.rend(); ++it) CargarMod(*it);
    Lanzar("inicio", [](lua_State*) { return 0; });
  });
}

bool HayEvento(const char* evento) {
  std::lock_guard<std::recursive_mutex> lock(g_mutex);
  return g_eventos.count(evento) != 0;
}

void JugadorConectado(uint32_t jugador) {
  Lanzar("jugador_conectado", [jugador](lua_State* L) {
    lua_pushinteger(L, jugador);
    return 1;
  });
}

void Sonido(uint32_t numero, const std::string& nombre, double volumen) {
  Lanzar("sonido", [&](lua_State* L) {
    lua_pushinteger(L, numero);
    lua_pushstring(L, nombre.c_str());
    lua_pushnumber(L, volumen);
    return 3;
  });
}

void Situacion(int nueva, int anterior) {
  Lanzar("situacion", [&](lua_State* L) {
    lua_pushstring(L, NombreSituacion(nueva));
    lua_pushinteger(L, nueva);
    lua_pushstring(L, anterior < 0 ? "" : NombreSituacion(anterior));
    return 3;
  });
}

void Boton(uint32_t jugador, const char* nombre, bool pulsado) {
  Lanzar("boton", [&](lua_State* L) {
    lua_pushinteger(L, jugador);
    lua_pushstring(L, nombre);
    lua_pushboolean(L, pulsado);
    return 3;
  });
}

}  // namespace bbt_lua
