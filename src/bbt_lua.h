// BBT: scripts Lua de los mods (scripts/main.lua de cada mod activo). Ver docs/MODS_LUA.md.
#pragma once

#include <cstdint>
#include <string>

namespace bbt_lua {

// Funciones que pone bbt_hooks.cpp (dependen del juego).
using FnLog = void (*)(const std::string& texto);
using FnCabeza = bool (*)(uint32_t jugador, uint32_t bit, const std::string& texto);
using FnTieneCabeza = int (*)(uint32_t jugador, uint32_t bit);   // 1 sí, 0 no, -1 no disponible ahora
void FijarFunciones(FnLog log, FnCabeza cabeza, FnTieneCabeza tiene);

// Carga los scripts de los mods activos (una vez) y lanza el evento "inicio".
void Iniciar(uint8_t* base);

// ¿Algún script escucha este evento? (para no preparar datos si nadie los usa)
bool HayEvento(const char* evento);

// Eventos.
void JugadorConectado(uint32_t jugador);
void Sonido(uint32_t numero, const std::string& nombre, double volumen);
void Situacion(int nueva, int anterior);                               // situación del juego (menú, partida, pausa...)
void Boton(uint32_t jugador, const char* nombre, bool pulsado);         // cambio de un botón del mando de un jugador

}  // namespace bbt_lua
