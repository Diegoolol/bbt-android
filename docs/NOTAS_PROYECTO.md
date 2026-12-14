# BattleBlock Theater → Android: notas del proyecto

Port personal de BattleBlock Theater (Xbox 360, Title ID 58410A30) a Android ARM64 mediante
recompilación estática con ReXGlue. Uso personal con copias compradas. No distribuir el juego
ni el código generado. El APK público (Releases) sí se publica desde dic 2026, asumiendo el riesgo: libmain.so
contiene el código del juego traducido, pero ningún archivo del juego. Se compila con tools/build_publica.sh. Si hay
una reclamación, se retiran los APK; hay respaldo completo del repo en ~/respaldos/bbt-android.git y un .bundle en
el escritorio de Windows (bbtxb360).

## Estado (v0.9)
- Funciona en Google Pixel 8 Pro (Android 17, GPU Mali-G715, Vulkan 1.4): fluido, imagen correcta.
- Versión completa (license_mask), guardado de progreso, solo horizontal.
- Controles táctiles con estilo cartoon, joystick izquierdo siempre visible y flotante,
  cámara por arrastre en el lado derecho, iconos blancos, desvanecimiento por inactividad.
- Mando USB/Bluetooth (SDL3). Con mando: alternancia modo táctil / modo mando;
  los controles ocultos no reciben toques (el primer toque solo los muestra).
- Icono de la app: imagen propia (res/drawable-nodpi/icon_bbt.png), fondo blanco, margen 20%.

## Qué es técnicamente
Recompilación estática: CPU nativa (PowerPC → C++ → ARM64), sistema de la 360
reimplementado por el runtime, GPU (renderizador Xenos → Vulkan) y audio (XMA) emulados.

## Rutas (WSL Ubuntu, usuario diego)
- ~/ref/bbt-android: proyecto Android (este repositorio).
- ~/ref/nfsmw-android: base y SDK (github codepdbh/nfsmw-android, revisión a7e6e4c,
  SDK adaptado de ReXGlue 0.10). Cambio local: tools/fetch_thirdparty.py omite los archivos
  faltantes de MoltenVK (ver docs/nfsmw-android.patch).
- ~/ref/nfsmw-android/sdk/out/linux-amd64/rexglue: herramienta de codegen (compilada con
  cmake -S sdk -B out/host -DCMAKE_C_FLAGS=-msse4.1).
- ~/ref/bbt_game → ~/bbtrex/assets (default.xex + GameData). game_root = "../bbt_game".
- ~/bbtrex: versión PC (Linux) con ReXGlue SDK 0.12 en ~/rexglue-sdk.
- ~/ref/carbon: referencia (NFS Carbon 360 Android), de donde salió la estructura Android.
- Teléfono: juego en /sdcard/BBT; datos de la app en /sdcard/Android/data/com.bbt.recomp/files
  (logs en data/bbt/logs/, perfil y guardado en data/bbt/58410A30/profile/User/).

## Herramientas
JDK 17, Android SDK en ~/android-sdk (platforms 35, build-tools 35.0.0),
NDK 28.2.13676358, CMake 3.30.5 (sdkmanager "cmake;3.30.5"), Clang 22 en WSL.

## Compilar e instalar
    cd ~/ref/bbt-android && $REXGLUE codegen bbt_manifest.toml   # solo si cambia el análisis
    cd android && ./gradlew assembleRelease
    adb install -r app/build/outputs/apk/release/app-release.apk
Subir versionCode/versionName en app/build.gradle en cada versión (el lanzador cachea el icono).

## Configuración de la recompilación
- bbt_manifest.toml: sdk_version "0.10.0", includes = ["bbt_analysis.toml"].
- bbt_analysis.toml: funciones declaradas a mano que el analizador no detecta
  (p. ej. 0x821BB990; y las faltantes comparadas con la lista de la v0.12, como 0x8244D7A8).
  Síntoma de una que falte: "[FATAL] Call to invalid or unregistered function at guest address".

## Hooks (src/bbt_hooks.cpp)
- REX_STUB_RETURN(sub_82446648, 1): desactiva el hilo "SenStats Background Thread" (estadísticas
  en línea). Bandera en 0x8254584D, texto en 0x82151074.
- Solo PC Linux x86_64: reemplazo de ExTerminateThread con longjmp a sub_822D92F8 (el SDK 0.12
  fallaba al terminar hilos con excepción). Desactivado en Android.
- __imp__XamInputGetState reemplazado por un mando virtual que suma tres fuentes:
  AddKeyboard (PC), AddTouch (JNI desde TouchControlsView) y AddGamepad (SDL3).
  XINPUT_STATE big-endian con contador de paquetes.

## Botones (mando Xbox)
A saltar, X deslizar, B golpear, Y explotar/arma, RT lanzar y recoger, LT pedir ayuda,
LB stats (icono gema), RB sin uso confirmado, Start pausa, Back.
Teclado en PC: flechas, Z/X/C/V, Enter, Retroceso, A/S, Q/W.

## App Android (android/)
- MainActivity: comprueba permiso de archivos y /storage/emulated/0/BBT/default.xex.
- GameActivity (SDLActivity, librerías SDL3 y main): fija HOME, XDG_*, TMPDIR y
  SDL_ORIENTATIONS antes de super.onCreate; orientación SENSOR_LANDSCAPE; añade la capa táctil;
  escucha conexión de mandos (InputManager) y uso del mando (dispatchKeyEvent /
  dispatchGenericMotionEvent, sticks con umbral 0.3 para ignorar drift).
- Argumentos fijos: --game_data_root, --kernel.license_mask=1, --license_mask=1 (nombre real en
  este SDK), --vulkan_require_vertex_pipeline_stores_and_atomics=false,
  --vulkan_require_geometry_shader=false, --vulkan_require_fill_mode_non_solid=false.
- Pruebas sin recompilar: líneas "--opcion=valor" en files/args.txt
  (adb shell "echo --opcion=valor > /sdcard/Android/data/com.bbt.recomp/files/args.txt").
  Ojo: una opción con nombre incorrecto se ignora sin avisar; comprobar con grep en sdk/src.
- TouchControlsView: botones (posición = ancho*ax + alto*ox, alto*fy, radio alto*fr),
  IDLE_MS (4000) e IDLE_ALPHA (0.15) para el desvanecimiento; estados padMode, hidden,
  swallow, touchActive.
- useLegacyPackaging true; versionCode actual 9.

## Parches al SDK (sin modificarlo: copias generadas desde android/app/src/main/cpp/CMakeLists.txt)
1. Cargador de Vulkan: bbt_gpu_driver_sistema.cpp reemplaza a libadrenotools
   (SIGILL en Android 17 en linkernsbypass). Solo Vulkan del sistema.
2. vulkan_device.cpp: no rechazar la GPU sin vertexPipelineStoresAndAtomics si la opción está en
   false. command_processor.cpp: bloqueo desactivado ("if (false && ...") en la línea ~940.
