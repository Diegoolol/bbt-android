// BBT: mods por capas. Solo en la carpeta del juego (\Device\Harddisk0\Partition1, solo lectura). Después de indexarla,
// lee $HOME/mods_activos.txt (una carpeta de mod por línea, la de más prioridad primero; nombre dentro de
// $HOME/mods o ruta absoluta; las líneas vacías o que empiezan por # no cuentan) y, por cada archivo de cada mod, hace
// que la entrada del juego con ese nombre (sin distinguir mayúsculas) apunte al archivo del mod; si no existía, la
// añade. Se aplican de menos a más prioridad, así que el primero de la lista gana. No se toca nada del disco.
// En la raíz del mod se ignoran mod.json, portada.png y la carpeta texturas (esa la lee native_textures.cpp).
{
  const bool bbt_es_juego = read_only_ && mount_path_ == "\\Device\\Harddisk0\\Partition1";
  const char* bbt_home = bbt_es_juego ? std::getenv("HOME") : nullptr;
  if (bbt_home) {
    std::vector<std::filesystem::path> bbt_mods;   // de más a menos prioridad
    if (FILE* f = std::fopen((std::string(bbt_home) + "/mods_activos.txt").c_str(), "r")) {
      char linea[1024];
      while (std::fgets(linea, sizeof(linea), f)) {
        std::string l(linea);
        while (!l.empty() && (l.back() == '\n' || l.back() == '\r' || l.back() == ' ')) l.pop_back();
        if (l.empty() || l[0] == '#') continue;
        bbt_mods.push_back(l[0] == '/' ? std::filesystem::path(l) : std::filesystem::path(bbt_home) / "mods" / l);
      }
      std::fclose(f);
    }
    for (auto it = bbt_mods.rbegin(); it != bbt_mods.rend(); ++it) {
      const std::filesystem::path& raiz = *it;
      std::error_code ec;
      if (!std::filesystem::is_directory(raiz, ec)) {
        REXFS_INFO("BBT mods: no existe la carpeta {}", rex::path_to_utf8(raiz));
        continue;
      }
      int sustituidos = 0, nuevos = 0;
      auto recorrer = [&](auto& self, HostPathEntry* destino, const std::filesystem::path& dir, bool en_raiz) -> void {
        std::error_code ec2;
        for (const auto& de : std::filesystem::directory_iterator(dir, ec2)) {
          const std::string nombre = rex::path_to_utf8(de.path().filename());
          if (nombre.empty() || nombre[0] == '.') continue;
          if (en_raiz && (rex::string::utf8_equal_case(nombre, "mod.json") ||
                          rex::string::utf8_equal_case(nombre, "portada.png") ||
                          rex::string::utf8_equal_case(nombre, "texturas") ||
                          rex::string::utf8_equal_case(nombre, "parches.json") ||
                          rex::string::utf8_equal_case(nombre, "scripts")))
            continue;
          rex::filesystem::FileInfo info;
          if (!rex::filesystem::GetInfo(de.path(), &info)) continue;
          auto* existente = static_cast<HostPathEntry*>(destino->GetChild(nombre));
          const bool existente_es_dir = existente && (existente->attributes() & kFileAttributeDirectory);
          if (info.type == rex::filesystem::FileInfo::Type::kDirectory) {
            if (existente_es_dir) {
              self(self, existente, de.path(), false);
            } else if (!existente) {
              auto* nueva = HostPathEntry::Create(this, destino, de.path(), info);
              if (!nueva) continue;
              destino->children_.push_back(std::unique_ptr<Entry>(nueva));
              self(self, nueva, de.path(), false);
              nueva->children_complete_ = true;
            }
            continue;
          }
          if (existente_es_dir) continue;   // una carpeta del juego con el nombre del archivo: no se toca
          auto* nueva = HostPathEntry::Create(this, destino, de.path(), info);
          if (!nueva) continue;
          if (existente) {
            for (auto& hijo : destino->children_) {
              if (hijo.get() == existente) {
                hijo.reset(nueva);
                break;
              }
            }
            ++sustituidos;
          } else {
            destino->children_.push_back(std::unique_ptr<Entry>(nueva));
            ++nuevos;
          }
        }
      };
      recorrer(recorrer, root_entry, raiz, true);
      REXFS_INFO("BBT mods: '{}': {} archivo(s) sustituido(s), {} nuevo(s)", rex::path_to_utf8(raiz.filename()),
                 sustituidos, nuevos);
    }
  }
}
