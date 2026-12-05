// BBT: contador de presentaciones que el renderizador nativo (de BattleBlockRecomp-NX) usa en sus
// estadísticas. En su runtime lo incrementaba el presentador; en el nuestro queda en 0 de momento.
#include <atomic>
#include <cstdint>

namespace rex::ui {
std::atomic<uint64_t> g_host_presents{0};
}  // namespace rex::ui
