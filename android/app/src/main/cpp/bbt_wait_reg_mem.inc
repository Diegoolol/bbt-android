          // BBT: WAIT_REG_MEM dormía wait/0x100 milisegundos (al menos 1 ms) antes de volver a
          // comprobar. En este juego es la GPU esperando a que la CPU ponga a 0 una palabra de la
          // zona de señales (1FCA3004), algo que suele ocurrir en microsegundos y se repite muchas
          // veces por fotograma en las vistas previas de las puertas de nivel.
          // Espera mixta: hasta ~40 comprobaciones rápidas cediendo el procesador (sin dormir),
          // saliendo en cuanto la palabra cambie; si no cambia, dormir 100 µs. El bucle de
          // alrededor vuelve a leer y comparar el valor después.
          {
            bool bbt_cambio = false;
            if (is_memory) {
              const volatile uint32_t* bbt_palabra = reinterpret_cast<const volatile uint32_t*>(
                  memory_->TranslatePhysical(poll_reg_addr & ~uint32_t(0x3)));
              const uint32_t bbt_antes = *bbt_palabra;
              for (int i = 0; i < 40 && !bbt_cambio; ++i) {
                rex::thread::MaybeYield();
                bbt_cambio = *bbt_palabra != bbt_antes;
              }
            }
            if (!bbt_cambio) {
              rex::thread::Sleep(std::chrono::microseconds(100));
            }
          }