3. Descompresión DXT por CPU (bbt_patch_sdk_source_multi sobre vulkan/texture_cache.cpp):
   bbt_cpu_dxt_helpers.inc (decodificador DXT1/3/5, opción --bbt_cpu_dxt, liberación de buffers)
   y bbt_cpu_dxt_load.inc (lee memoria del juego, untiling con GetTiledOffset2D, GpuSwap,
   decodifica, copia con las mismas regiones del runtime). Solo texturas 2D sin escalado ni arrays;
   lo demás sigue por la GPU. SharedMemory::memory() es protegida: se accede con instanciación
   explícita de plantilla (bbt_shared_memory_fn).
   Motivo: el shader de descompresión DXT de Xenos genera una rejilla de puntos en Mali.
   Diagnóstico: RenderDoc mostró la textura de entrada ya rota; forzar el mismo shader en PC
   daba imagen correcta → fallo del controlador Mali con ese shader.

## Problemas resueltos (resumen)
- Linux eliminado de Steam (App ID 238460): se usa la versión de 360.
- Extracción del paquete de 360 con Velocity corrupta: reextraído (1177.92 MB, 0 vacíos).
- XenonRecomp: tablas de switch no detectadas (patrón lbzx+add+mtctr+bctr); exportadas con Ghidra.
- Crash "filesystem_error /data/.local": faltaba HOME en Android.
- Demo en vez de juego completo: opción license_mask sin prefijo en este SDK.
- Progreso aparentemente no guardado: el juego se cerró a la fuerza antes de escribir.
- Manifiesto roto por atributo android:icon duplicado; icono no actualizado: subir versionCode.
- Windows (clang-cl, mainCRTStartup) abandonado a favor de Android.

## Depuración útil
- Logs del runtime: adb pull de files/data/bbt/logs/ y buscar [error], [FATAL], BBT:.
- logcat: adb logcat -d | grep BBT
- Capturas: adb exec-out screencap -p > archivo.png
- RenderDoc (Windows): APK con debuggable true; adb nuevo de platform-tools
  (raíz del SDK en RenderDoc = carpeta que contiene platform-tools).
- Depuración inalámbrica: adb pair IP:PUERTO (código) y adb connect IP:PUERTO.
- Los scripts de Python que insertan código no son idempotentes salvo que comprueben un marcador:
  verificar con grep antes de repetirlos.

## Pendiente / ideas
- Jugar niveles completos y anotar fallos (audio, efectos, cierres, rendimiento al cargar).
- Detección real de cinemáticas (buscar con Ghidra la variable o función del juego).
- Menú de ajustes en la app (desvanecimiento, tamaño de botones, opciones gráficas).
- Si aparecen texturas DXN/DXT5A rotas: ampliar el decodificador por CPU.
- Opcional: renderizador nativo (como NFS Carbon) para depender menos de la emulación de la GPU.

## Rendimiento y calor (v0.30)
- SDLThread estaba al 100%: en Android, SDL_WaitEvent sondea sin descanso cuando el subsistema de
  mandos está activo (SDL_UpdateJoysticks/HIDAPI en bucle). Parche: bbt_sdl_wait.inc sustituye la
  espera por SDL_PollEvent + SDL_Delay(4) en windowed_app_context_sdl.cpp (target buscado con
  bbt_patch_sdk_source_auto). Resultado: ~100 % menos de CPU.
- Pantalla a 60 Hz (preferredDisplayModeId) y presentación FIFO (sin MAILBOX ni IMMEDIATE).
- Avisos de logros nativos de Android (tarjeta propia en GameActivity, sin el diálogo ImGui que
  obligaba al Presenter a descartar fotogramas). Prueba: archivo files/test_logro.
- Descompresión DXT por CPU en paralelo (hasta 6 hilos) para texturas grandes.
- Descartado: superficie a 720 p (el runtime dibuja para el tamaño de la ventana, queda en una
  esquina) y SDL_MAIN_CALLBACK_RATE (sin efecto).
- Perfilador interno: --bbt_profile_seconds=N (muestreo por señales con pila por x29; el teléfono
  bloquea simpleperf). Traducir direcciones con llvm-addr2line sobre
  app/build/intermediates/merged_native_libs/release/.../arm64-v8a.
- Pendiente: Main XThread ~100 % en sub_822F0C18 y sub_822EB330 (recursiva), llamadas desde el
  bucle principal del juego; revisar en Ghidra si es trabajo real o espera activa.

## Situación del juego y controles por contexto (v0.50)
- Aviso de Xbox Live omitido: ventana emergente tipo 2 (campo +20 del objeto; +16 = opción).
  Detectado en el hook de sub_821AE6F8 con lr == 0x821F6A10 (texto 77, objeto en r29). Se replica
  "jugar sin iniciar sesión": método 5 del objeto (sub_821F6388), tipo = 11, sub_8220B958([0x82514E2C]).
  Opción --bbt_skip_live_warning (true por defecto). Queda un destello de la ventana tipo 11.
- Las funciones de dibujo de las ventanas se llaman de forma indirecta (vtable) y NO se pueden
  interceptar con REX_HOOK_RAW; sí las genéricas a las que llaman directamente, mirando ctx.lr.
- Señales (bbt_hooks.cpp, namespace bbt_ctx):
  pausa = sub_821AE160 desde sub_82295E98, objeto en r17 abierto (+24 == 1 y +40 >= 79);
  personalización = sub_821AADA8 desde sub_821F1618 (0x821F1618-0x821F1FE8);
  menú = sub_821AE160 desde sub_821F63F0, otros paneles de sub_821AADA8, diálogos (textos desde
  0x821EA2A4/300/344); lista de opciones = textos desde 0x8225475C y 0x82254894 (salvo pausa cerrándose);
  escenario del teatro = sub_822F01D0 con lr 0x82364608; escena del mundo = lr 0x821C4D2C;
  "salir al menú" = texto 100 en la línea 0x821EA300 (1,5 s de margen tras confirmar).
- nativeGetContext: 6 logos (sin botones), 2 pausa, 3 personalización, 1 menú, 5 título (escenario
  sin menú visto aún), 4 cinemática (escenario sin interfaz), 0 partida (mundo), 1 por defecto.
- Java: márgenes de estabilidad: pausa->partida 150 ms, otras->partida 500 ms, resto 300 ms.
  Cinemáticas con botón "Skip" (Start). Desvanecimiento a los 12 s, opacidad en reposo 0.40.
- Herramientas de diagnóstico: --bbt_ui_diag=true con files/ui_now (etiqueta) y línea de tiempo de
  señales ("BBT señales"); --bbt_profile_seconds=N con files/perf_now (perfilador por muestreo).

## Espera eficiente a la GPU (v0.67)
- sub_822EB330 = una vuelta del bucle con el que el Direct3D del juego espera a que la GPU consuma su
  anillo de órdenes (r3 = estado; [estado] = dispositivo; progreso de la GPU en [[dispositivo + 11024]];
  devuelve 1 = seguir esperando). Sus db16cyc no pausan nada al recompilar: el hilo giraba al 100%.
- Hook: si devuelve 1, dormir hasta que cambie la palabra vigilada (pasos de 50 µs, máx. 1 ms).
  Opción --bbt_ring_wait_sleep (true por defecto).
- Medido en un nivel: Main XThread 99,6% -> 32,3%; GPU Commands 63,6% -> 68,3%.
- Idea de ring_wait.cpp de BattleBlockRecomp-NX (DashX). OJO: varios archivos de ese repositorio
  (ring_wait.cpp, frame_pacing.cpp) usan direcciones de OTRO juego (ninguna existe en BBT, cuya imagen
  acaba en 0x825B0000). Verificar siempre las direcciones contra generated/ antes de reutilizar nada.
