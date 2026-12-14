// BBT: aplica una actualización del título (default.xexp) a default.xex con el mismo código que usa el runtime de
// ReXGlue, y guarda las dos imágenes en memoria (original y parcheada) para compararlas o para generar el código.
// Uso: bbt-xex-parche default.xex default.xexp imagen_base.bin imagen_tu.bin
#include "filesystem/xex_image.h"

#include <algorithm>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

using rex::filesystem::XEXImage;

static std::vector<uint8_t> Leer(const char* ruta) {
  std::ifstream f(ruta, std::ios::binary);
  return std::vector<uint8_t>(std::istreambuf_iterator<char>(f), {});
}

static bool Escribir(const char* ruta, const std::vector<uint8_t>& d) {
  std::ofstream f(ruta, std::ios::binary);
  f.write(reinterpret_cast<const char*>(d.data()), std::streamsize(d.size()));
  return bool(f);
}

int main(int argc, char** argv) {
  if (argc < 5) {
    std::fprintf(stderr, "Uso: %s default.xex default.xexp imagen_base.bin imagen_tu.bin\n", argv[0]);
    return 2;
  }
  const std::vector<uint8_t> xex = Leer(argv[1]), xexp = Leer(argv[2]);
  if (xex.empty() || xexp.empty()) { std::fprintf(stderr, "No se pudo leer el xex o el xexp\n"); return 1; }

  auto base = XEXImage::Parse(xex);
  if (!base) { std::fprintf(stderr, "default.xex: %s\n", base.error().GetDescription().c_str()); return 1; }
  std::vector<uint8_t> imagen(base->GetImageSize());
  if (auto r = base->Decode(xex, imagen); !r) {
    std::fprintf(stderr, "Decodificar default.xex: %s\n", r.error().GetDescription().c_str());
    return 1;
  }
  Escribir(argv[3], imagen);
  std::printf("Imagen original: %zu bytes -> %s\n", imagen.size(), argv[3]);

  auto parche = XEXImage::Parse(xexp);
  if (!parche) { std::fprintf(stderr, "default.xexp: %s\n", parche.error().GetDescription().c_str()); return 1; }
  auto nueva = base->ApplyHeaderDelta(*parche);
  if (!nueva) { std::fprintf(stderr, "Cabeceras del parche: %s\n", nueva.error().GetDescription().c_str()); return 1; }
  const size_t tam_nueva = (*nueva)->GetImageSize();
  std::vector<uint8_t> parcheada = imagen;
  parcheada.resize(std::max(imagen.size(), tam_nueva));
  if (auto r = (*nueva)->ApplyImageDelta(*parche, parcheada); !r) {
    std::fprintf(stderr, "Imagen del parche: %s\n", r.error().GetDescription().c_str());
    return 1;
  }
  parcheada.resize(tam_nueva);
  Escribir(argv[4], parcheada);
  std::printf("Imagen con la TU: %zu bytes -> %s\n", parcheada.size(), argv[4]);
  return 0;
}
