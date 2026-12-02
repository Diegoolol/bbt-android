    // BBT: logros por jugador. El runtime guardaba un único archivo para todos los perfiles
    // (achievements/58410A30.toml), y un jugador nuevo veía los logros de otro. Ahora:
    // achievements/<nombre del jugador>/58410A30.toml (el nombre viene de BBT_USER_NAME).
    {
      const char* bbt_nombre = std::getenv("BBT_USER_NAME");
      std::string bbt_carpeta = (bbt_nombre && *bbt_nombre) ? bbt_nombre : "User";
      for (char& c : bbt_carpeta)
        if (!(std::isalnum(static_cast<unsigned char>(c)) || c == ' ' || c == '-' || c == '_')) c = '_';
      std::error_code bbt_error;
      std::filesystem::create_directories(user_root / "achievements" / bbt_carpeta, bbt_error);
      achievement_manager_.SetUnlockSavePath(user_root / "achievements" / bbt_carpeta /
                                             fmt::format("{:08X}.toml", title_id()));
    }