- Su renderizador nativo (src/native, ~11 000 líneas, adaptado de nfsmw-nx) sustituye la emulación de
  Xenos implementando IGraphicsSystem, con la misma forma que la interfaz de nuestro SDK: candidato
  para una opción experimental en Android (pendiente).

## Rendimiento: caché de shaders, esperas y puertas de nivel (v0.68-v0.72)
- Caché de shaders (pipeline_cache.cpp, parches en CMakeLists.txt): en Android, abrir con "a+b" deja la
  posición al final, así que la cabecera no se leía, la caché se daba por inválida y se vaciaba en cada
  arranque. Seek a 0 antes de leer (bbt_storage_seek_*.inc) y fflush en cada vuelta del hilo de escritura
  (bbt_storage_flush.inc). Ahora aparece "Created N graphics pipelines from Vulkan storage" al arrancar.
- WAIT_REG_MEM (command_processor.cpp): dormía >= 1 ms. Ahora espera mixta (40 comprobaciones rápidas y
  luego 100 µs; bbt_wait_reg_mem.inc). En este juego solo hay una espera: memoria 1FCA3004 == 0 (zona de
  señales CPU-GPU, junto a la palabra que vigila sub_822EB330).
- Eliminado el REXGPU_DEBUG de WriteRegister ("Write to unknown register"): ~2-3% del hilo de la GPU.
- Medición de fps: hook en la función que llama a VdSwap (con --bbt_ui_diag=true, "BBT fps del juego").
  El juego va a ~60 fps; en las animaciones de las puertas baja a ~30 durante 2-3 s (40-70% más dibujos;
  los fotogramas pasan de 16,7 ms). sub_822F01D0 desde 0x821C4D2C se llama por cada dibujo, no por fotograma.
- --bbt_big_cores (fijar Main XThread y GPU Commands en los núcleos 4-8): sin mejora medible; desactivada.
- Pendiente: quién escribe 1FCA3004 y cómo llega el aviso de la GPU (posible latencia de interrupciones);
  renderizador nativo; límite opcional de 30 fps (localizar el planificador de fotogramas de BBT).

## Turnos CPU-GPU en las puertas de nivel (v0.74)
- Con --bbt_ui_diag: la GPU emulada pasa ~40% del tiempo en WAIT_REG_MEM (~25 esperas por fotograma) y el
  juego espera a la GPU: trabajan por turnos. Las interrupciones de la GPU se ejecutan en el mismo hilo
  (ExecuteInterrupt), sin latencia. Lo que se suma es el tiempo de despertar en cada turno.
- Espera mixta en ambos lados: GPU (bbt_wait_reg_mem.inc) 200 comprobaciones rápidas + 20 µs
  (BBT_WAIT_SPIN, BBT_WAIT_SLEEP_US en env.txt); juego (hook de sub_822EB330) 100 comprobaciones +
  pasos de 20 µs (--bbt_ring_wait_spin, --bbt_ring_wait_step_us).
- Puertas de nivel: mínimo 31 fps -> 44 fps; CPU del hilo de la GPU 68% -> 75%. Con valores más
  agresivos (1000/10 µs, 500/10 µs) no mejora y el hilo de la GPU sube al 91%.

## Controles automáticos, editor, ajustes y logros (v0.76-v0.96)
- Botones del juego: sub_821ACE38 y sub_821ACEA8 responden "¿está pulsado el botón N?" (N en r4).
  1 A, 2 B, 3 abajo, 4 arriba, 5 derecha, 6 izquierda, 7 LB, 71 X, 73 Y. La partida y el hub consultan
  además 13, 14, 17-19, 21-29 y 31 (acciones): BbtConsultasDePartida.
- Situaciones nuevas: 7 editor (botones automáticos), 8 menú principal (joystick y A). Zona del editor:
  desde sus paneles (821F4978, 821F4AC4, 821F55C8, 821CE774, 821CE830, 821CEAB4, 821D4DE0) hasta ver el
  escenario del teatro; dentro, cualquier menú es "editor" y la escena sola no es partida sin acciones.
  Tras el menú principal, la escena sola tampoco es partida hasta que se consulten acciones.
- Botones automáticos (Java, actualizarBotonesMenu): en menús (consultan B) A y B siempre + los extras
  consultados desde que se entró en la pantalla (firma de paneles, BbtFirmaPantalla); en transiciones
  (solo A) se conservan 700 ms los que se veían, y al entrar en "editor" los de la pantalla anterior.
- Fundido de 150 ms al aparecer/desaparecer botones; pausa arriba en el centro en la partida (icono de
  dos barras), abajo en el centro en el título (tres rayas) y en cinemáticas (Skip); gema a su izquierda.
- Pantalla de logros (hook de sub_822D76F8, que llama a XamShowAchievementsUI); logros por jugador
  (achievements/<nombre>/58410A30.toml, parche en kernel_state.cpp); logros del modo en línea (21, 24,
  29, 30) desbloqueados en silencio al superar el título.
- Teclado: XamShowKeyboardUI muestra un diálogo nativo (parche en xam_ui.cpp, bbt_teclado*.inc).
- Ajustes (acceso directo al mantener el icono): nombre del jugador (BBT_USER_NAME, por defecto
  Curved; parche en user_profile.cpp), idioma, saltar aviso de Xbox Live.
- Noticias del menú: texto 931 sustituido por BBT_NEWS_TEXT (traducido, con la versión del APK).
- Audio con OpenSL ES por defecto (AAudio iba lento con auriculares Bluetooth); env.txt para pruebas.

## Hallazgos y cambios v0.97-v1.4

### Situaciones del juego (nativeGetContext)
0 partida (y tienda) · 1 menú · 2 pausa · 3 personalización · 4 cinemática y pantalla de carga (solo
botón de saltar) · 5 título · 6 logos · 7 editor (botones automáticos) · 8 menú principal (joystick y A).

- **Ventanas emergentes** (sub_821F63F0, objeto en r29): el tipo está en +20. 0 = menú principal (pero
  la pausa de "crear nivel" también es tipo 0), 2 = aviso de Xbox Live, 11 = juego completo,
  12 = menú del editor de niveles, 13 = transición. Se guarda en g_popup_tipo.
- **Menú principal (8)**: escenario del teatro + ventana tipo 0, sin paneles (g_panel) ni listas.
  Al reconocerlo: g_desde_menu = true, g_tras_custom = false.
- **Zona del editor** (g_editor): se activa con la ventana tipo 12 o con los paneles propios del editor
  (lr de sub_821AADA8: 821F4978, 821F4AC4, 821F55C8, 821CE774, 821CE830, 821CEAB4, 821D4DE0). Solo se
  borra al pasar por la personalización del personaje (camino obligado para jugar): el escenario del
  teatro y la ventana tipo 0 también aparecen dentro del editor. Dentro de la zona, cualquier menú es 7.
- **Partida**: escena dibujándose (g_mundo). En la zona del editor y justo después del menú principal,
  además hacen falta acciones sostenidas (BbtAccionesSostenidas, 250 ms continuos).
- **Pantalla de carga tras la personalización** (g_tras_custom): situación 4 hasta que haya acciones
  sostenidas; se salta con Start.

