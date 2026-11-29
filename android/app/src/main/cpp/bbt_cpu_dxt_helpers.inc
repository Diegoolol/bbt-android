// ===== BBT: descompresión DXT en la CPU (insertado en vulkan/texture_cache.cpp) =====
// El shader de descompresión DXT de Xenos produce texturas con una rejilla de puntos en GPU Mali
// (el mismo shader funciona bien en PC). Aquí se descomprimen DXT1/DXT3/DXT5 en la CPU.
#include <mutex>
#include <thread>
#include <tuple>
#include <vector>

REXCVAR_DEFINE_BOOL(bbt_cpu_dxt, true, "GPU",
                    "BBT: descomprimir texturas DXT en la CPU (arreglo para GPU Mali)");

namespace bbt_dxt {

inline void Color565(uint16_t c, uint8_t out[4]) {
  uint32_t r = (c >> 11) & 31, g = (c >> 5) & 63, b = c & 31;
  out[0] = uint8_t((r << 3) | (r >> 2));
  out[1] = uint8_t((g << 2) | (g >> 4));
  out[2] = uint8_t((b << 3) | (b >> 2));
  out[3] = 255;
}

// Bloque de color BC1 (8 bytes, little-endian). force_four: BC2/BC3 siempre usan 4 colores.
inline void DecodeColor(const uint8_t* b, bool force_four, uint8_t px[16][4]) {
  uint16_t c0 = uint16_t(b[0] | (b[1] << 8)), c1 = uint16_t(b[2] | (b[3] << 8));
  uint32_t idx = uint32_t(b[4]) | (uint32_t(b[5]) << 8) | (uint32_t(b[6]) << 16) |
                 (uint32_t(b[7]) << 24);
  uint8_t p[4][4];
  Color565(c0, p[0]);
  Color565(c1, p[1]);
  if (force_four || c0 > c1) {
    for (int k = 0; k < 3; ++k) {
      p[2][k] = uint8_t((2 * p[0][k] + p[1][k]) / 3);
      p[3][k] = uint8_t((p[0][k] + 2 * p[1][k]) / 3);
    }
    p[2][3] = p[3][3] = 255;
  } else {
    for (int k = 0; k < 3; ++k) {
      p[2][k] = uint8_t((p[0][k] + p[1][k]) / 2);
      p[3][k] = 0;
    }
    p[2][3] = 255;
    p[3][3] = 0;  // transparente
  }
  for (int i = 0; i < 16; ++i) {
    std::memcpy(px[i], p[(idx >> (2 * i)) & 3], 4);
  }
}

// Alfa explícito de BC2 (DXT3): 4 bits por píxel.
inline void AlphaExplicit(const uint8_t* b, uint8_t px[16][4]) {
  for (int i = 0; i < 16; ++i) {
    px[i][3] = uint8_t(((b[i >> 1] >> ((i & 1) * 4)) & 15) * 17);
  }
}

// Alfa interpolado de BC3 (DXT5): dos extremos y 16 índices de 3 bits.
inline void AlphaInterp(const uint8_t* b, uint8_t px[16][4]) {
  uint8_t a[8];
  a[0] = b[0];
  a[1] = b[1];
  if (a[0] > a[1]) {
    for (int i = 1; i < 7; ++i) a[i + 1] = uint8_t(((7 - i) * a[0] + i * a[1]) / 7);
  } else {
    for (int i = 1; i < 5; ++i) a[i + 1] = uint8_t(((5 - i) * a[0] + i * a[1]) / 5);
    a[6] = 0;
    a[7] = 255;
  }
  uint64_t bits = 0;
  for (int i = 0; i < 6; ++i) bits |= uint64_t(b[2 + i]) << (8 * i);
  for (int i = 0; i < 16; ++i) px[i][3] = a[(bits >> (3 * i)) & 7];
}

// Buffers temporales que la GPU todavía puede estar leyendo.
struct Pending {
  VkBuffer buffer;
  VmaAllocation allocation;
  uint64_t submission;
};
inline std::mutex& PendingMutex() { static std::mutex m; return m; }
inline std::vector<Pending>& PendingList() { static std::vector<Pending> v; return v; }

inline void Retire(VkBuffer buffer, VmaAllocation allocation, uint64_t submission) {
  std::lock_guard<std::mutex> lock(PendingMutex());
  PendingList().push_back({buffer, allocation, submission});
}

inline void FreeCompleted(VmaAllocator allocator, uint64_t completed_submission) {
  std::lock_guard<std::mutex> lock(PendingMutex());
  auto& list = PendingList();
  for (size_t i = 0; i < list.size();) {
    if (list[i].submission <= completed_submission) {
      vmaDestroyBuffer(allocator, list[i].buffer, list[i].allocation);
      list[i] = list.back();
      list.pop_back();
    } else {
      ++i;
    }
  }
}

}  // namespace bbt_dxt
// SharedMemory::memory() es protegida. La norma de C++ no aplica el control de acceso al nombrar
// miembros en una instanciación explícita de plantilla; así obtenemos un puntero a esa función
// sin modificar el SDK. Solo se usa para leer la memoria del juego.
auto bbt_shared_memory_fn();
template <auto M>
struct BbtSharedMemoryAccess {
  friend auto bbt_shared_memory_fn() { return M; }
};
template struct BbtSharedMemoryAccess<&rex::graphics::SharedMemory::memory>;

// ===== fin BBT =====

