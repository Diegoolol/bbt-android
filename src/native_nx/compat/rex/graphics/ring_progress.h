// BBT: ring_progress para el renderizador nativo (de BattleBlockRecomp-NX). El runtime 0.12 no lo trae:
// el renderizador avisa del progreso del anillo de órdenes y de dónde se escribe el puntero de lectura.
#pragma once
#include <cstdint>

namespace rex::graphics {
void NotifyRingProgress();
void SetReadPointerWritebackAddress(uint32_t address);
uint32_t GetReadPointerWritebackAddress();
uint32_t GetRingProgressCount();
// Espera a que el contador pase de seen_count, como mucho timeout_us microsegundos.
void WaitForRingProgress(uint32_t seen_count, uint32_t timeout_us);
}  // namespace rex::graphics