### Botones que consulta el juego
- sub_821ACE38 y sub_821ACEA8: "¿está pulsado el botón N?" (N en r4; pulsado si r3 = 0 y el byte de r6
  no es 0). Cada pantalla pregunta solo por los suyos. Se anota la última consulta de cada N
  (bbt_botones::g_consulta); con --bbt_ui_diag, la medición de ui_now añade "BBT botones" y aprende la
  correspondencia con los botones del mando.
- Menús: 1 A, 2 B, 3 abajo, 4 arriba, 5 derecha, 6 izquierda, 7 LB, 71 X, 73 Y.
- Acciones de juego (partida, hub, tienda y al probar un nivel): 13, 14, 17-19, 21-29, 31.
- Construcción en el editor: 15, 16, 35-51. (Ojo: 15 y 16 caen dentro del rango 13-31 que usa
  BbtConsultasDePartida; nativeEnEditor usa la lista exacta de acciones de juego.)
- Botones automáticos (Java, actualizarBotonesMenu, solo en la situación 7): en menús (consultan B),
  A y B siempre + los extras consultados desde el último cambio de pantalla; en transiciones (solo A),
  se conservan 700 ms los que se veían; al entrar en la situación 7, los de la pantalla anterior 700 ms;
  los primeros 400 ms, sin extras (al entrar, el juego consulta casi todos). Ventana de consulta en
  C++: 450 ms. Cambio de pantalla: el más reciente entre "apareció un panel nuevo" (BbtNotaPanel,
  reaparición tras 1,5 s) y "cambió la firma de paneles de forma estable" (250 ms; BbtFirmaPantalla).

### Lanzador y ajustes (MainActivity)
- Lanzador horizontal: fondo (assets/fondo/fondo.jpg, solo en el APK personal), tarjeta con jugador,
  logros (contados en achievements/<nombre>/58410A30.toml), Jugar y Ajustes; dispositivo (Build.SOC_MODEL
  con nombres comerciales) y versión. Acceso directo "Ajustes" en el icono (com.bbt.recomp.AJUSTES).
- Ajustes por secciones, guardados al momento en SharedPreferences "bbt": nombre, idioma (0 = automático,
  1-12 = códigos de la 360), saltar_aviso, controles_opacidad, controles_tamano, controles_desvanecer,
  vibracion_toque, vibracion_toque_nivel, mp_tactil_mando.
- Textos del lanzador en los 12 idiomas (recursos lz_*), en el idioma del juego: el elegido o, en
  automático, el del teléfono (MainActivity.etiquetaIdioma). GameActivity usa el mismo idioma para el
  mensaje de noticias y los consejos (createConfigurationContext).
- Variables de entorno que GameActivity pasa al juego: BBT_USER_NAME (por defecto Curved),
  BBT_NEWS_TEXT, BBT_VIBRATION, BBT_VIBRATION_LEVEL, BBT_MP_TACTIL_MANDO.

### Noticias del menú (texto 931)
- Mensaje = versión del port + un consejo al azar (R.array.consejos, 8 por idioma) + la noticia del
  repositorio (noticias/<idioma>.txt, respaldo en.txt), descargada al abrir el lanzador (3 s máximo).
  Sin red, solo versión + consejo. Separador " - " (la fuente del juego puede no tener otros símbolos).
- El runtime admite hasta 400 caracteres. Para cambiar la noticia: tools/noticia.sh es "..." en "...".

### Vibración
- El juego NO usa vibración (no importa XamInputSetState); nuestro __imp__XamInputSetState queda sin uso.
- Vibración al tocar (TouchControlsView, vibrarNuevos): A clic; X clic medio; B golpe (thud 0,6);
  pausa y gema toque; RT continua 12/255; LT continua 30/255; Y mantenida = explosión (crece 0,75 s,
  hasta 1,35 s, golpe final 190/255). Solo en la partida y la tienda, y al probar niveles en el editor
  (nativeEnEditor: zona del editor sin acciones de juego); en el resto, un clic simple.

### Multijugador local
- __imp__XamInputGetState responde a los jugadores 0-3. Hasta 4 mandos (g_gamepads[4]) en orden de
  conexión; cada uno conserva su hueco si otro se desconecta.
- Normal: jugador N = mando N; el jugador 1 suma teclado y pantalla táctil, que se oculta con un mando
  (reaparece al tocar). Táctil + mandos (mp_tactil_mando): pantalla = jugador 1, siempre visible; mandos
  = jugadores 2-4.
- El jugador 2 puede unirse sin perfil. El juego muestra un aviso de iniciar sesión: aceptarlo vuelve al
  menú principal (cambio de perfil); "jugar sin iniciar sesión" funciona. Pendiente: evitar el aviso.
  El runtime solo tiene el perfil del jugador 1 (XamUserGetSigninState/GetXUID/GetSigninInfo).

### Otros
- Teclado del sistema (XamShowKeyboardUI): diálogo nativo con el estilo de la app (parche en xam_ui.cpp,
  bbt_teclado*.inc; showKeyboard/pollKeyboard en GameActivity).
- Logros por jugador: achievements/<nombre>/58410A30.toml (parche en kernel_state.cpp). Logros del modo
  en línea (21, 24, 29, 30) desbloqueados en silencio al superar el título.
- Caché de shaders del APK: instalarCacheShaders (GameActivity, antes de super.onCreate) la copia si la
  del teléfono no existe o es más pequeña. El juego usa 15 pipelines; la caché completa ocupa ~5 KB.
- APK público: tools/build_publica.sh (aparta fondo, shader_cache e iconos_botones, comprueba el APK y los devuelve).

### Pendiente
1. Evitar el aviso de iniciar sesión del jugador 2.
2. Editor de posiciones de los botones táctiles.
3. (Descartado) Destello de la ventana de juego completo (tipo 11) tras omitir el aviso de Xbox Live:
   pasar al tipo 13 deja la pantalla en negro, y no dibujar la ventana 11 produce un parpadeo peor.
   Se deja como está (medio segundo de texto).
4. Compatibilidad con Snapdragon (Adreno 615: pantalla negra; falta el registro).
5. Rendimiento: límite de 30 fps, caída en las puertas de nivel, renderizador nativo de BBT-NX.
6. Multijugador en línea.

### Sonidos del juego y vibración por evento (v1.6)
- Tabla de nombres: 824F88B0-824F8D7C (308 punteros a "Sounds\\<nombre>", sin extensión; los archivos son .xma2).
- Tabla de descriptores: 824F8D80, entradas de 16 bytes {número, ?, variable del sonido cargado, puntero a su
  entrada en la tabla de nombres}.
- sub_82206620(f1 = volumen, r3 = sistema de sonido, r4 = número) reproduce un sonido (encontrada desde
  Function_821FBAE8 y con el script BuscarReferenciaRango.java). BbtNombreSonido traduce número -> nombre.
- Con --bbt_ui_diag se registra cada sonido ("BBT sonido: ..."). BbtVibrarSonido clasifica por prefijo del nombre
  y llama a GameActivity.vibrarEvento(tipo, volumen): 1 morir, 2 golpe recibido, 3 explosión, 4 aterrizar,
  5 recoger, 6 explotar con Y (sfx_suicidepop), 7 terminar el nivel, 8 barras (sfx_monkeybars_squeaky).
