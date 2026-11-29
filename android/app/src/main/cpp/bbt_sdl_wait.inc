// BBT: en Android, SDL_WaitEvent sondea sin descanso cuando hay mandos activos (un núcleo al 100%).
// Esperamos nosotros: si no hay eventos, dormir 4 ms y volver a mirar.
if (!SDL_PollEvent(&event)) {
  SDL_Delay(4);
  continue;
}
