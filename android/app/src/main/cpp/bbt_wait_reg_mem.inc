          // BBT: WAIT_REG_MEM dormía wait/0x100 milisegundos (al menos 1 ms) antes de volver a
          // comprobar. En este juego es la GPU esperando a que la CPU ponga a 0 una palabra de la
          // zona de señales (1FCA3004): el juego y la GPU trabajan por turnos, unas 25 veces por
          // fotograma, y el tiempo de "despertar" en cada turno se suma. Espera mixta: unas
          // comprobaciones rápidas cediendo el procesador y, si la palabra no cambia, dormir poco.
          // Medido en las puertas de nivel: mínimo de 31 fps -> 44 fps, con +7% de CPU en este hilo.
          // Ajustable con BBT_WAIT_SPIN y BBT_WAIT_SLEEP_US (env.txt).
          {
            static const int bbt_giros = [] {
              const char* v = std::getenv("BBT_WAIT_SPIN");
              return v ? std::atoi(v) : 200;
            }();
            static const int bbt_dormir_us = [] {
              const char* v = std::getenv("BBT_WAIT_SLEEP_US");
              return v ? std::atoi(v) : 20;
            }();
            bool bbt_cambio = false;
            if (is_memory) {
              const volatile uint32_t* bbt_palabra = reinterpret_cast<const volatile uint32_t*>(
                  memory_->TranslatePhysical(poll_reg_addr & ~uint32_t(0x3)));
              const uint32_t bbt_antes = *bbt_palabra;
              for (int i = 0; i < bbt_giros && !bbt_cambio; ++i) {
                rex::thread::MaybeYield();
                bbt_cambio = *bbt_palabra != bbt_antes;
              }
            }
            if (!bbt_cambio) {
              rex::thread::Sleep(std::chrono::microseconds(bbt_dormir_us));
            }
          }