- Ghidra en PowerPC: las direcciones se construyen con lis + addi/subi/ori; si la mitad baja pasa de 0x7FFF, Ghidra
  muestra subi. Scripts en C:\Users\Diego\ghidra_scripts (BuscarTipo2, BuscarReferencia, BuscarReferenciaRango,
  VerTabla).
- Vibración en el mando: GameActivity.vibrarMandos (vibrador de cada InputDevice de tipo mando) y, además,
  SDL_RumbleGamepad (BbtRumbleEvento). El mando de Stadia no expone vibrador en Android (ni por Bluetooth
  ni por USB), así que no vibra; con mandos que Android hace vibrar (PS4/PS5, Xbox recientes) debería funcionar.
  Eventos 9-13: impulso, aleteo, punto de control, roca y teletransporte.

### Renderizador nativo (rama renderizador-nativo)
- Adaptado de BattleBlockRecomp-NX (GPL-3.0) en src/native_nx: NativeGraphicsSystem sustituye la emulación de
  la GPU (sin EDRAM). Se conecta en BbtApp::OnPreSetup si nx_renderer == "native" (por defecto "xenos").
- Parches del runtime en patches/sdk-nativo (tools/sdk_nativo.sh aplicar|estado): funciones de Vulkan,
  timestampPeriod, observador de vértices del intérprete, gpu_implicit_lod_sampling (desactivado). Todos añaden
  cosas: la rama principal compila igual con ellos. ring_progress y g_host_presents, propios (src/native_nx/compat).
- Quitado: shaders precompilados para la Switch (UseEmbeddedReplacement) y el camino rápido de texturas
  (textures_plain/level0), que dependían del runtime de TheSimpsonsGameRecomp.
- Android: texturas DXT descomprimidas en la CPU (kDXT1ToRGBA8...); texturas nuevas de menos de 2 MB subidas en
  el momento (bbt_nx_stream_min_kb), si no parpadeaban; plugin rexgpu-xenos con símbolos visibles en esta rama.
- Resultado en Pixel 8 Pro: 60 fps en las puertas de nivel (antes 31-44), ~5-7 ms de CPU por fotograma.
- Ajustes > Pantalla > Renderizador (emulado o nativo, a 60 fps con nx_min_frame_vblanks=1). Su caché de
  pipelines va en assets/shader_cache/driver del APK personal.
- Lanzador: horizontal desde el manifiesto y giro instantáneo (ROTATION_ANIMATION_JUMPCUT); el retraso al abrir
  desde una pantalla de inicio vertical es el giro del sistema. Pendiente: pantalla de carga que lo cubra.
- GPU sin dynamic rendering (Adreno 6xx: el renderizador no arrancaba y mostraba el color de prueba): render
  passes clásicos (GetRenderPassClasico/GetFramebufferClasico, LOAD/STORE, layout GENERAL) en BeginPass,
  EndPass y la creación de pipelines. Automático si la GPU no lo admite; --bbt_nx_render_pass=true lo fuerza
  (probado en el Pixel). Pendiente de probar en un Snapdragon 7 Gen 1 / 695.
- GameActivity elimina los argumentos repetidos (ajustes + args.txt), quedándose con el último: el runtime
  rechazaba los repetidos y no aplicaba ninguno.

### Compilar con el renderizador nativo (rama principal desde la fusión)
- La rama principal incluye src/native_nx. Antes de compilar en otra máquina (o tras reinstalar el runtime):
  tools/sdk_nativo.sh aplicar   (tools/sdk_nativo.sh estado para comprobarlo). Los parches solo añaden cosas.
- El renderizador nativo es el predeterminado; el emulado queda como salida de emergencia con el archivo
  files/renderizador_emulado.txt.
- Iconos de la partida (siluetas propias): assets/iconos_botones, fuera del repositorio y del APK público
  (build_publica.sh los aparta como el fondo). Los iconos de menús y editor (ic_bbt_*.xml) van en todas las versiones.

### Pendientes (5 de diciembre de 2026)
1. ~~Stick derecho invisible también al editar un nivel (gira los objetos): que no choque con los botones del editor
   y ajustar la sensibilidad para girar.~~ Hecho y probado en el teléfono (ver «Stick derecho al editar un nivel»).
2. Desfase del audio en un Snapdragon 8 Elite: comprobar si es la frecuencia de la pantalla (120 Hz o más) o el
   búfer de audio, con el comando de diagnóstico (audio_<modelo>.txt).
3. Revisar la guía de controles con la disposición actual (textos junto a cada botón).
4. Pantalla de carga antes del lanzador (cubre el giro de pantalla del sistema).
5. Probar el renderizador nativo en un Snapdragon 7 Gen 1 / 695 (render passes clásicos).

### Stick derecho al editar un nivel (giro de objetos)
- Editando un nivel (situación 0 + nativeEnEditor) el arrastre del lado derecho ya llegaba al juego, pero como la
  cámara: analógico y multiplicado por camara_sensibilidad (al 50% no llega a fondo), y empezaba en cualquier hueco
  de la mitad derecha, también en el centro del rombo A/B/X/Y y entre botones (zonas sin botón a menos de 1,3 radios).
- Ahora (TouchControlsView, editandoConGiro/cercaDeBoton/moverGiro), solo al editar (al probar el nivel, cámara normal):
  - No empieza a menos de 2 radios de un botón visible (GIRO_MARGEN). Queda ~73% de la mitad derecha (Pixel 8 Pro).
  - Stick a fondo en 4 direcciones al recorrer 0,35 radios del joystick (GIRO_UMBRAL, ~75 px en el Pixel), sin
    camara_sensibilidad. Vuelve al centro por debajo del 60% (GIRO_SOLTAR); una dirección nueva, también al invertir
    de golpe, necesita el recorrido completo. Histéresis de eje 1,5 (GIRO_CAMBIO_EJE): un arrastre torcido no salta.
  - La base sigue al dedo a 0,6 radios (GIRO_SEGUIR): tras un arrastre largo basta retroceder ~85 px para volver a girar.
  - Toque de vibración (PRIMITIVE_TICK) en cada giro, si está activada la vibración al tocar.
  - Se suelta al pasar a una situación sin cámara (p. ej. abrir un menú del editor con RT mientras se gira).
- Por probar: si el juego gira con cada golpe (pasar por el centro) o apunta según la dirección mantenida, y si el
  umbral resulta corto o largo. Los valores son constantes GIRO_* al principio de la sección.

### Playlists del editor: formato, importar y exportar desde el lanzador
- El runtime guarda el contenido como carpetas: files/data/bbt/B13EBABEBABEBABE/58410A30/ (perfil fijo del runtime y juego).
  Una playlist son dos piezas:
  - 00000001/L_<nombre>/ con #PlaylistInfo# (504 bytes: 0x08 perfil que la creó, u64 BE; 0x10 número de niveles, u32 BE;
    desde 0x14 un hueco de 32 bytes por nivel con su nombre en UTF-16 BE, hasta 15) y un archivo por nivel, sin extensión,
    con el nombre que figura en el índice (por eso renombrar el archivo rompe la playlist).
  - Headers/00000001/L_<nombre>.header: XCONTENT_AGGREGATE_DATA del runtime (0x148 bytes, BE): 0x00 dispositivo (1),
    0x04 tipo (1), 0x08 nombre visible (UTF-16), 0x108 carpeta (42 bytes), 0x138 perfil (0), 0x140 juego. El juego lista
    las playlists leyendo estas cabeceras (content_manager.cpp, ListContent); sin ella el runtime usa el nombre de la
    carpeta. El juego llama a la carpeta "L_" + nombre visible.
