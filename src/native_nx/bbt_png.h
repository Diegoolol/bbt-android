// BBT: escritura mínima de PNG RGBA de 8 bits, sin dependencias (deflate sin comprimir, en bloques "stored").
// Los archivos ocupan lo mismo que los píxeles (unos 64 KB para 128x128), pero cualquier editor los abre. Se usa
// para volcar texturas del renderizador nativo, una sola vez por textura.
#pragma once

#include <algorithm>
#include <cstdint>
#include <cstdio>
#include <string>
#include <vector>

namespace bbt_png {

inline uint32_t Crc(const uint8_t* d, size_t n, uint32_t c = 0xFFFFFFFFu) {
  static uint32_t tabla[256] = {};
  static bool lista = false;
  if (!lista) {
    for (uint32_t i = 0; i < 256; ++i) {
      uint32_t v = i;
      for (int k = 0; k < 8; ++k) v = (v & 1) ? 0xEDB88320u ^ (v >> 1) : v >> 1;
      tabla[i] = v;
    }
    lista = true;
  }
  for (size_t i = 0; i < n; ++i) c = tabla[(c ^ d[i]) & 0xFF] ^ (c >> 8);
  return c;
}

inline void Be32(std::vector<uint8_t>& v, uint32_t x) {
  v.push_back(uint8_t(x >> 24));
  v.push_back(uint8_t(x >> 16));
  v.push_back(uint8_t(x >> 8));
  v.push_back(uint8_t(x));
}

inline void Trozo(std::vector<uint8_t>& out, const char tipo[4], const std::vector<uint8_t>& datos) {
  Be32(out, uint32_t(datos.size()));
  std::vector<uint8_t> t(tipo, tipo + 4);
  t.insert(t.end(), datos.begin(), datos.end());
  out.insert(out.end(), t.begin(), t.end());
  Be32(out, Crc(t.data(), t.size()) ^ 0xFFFFFFFFu);
}

// Escribe `ancho` x `alto` píxeles RGBA (4 bytes, en orden R G B A); `paso` = bytes entre filas.
inline bool EscribirRgba(const std::string& ruta, uint32_t ancho, uint32_t alto, const uint8_t* px,
                         size_t paso) {
  if (!ancho || !alto || !px) return false;
  // Datos sin filtrar: un 0 (filtro "ninguno") delante de cada fila.
  const size_t fila = size_t(ancho) * 4;
  std::vector<uint8_t> crudo;
  crudo.reserve((fila + 1) * alto);
  for (uint32_t y = 0; y < alto; ++y) {
    crudo.push_back(0);
    crudo.insert(crudo.end(), px + y * paso, px + y * paso + fila);
  }
  // zlib: cabecera, bloques "stored" de hasta 65535 bytes y Adler-32.
  std::vector<uint8_t> z = {0x78, 0x01};
  for (size_t pos = 0; pos < crudo.size() || crudo.empty();) {
    const size_t n = std::min<size_t>(65535, crudo.size() - pos);
    const bool ultimo = pos + n >= crudo.size();
    z.push_back(ultimo ? 1 : 0);
    z.push_back(uint8_t(n));
    z.push_back(uint8_t(n >> 8));
    z.push_back(uint8_t(~n));
    z.push_back(uint8_t(~n >> 8));
    z.insert(z.end(), crudo.begin() + pos, crudo.begin() + pos + n);
    pos += n;
    if (ultimo) break;
  }
  uint32_t a = 1, b = 0;
  for (uint8_t c : crudo) {
    a = (a + c) % 65521;
    b = (b + a) % 65521;
  }
  Be32(z, (b << 16) | a);

  std::vector<uint8_t> out = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
  std::vector<uint8_t> ihdr;
  Be32(ihdr, ancho);
  Be32(ihdr, alto);
  ihdr.insert(ihdr.end(), {8, 6, 0, 0, 0});   // 8 bits, RGBA, sin entrelazado
  Trozo(out, "IHDR", ihdr);
  Trozo(out, "IDAT", z);
  Trozo(out, "IEND", {});

  const std::string temporal = ruta + ".tmp";
  FILE* f = std::fopen(temporal.c_str(), "wb");
  if (!f) return false;
  const bool bien = std::fwrite(out.data(), 1, out.size(), f) == out.size();
  if (std::fclose(f) != 0 || !bien) {
    std::remove(temporal.c_str());
    return false;
  }
  return std::rename(temporal.c_str(), ruta.c_str()) == 0;
}

}  // namespace bbt_png
