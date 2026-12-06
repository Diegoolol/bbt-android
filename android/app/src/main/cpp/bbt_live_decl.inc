// BBT: experimento del teatro de la comunidad. Si existe files/simular_live, el lanzador pone BBT_SIMULAR_LIVE=1
// y el runtime responde "conectado a Xbox Live" (estado 2) y concede los privilegios, para ver qué pide el juego
// después. Sin el archivo todo sigue igual (estado 1, sin privilegios). Va aquí, en xam_user.cpp, porque el
// runtime es una biblioteca aparte (librexruntime.so) y no puede llamar a funciones de libmain.
extern "C" char* getenv(const char* nombre);   // la de la biblioteca de C (sin depender de los #include del SDK)
static bool BbtLiveActivo() {
  static const bool activo = [] {
    const char* e = getenv("BBT_SIMULAR_LIVE");
    const bool on = e && e[0] == '1';
#if defined(REXLOG_INFO)
    if (on) REXLOG_INFO("BBT: experimento, sesión de Xbox Live simulada");
#endif
    return on;
  }();
  return activo;
}
static uint32_t BbtSigninState(uint32_t real) { return BbtLiveActivo() ? 2u : real; }
static uint32_t BbtPrivilegio(uint32_t mask, uint32_t real) {
  if (!BbtLiveActivo()) return real;
#if defined(REXLOG_INFO)
  static uint64_t vistos[4] = {};   // privilegios 0-255 ya registrados (solo para el registro)
  if (mask < 256 && !(vistos[mask >> 6] & (uint64_t(1) << (mask & 63)))) {
    vistos[mask >> 6] |= uint64_t(1) << (mask & 63);
    REXLOG_INFO("BBT: el juego pide el privilegio {} (concedido)", mask);
  }
#endif
  return 1;
}