- Nivel: 16 bytes de cabecera (byte 1 ancho, byte 2 alto; el resto, ajustes del nivel aún sin identificar) + ancho*alto
  bytes de mapa, un byte por casilla fila a fila (00 vacío, 07/08 bloques del borde). Los del editor son de 30x20 (616 bytes).
- En el log del runtime, "[guardado]" registra cada listado, apertura y cierre de playlists (raíz "playlists").
- Lanzador, Ajustes > Datos (Playlists.java, sin Android; MainActivity solo pone la interfaz):
  - Exportar: "Todas" o una; zip en Descargas/BBT/playlists con L_<nombre>/ (índice y niveles) y L_<nombre>.header.
  - Importar: cada #PlaylistInfo# del zip es una playlist (sirve un zip exportado, una copia de seguridad del lanzador o
    los archivos sueltos de una playlist extraída de una 360; sin cabecera, el nombre sale de la carpeta o del zip).
    Se valida índice y niveles; se instala sin pisar nada ("Nombre 2" si ya existe, sin distinguir mayúsculas), con
    cabecera nueva (dispositivo y tipo copiados de una cabecera del juego, si hay) y el perfil del índice cambiado a
    B13EBABEBABEBABE. Nombres: sin / \ : * ? " < > |, hasta 20 letras y 38 bytes (la carpeta cabe en 42).
- Fallo del runtime (corregido en CMakeLists.txt): una carpeta de playlist SIN cabecera hacía que ListContent repitiera los
  datos de la entrada anterior (XSUCCEEDED da por buena X_ERROR_FILE_NOT_FOUND). El juego la mostraba como un duplicado de
  otra y, al borrar el duplicado, borró la original (así se perdieron Hola y my_playlist al copiar L_Hola a L_Prueba a mano;
  recuperadas: Hola desde L_Prueba con una cabecera nueva y my_playlist desde la copia de seguridad).

### Caras personalizadas, fase 1: volcado de texturas (renderizador nativo)
- La versión de 360 no tiene la función UserFaces de Steam (PNG de 128x128 en GameData/UserFaces): ni en GameData ni en
  el ejecutable hay cadenas "UserFaces" o "Remote User Faces" (Ghidra: solo diálogos y "kFaceStates").
- Plan: reemplazo de texturas en el renderizador nativo. Fase 1: --bbt_volcar_texturas=true (args.txt) guarda cada textura
  distinta como PNG en files/texturas/<hash>_<ancho>x<alto>_f<formato>.png, una vez (BbtVolcarTextura al final de
  RunUntile, native_textures.cpp; PNG sin dependencias en bbt_png.h). Solo DXT1/3/5 y 8888 desde 16x16.
- El hash es XXH3 de los píxeles RGBA del nivel 0: el mismo en todas las sesiones. El content_hash de la caché no sirve
  para esto porque parte de la clave del fetch constant (incluye la dirección de la textura).
- Los 8888 se vuelcan con los bytes tal cual: si el juego usa otro orden de canales (swizzle), los colores pueden salir
  cambiados en el PNG; sirve igual para identificarlas.
- Fase 2, reemplazo (bbt_reemplazar_texturas, activo por defecto; sin archivos no hace nada): al arrancar se leen los PNG de
  files/texturas_reemplazo cuyo nombre empieza por el hash de 16 cifras (mayúsculas o minúsculas, con cualquier sufijo:
  sirve copiar el PNG volcado y editarlo). Al subir una textura con ese hash se sustituye el nivel 0 y se regeneran los
  mipmaps (media 2x2). Por ahora el PNG debe medir lo mismo que la original (si no, aviso en el log y no se usa); solo
  texturas de una capa. PNG leídos con stb_image 2.34 (src/native_nx/stb_image.h, commit 6b5799b de nothings/stb).
- Cabezas (medido con el volcado): texturas sueltas de 64x64 en DXT5 (f20). Formas base (cuadrada 6C6418AF3268ADEB,
  triángulo 50C8AE596BA9A037, círculo 238D7207A0425DE9, rectangular DCE81195BEE6543A), caras que se dibujan encima
  (EF4B3949A86CF1A5 y E57DD9A756FA2974 en la cuadrada), cabezas completas (43B03526616B6665) y especiales (EB13EB71CA215674).

### Cabezas personalizadas en el lanzador (catálogo leído del juego)
- Ajustes > Jugador > Cabezas personalizadas abre mostrarCabezas (MainActivity). La lista no sale del volcado sino de
  GameData/AnimFiles/LittleGuyAnims.baf, leído por Cabezas.java en otro hilo (unos 120 ms en PC; se guarda en memoria
  para la sesión). Cada imagen lleva el mismo hash que le da el renderizador nativo (Xxh3.java = XXH3_64bits, probado
  contra xxhash; decodificación DXT igual que native_textures.cpp, probada contra el volcado: 65 de 65 coinciden).
- Formato .baf: 4 bytes de tamaño + zlib. Cabecera big-endian: u16 imágenes, u16 sprites, u16 clips, u32 tabla de
  imágenes (0x38 c/u: id en +4; ancho, alto, tamaño y desplazamiento en +0x20; DXT de 360 tiled y 8in16), u32 tabla de
  sprites (12 c/u: u16 id, u16 cuadros, u32 capas, u32 puntero), u32 tabla de clips (u32 id + nombre de 64 bytes).
  Cada capa: u16 cuadro, u16 cambios, u32 puntero a cambios de 0x24 bytes (u16 cuadro, u16 símbolo, flags, color,
  matriz). Símbolo 0 = capa vacía desde ese cuadro.
- Cabeza del prisionero = kHeadClip: capa 1, cuadros 0-3 = formas (círculo, triángulo, cuadrado, cilindro); capa 3 = el
  clip de caras de esa forma (kSphereFaceClip, kTriFaceClip, kBlockFaceClip, kCylinderFaceClip, 64 caras = 64 cuadros);
  cuadro 4 = kSpecialFaceClip (64 especiales, que pueden llevar una forma debajo); 5 = enemigos; capa 8 = corona.
- Solo se ofrecen las cabezas de una sola imagen fija (sin contar la forma de debajo): 4 formas, 32 círculo, 32
  triángulo, 40 cuadrado, 30 cilindro y 22 especiales. Las de varias capas o con animación (pulpo, nariz, cerebro,
  sirena...) se dejan fuera. No hay forma fiable de distinguir "cara/decal" de "cabeza completa" (la parte opaca va del
  0 al 110 % de la forma sin un corte claro): la pantalla lo avisa en el texto de ayuda.
- Al tocar una: "Poner mi imagen" (recorte central, escalado al tamaño de la original y guardado como
  files/texturas_reemplazo/<HASH>_personalizada.png) o "Volver a la original". Se ven en la siguiente partida, solo
  con el renderizador nativo.
- Pendiente: mostrar solo las desbloqueadas (buscar en el guardado cómo apunta el juego la forma y el número de cara).

