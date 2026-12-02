  // BBT: nombre del jugador elegido en los ajustes de la app (variable de entorno BBT_USER_NAME).
  {
    const char* bbt_nombre = std::getenv("BBT_USER_NAME");
    name_ = (bbt_nombre && *bbt_nombre) ? bbt_nombre : "User";
  }
