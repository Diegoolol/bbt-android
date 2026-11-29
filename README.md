# BattleBlock Theater — port Android (recompilación estática)

Port personal de la versión de Xbox 360 a Android ARM64, con ReXGlue (base: nfsmw-android).
No incluye archivos del juego ni código generado a partir de él.

## Estructura
- `bbt_manifest.toml`, `bbt_analysis.toml`: configuración de la recompilación.
- `src/`: app, hooks (hilo de estadísticas, entrada, mando virtual táctil).
- `android/`: app Android (lanzador, SDL, controles táctiles), parches del SDK
  (Vulkan en Mali, cargador sin libadrenotools, descompresión DXT por CPU).

## Requisitos
- `../nfsmw-android` en la revisión `a7e6e4c3ca71064d0eea56d91fcc8aaf63418fc7`,
  con `tools/fetch_thirdparty.py` modificado para omitir archivos faltantes de MoltenVK.
- Android SDK, NDK 28.2.13676358, CMake 3.30.5, JDK 17.
- Copia propia del juego (Xbox 360): `default.xex` y `GameData`.

## Compilar
1. `rexglue codegen bbt_manifest.toml` (rexglue de nfsmw-android: `sdk/out/linux-amd64/rexglue`).
2. `cd android && ./gradlew assembleRelease`.
3. En el teléfono, copiar el juego a `Almacenamiento interno/BBT/`.