### Generar playlists para el editor (Datos > Generar playlist)
- Generador.java (sin Android) arma 15 niveles y los instala con Playlists.importar (como un zip importado). Lee los
  niveles oficiales de un jugador de la carpeta del juego (GameData/Playlists/Campaign1-8 y ChallengeSolo): la APK no
  lleva niveles del juego. Se hizo y probó antes en Python (bbt_editor.py); la versión Java da las mismas piezas y el
  mismo resultado del recorrido.
- Formato de nivel: 16 bytes de cabecera (1 ancho, 2 alto, 4 estilo de bloques; el resto, cielo/fondo/colores, sin
  descifrar) + cuadrícula fila a fila de arriba abajo. Códigos de bloque: tabla de
  joshuabragg.github.io/Battle-Block-Theater-Level-Editor. Meta: 06 (funciona con fresas). #PlaylistInfo#: 0-7 a cero.
- Adaptación al editor: gema -> fresa, gato con gema -> con fresa, bloques con gema -> con fresa; se quitan el estambre,
  lo de la historia (puertas especiales, tienda, final, entrada secreta, sombrero dorado...), la "T" azul, las mochilas
  y los carteles salvo flechas y rayo (comprobado en el menú del editor). Espejo con los pares izquierda/derecha.
- Modos: Remix (oficiales completos, la mitad en espejo: los más divertidos), Piezas fácil/normal/difícil (trozos de
  4-10 x 3-8 que se pueden cruzar, colocados en fila: salen niveles lineales) y Aleatoria simple.
- Recorrido de un jugador (medido en el juego): 1 bloque de alto, sube 3, cruza fosos de 5, el agua mata, la nube se
  atraviesa desde abajo y aguanta encima, la lava rebota 6 arriba y 7 de lado. Se usa con 1 de margen salvo la subida.
- Pendiente: niveles de piezas en vertical/zigzag o con salas grandes; ver si el teatro de la comunidad puede listar
  playlists locales.

