// BBT: implementación de ring_progress para el renderizador nativo (ver ring_progress.h).
#include <rex/graphics/ring_progress.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <mutex>

namespace rex::graphics {
namespace {
std::atomic<uint32_t> g_progreso{0};
std::atomic<uint32_t> g_direccion_writeback{0};
std::mutex g_mutex;
std::condition_variable g_condicion;
}  // namespace

void NotifyRingProgress() {
  g_progreso.fetch_add(1, std::memory_order_seq_cst);
  std::lock_guard<std::mutex> lock(g_mutex);
  g_condicion.notify_all();
}

void SetReadPointerWritebackAddress(uint32_t address) {
  g_direccion_writeback.store(address, std::memory_order_relaxed);
}

uint32_t GetReadPointerWritebackAddress() { return g_direccion_writeback.load(std::memory_order_relaxed); }

uint32_t GetRingProgressCount() { return g_progreso.load(std::memory_order_seq_cst); }

void WaitForRingProgress(uint32_t seen_count, uint32_t timeout_us) {
  std::unique_lock<std::mutex> lock(g_mutex);
  g_condicion.wait_for(lock, std::chrono::microseconds(timeout_us),
                       [&] { return g_progreso.load(std::memory_order_seq_cst) != seen_count; });
}
}  // namespace rex::graphics