### Teatro de la comunidad (en investigación)
- Al entrar (arena > co-op/versus > Community Theater, o los niveles de aventura de otros) el juego comprueba la
  sesión antes de llamar a nada de red y muestra su aviso (textos 720/721 y 726/727, "You must sign in to Xbox LIVE
  to access user-created content"). El SDK responde siempre sesión local (signin_state() = 1) y niega todos los
  privilegios (XamUserCheckPrivilege -> 0).
- Experimento: con el archivo files/simular_live, GameActivity pone BBT_SIMULAR_LIVE=1 y el runtime responde estado 2
  (Live) y concede los privilegios, registrando cuáles pide el juego (parche de xam_user.cpp en CMakeLists.txt con
  bbt_live_decl.inc; el runtime es librexruntime.so y no puede llamar a libmain). Sin el archivo no cambia nada. Siguiente paso: ver en el log
  qué pide el juego al pasar la comprobación y si se le puede responder con playlists locales.
- Resultado: con Live simulado el teatro funciona y "Playlists I created" carga y juega las playlists del
  jugador como niveles normales (sin el modo de prueba del editor). Las demás opciones piden datos a los
  servidores de Behemoth y no funcionan. Queda como interruptor en Datos ("Teatro de la comunidad", clave
  teatro_live); el archivo files/simular_live sigue valiendo para pruebas.
- Espera de ~19 s al entrar al teatro (y al volver): es del propio juego. Descartado: red (DNS, sockets,
  estado de conexión, cable: no se llama a nada), llamadas al sistema (contadas todas: las mismas que en el
  menú), XMsg (se completan al momento), contadores en memoria de 0x40000000 a 0x90000000 (fotogramas,
  ms, segundos, cuentas atrás) y horas de 64 bits guardadas al entrar. Los textos del menú se piden desde el
  dibujo genérico de la interfaz (821A2A70 < 822D85F0), así que la pila no lleva al temporizador. Sin
  resolver; si se retoma: hora de 32 bits guardada o temporizador fuera de ese rango de memoria.

## Cambios del 13 de diciembre de 2026

### Cabezas especiales por temporada y semanales (src/bbt_hooks.cpp, namespace bbt_cabezas_especiales)
- Máscara de 64 bits de las cabezas especiales de cada jugador: `registro + 520`, con
  `registro = mgr + [mgr+11128]*5544 + slot*1384` y `slot = [mgr+11152+jugador]`. Tras escribirla hay que marcar el
  registro como modificado (`registro+12 |= 0x80`) para que el juego lo guarde. Bit n = fotograma n de
  `kSpecialFaceClip` (LittleGuyAnims.baf). El juego reparte por su cuenta los bits 0-12.
- Animación de desbloqueo del propio juego: `sub_821A1DD0([0x82514E38], jugador, bit, r6 título, r7 texto)`; títulos y
  textos en el idioma del lanzador (GameActivity pone BBT_CABEZA_TITULO/NAVIDAD/SEMANA/SANVALENTIN/PASCUA/HALLOWEEN/
  GRACIAS desde las cadenas lz_cabeza_*).
- Se otorgan en el hook de `sub_821A8478` (procesa a los jugadores recién conectados; pendientes en mgr+11132+i).
  Ojo: `sub_821A9678` y `sub_821A97F8` trabajan con otra máscara de 13 bits en +528; no son de cabezas.
- Temporadas: Navidad 17, 18 (10 dic - 6 ene); San Valentín 20, 21 (10-18 feb); Pascua 62 (Ramos a Pascua);
  Halloween 40, 52 (15 oct - 5 nov); Acción de Gracias 16 (lunes a domingo de la semana del 4.º jueves de noviembre).
  Rotación semanal: 2 cabezas por semana de los bits 13-63 sin los de temporada, semanas desde 1970 que empiezan en
  lunes, calculadas con la **fecha local** (BBT_SEMANA_LOCAL; antes con UTC, y en UTC-5 cambiaba el domingo 19:00).
- Son permanentes (van al progreso). Diagnóstico: BBT_CABEZA_BIT=n en env.txt otorga solo ese bit (usar un perfil de
  prueba).

### Logos del inicio (BBT_LOGOS3 y BBT_LOGOS_NEGRO)
- Secuencia: constructor `sub_821FFA20`, vtable 0x820CD73C ([1] actualizar `sub_822001A8`, [2] dibujar
  `sub_821FFDA8`). Campos: +28 tiempo acumulado, +32 estado (0 Xbox LIVE Arcade o ESRB según la región, 1 Microsoft,
  2-4 The Behemoth, 5 fin), +36 logo de Microsoft, +40 el otro, +44 animación de The Behemoth, +48 su sonido.
- Cada logo se crea con `sub_821C22E8` (r5 = ruta de la textura `game:\GameData\Textures\*_Logo.xpr`, f1/f2 = ancho
  y alto, NO tiempos). No crearlo cierra el juego: la secuencia usa el objeto después.
- Para saltar un logo basta con poner +28 muy alto antes de actualizar: el juego avanza solo. El estado 1 además
  espera a que carguen los recursos de The Behemoth, así que saltar el de Microsoft no ahorra tiempo (aparece una
  pantalla de carga). Por defecto: se salta Xbox LIVE Arcade y Microsoft no se dibuja (negro). BBT_LOGOS en env.txt:
  `ms` (se ve Microsoft), `ninguno` (se salta también, con la carga visible), `todos` (original).

### Importar la copia del juego (MainActivity, Stfs.java)
- El lanzador importa el paquete original de Xbox 360 (STFS: tablas de hash y bloques) sin extraerlo antes. Comprueba
  el título y el SHA-256 de default.xex
  (87a7c33f5c039dc24796173e22d9ff0d16c5e3663b73f77cdc81fb020250979f). Prioridad de la carpeta del juego: importada,
  luego /sdcard/BBT. Probado con la copia real: 1966 entradas, 1177 MB en 9,4 s, idéntica a la extraída a mano.

### Importar progreso y logros de un perfil de Xbox 360 (Gpd.java)
- Se lee el GPD del juego dentro del perfil (formato XDBF). El progreso está en los ajustes 0x63E83FFF (1000 bytes) y
  0x63E83FFE (412 bytes), cifrado con el **XUID offline** del perfil (el "Display Name" de la cabecera, en 0x411, p. ej.
  E00009A452DEAD39; si no, el nombre del archivo). Se escribe el progreso y se anota ese XUID en
  `xuid_progreso/<perfil>.txt` para que el parche 0004 lo descifre y lo vuelva a cifrar con el del dispositivo.
- Los logros se importan a `achievements/<perfil>/58410A30.toml` (`[unlocked.<id>]` con `filetime`), reemplazando los
  que hubiera (BBT_LOGROS_REEMPLAZAR). Importar una copia del port también reemplaza los logros.
- Permisos: los archivos creados con adb dentro de /sdcard/Android/data no tienen escritura de grupo y la app recibe
  EACCES ("Something went wrong" al importar). Arreglo: `chmod -R a+rwX` sobre la carpeta. El dueño siempre sale como
  `shell`: no significa nada (no borrar por dueño).

### Lanzador
- Título "BattleBlock Theater" y subtítulo "Android Recomp" (12 idiomas). Botón dorado para importar el juego.
- Mods que necesita el lanzador (pantalla_ancha_fondos, "Mochila propia"): en gris, al final, sin desactivar ni borrar
  (Mods.delLanzador).
- Controles táctiles v2 (BBT_CONTROLES_V2): palanca blanca al 60 %, cruceta redondeada con círculo central y el brazo
  pulsado como los botones; zona de toque de la cruceta 1,5 veces su tamaño y del joystick 2 veces (antes casi toda la
  mitad izquierda).

### Mods con Lua (src/bbt_lua.h/.cpp, third_party/lua)
- Lua 5.4.7 incluido como biblioteca estática `bbt_lua_core` (todo third_party/lua menos lua.c, luac.c, onelua.c y
  ltests.c; LUA_USE_POSIX). Un estado por mod con scripts/main.lua, sin io ni os, require limitado a scripts/.
- Se cargan en BbtCreditoPort (hook de `sub_821AE0C8`, primer texto que dibuja el juego), después de parches.json.
- Eventos: `inicio`; `jugador_conectado` (hook de sub_821A8478); `sonido` (hook de sub_82206620); `boton` (en
  `__imp__XamInputGetState`, solo los cambios y solo si algún script lo escucha); `situacion` (desde nativeGetContext,
  cuando lleva 250 ms estable, porque la situación calculada parpadea).
- Ajustes por mod: `"ajustes"` en mod.json, ventana ⚙ en el lanzador, valores en files/mods_ajustes/<mod>.txt.
- Documentación completa para hacer mods: docs/MODS_LUA.md.
- Mods de PC: los .pak de PC (PKTB, cifrados; Unbound, Hatty) no son compatibles ni se descifran. Hatty no existe
  como gráfico en la versión de Xbox (solo en los vídeos). Su contenido habría que rehacerlo en formato de Xbox.

### Depuración
- Logs con fecha de 2027 (de pruebas cambiando la fecha) rompen `ls -t`: buscar con
  `grep -l '<texto>' $L/*.log` o apartarlos (`grep -l '^\[2027' $L/*.log | xargs -r mv -t $L/futuro/`).
- Para encontrar dónde usa el juego un dato: buscar el texto en la memoria con un mod Lua (bbt.leer_u8 sobre
  0x82000000-0x825B0000) y después el par `lis`/`addi` en generated/default/*.cpp (así se encontraron los logos).

### Pendiente
1. Pausa en el hub de capítulos: a veces aparecen un instante los botones de pausa y vuelven los de partida sin que
   el juego se pause. Diagnosticar con `--bbt_ui_diag=true` en args.txt y un mod Lua registrando botones y situaciones.
2. Lua: hooks sobre funciones del juego (bbt.antes/bbt.despues con lista permitida), eventos de entrar/salir de nivel,
   pasar las cabezas de temporada a un script.
3. Mods de contenido al estilo de PC (capítulo nuevo con su puerta, más colores), idealmente con modders de PC.
4. Mostrar en el lanzador solo las cabezas desbloqueadas.

### Ideas de otros ports para Android (Halo 3, dic 2026)
- summers-aaron/halo-3: precompila shaders en un proceso aparte (:prewarm) por bloques de 128 pipelines, con 2 hilos
  como máximo y recreando el VkDevice cada 256, para que el driver de Adreno 740 libere memoria entre bloques; el
  VkPipelineCache se conserva en disco. nayrDEV/halo-3-recomp: lista de pipelines usadas que se reconstruye en segundo
  plano al arrancar. Jauidev/halo3recomp: shaders que faltan traducidos en segundo plano.
- Para BBT apenas aplica: son 15 pipelines (~5 KB de caché), no miles; la pantalla negra en Adreno no es por memoria.
  Revisarlo si el renderizador nativo llega a usar muchas más pipelines.

### Lanzador v2 y textos del juego (13 dic 2026, noche)
- Pantalla de inicio nueva (BBT_LANZADOR_V2 a V2F): portada a la izquierda con la imagen del APK personal
  (assets/fondo/portada.jpg o .png; si no, fondo.jpg; el público no trae ninguna y muestra el sombrero), a todo el ancho
  con su proporción y un degradado suave que acaba opaco detrás de "Listo para iniciar" y Jugar; a la derecha, centradas,
  Logros (número, barra y fecha del último), Noticias (2 líneas) y Tu teatro (copia del juego, mods activos del jugador
  y temporada de cabezas, con las mismas fechas que bbt_cabezas_especiales); abajo aviso legal, versión, Ajustes y Salir.
  "Última partida" = la última vez que se pulsó Jugar (preferencia ultima_partida). Respaldo del anterior: etiqueta
  local lanzador-v1.
- Textos del juego (BBT_TEXTO_LANZADOR): 8 "Exit Game" -> "Volver al lanzador" y 177 "Exiting to the Xbox Dashboard"
  -> "Volviendo al lanzador", en el idioma del lanzador (BBT_TEXTO_SALIR / BBT_TEXTO_SALIENDO). BbtTextoGuest(variable,
  base) sirve para sustituir cualquier otro texto: el número sale con --bbt_ui_diag ("BBT texto <n> en <dir>: ...").
- LAN siempre activada (BBT_LAN_FIJA): sin el interruptor "LAN multiplayer"; quedan VPN e IP. El aviso de Xbox Live se
  salta siempre. Versiones: tools/subir_version.sh [parche|menor|mayor].
