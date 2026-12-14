# BBT para Android

Port no oficial de **BattleBlock Theater** (Xbox 360) a Android, mediante **recompilación estática**:
el código PowerPC del juego se traduce a C++ y se compila para ARM64. El sistema de la consola lo
reimplementa el runtime de ReXGlue, la GPU Xenos se emula sobre Vulkan y el audio XMA se decodifica
por software.

Port creado por **Curved**.

> **Aviso legal**
>
> - Proyecto **no oficial**, sin relación con **The Behemoth** ni con **Microsoft**.
>   *BattleBlock Theater* y todas sus marcas, archivos, gráficos, sonidos e ilustraciones son propiedad
>   de sus respectivos dueños.
> - Este repositorio **no contiene ningún archivo del juego**, ni código recompilado a partir de él.
>   Para usarlo necesitas **tu propia copia legal** del juego de Xbox 360.
> - El APK de *Releases* es el port ya compilado: incluye el código del juego traducido a ARM64, pero **ningún
>   archivo del juego** (ni el ejecutable original, ni texturas, sonidos, niveles o vídeos). No arranca sin tu
>   propia copia, que se importa desde el lanzador. También puedes compilarlo tú (ver abajo).
> - Si los titulares de los derechos lo piden, los APK se retirarán de inmediato.

## Características

- Juego completo jugable, a 60 Hz con sincronización vertical.
- **Controles táctiles según la situación**: el juego detecta si estás en un menú, en la pausa, en la
  partida, en la personalización o en una cinemática, y muestra solo los botones necesarios (con botón
  *Skip* en las cinemáticas). Se desvanecen tras unos segundos sin tocar la pantalla.
- **Mandos** físicos (Bluetooth o USB): al usarlos, los controles táctiles se ocultan solos.
- **Avisos de logros** propios, con su nombre y puntuación.
- El aviso de "no conectado a Xbox LIVE" al empezar una partida local se omite automáticamente, y el logo de
  Xbox LIVE Arcade del inicio se salta (el de Microsoft queda en negro mientras carga).
- **Idioma automático** según el idioma del teléfono, también en el lanzador (12 idiomas).
- Audio con OpenSL ES, para que funcione a velocidad normal también con auriculares Bluetooth.
- **Renderizador nativo** por defecto, a 60 fps, y **pantalla ancha** experimental con fondos ampliados.
- **Partidas en red local (LAN)**, también por internet con una VPN (Tailscale, ZeroTier).
- **Importar** desde el lanzador: la copia del juego directamente desde el paquete original de Xbox 360 (STFS, con
  comprobación del ejecutable), y el progreso y los logros de un perfil de Xbox 360.
- **Cabezas especiales por temporada** (Navidad, San Valentín, Pascua, Halloween, Acción de Gracias) y dos más cada
  semana, con la animación de desbloqueo del propio juego.
- **Mods**: archivos y texturas por capas, valores en memoria y **scripts Lua** con eventos y ajustes propios
  (ver [`docs/MODS_LUA.md`](docs/MODS_LUA.md)).

## Compatibilidad

| GPU | Estado |
|---|---|
| ARM Mali (probado en Google Pixel 8 Pro, Mali-G715) | Funciona |
| Qualcomm Adreno (Snapdragon) | En pruebas: en algunos modelos la imagen sale en negro |

## Requisitos

- Una copia legal de BattleBlock Theater para Xbox 360: `default.xex` y la carpeta `GameData`.
- Linux (o WSL en Windows), JDK 17, Android SDK (plataforma 35), NDK 28.2 y CMake 3.30.
- [ReXGlue SDK](https://github.com/rexglue/rexglue-sdk) para generar el código recompilado.
- [nfsmw-android](https://github.com/codepdbh/nfsmw-android) (revisión `a7e6e4c`) con el parche
  `docs/nfsmw-android.patch` aplicado.

## Compilación (resumen)

1. Extrae tu copia del juego y genera el código recompilado con `rexglue codegen` a partir de tu
   `default.xex`. El resultado se guarda en `generated/default/`, que **no** se sube al repositorio.
2. Clona nfsmw-android junto a este repositorio y aplica el parche de `docs/`.
3. Compila el APK desde `android/` con `./gradlew assembleRelease`.
4. Instala el APK y, en el lanzador, importa el paquete original del juego (o copia `default.xex` y `GameData` a
   `/sdcard/BBT/`).

Los detalles, los parches al SDK, las funciones del juego interceptadas y las herramientas de
diagnóstico están documentados en [`docs/NOTAS_PROYECTO.md`](docs/NOTAS_PROYECTO.md).

## Opciones para pruebas

Sin necesidad de recompilar, en la carpeta de la app (`Android/data/com.bbt.recomp/files/`):

- `args.txt`: opciones del runtime, una por línea (por ejemplo, `--bbt_skip_live_warning=false`).
- `env.txt`: variables de entorno, una por línea (por ejemplo, `SDL_AUDIO_DRIVER=aaudio`, o `BBT_LOGOS=todos`
  para ver los logos del inicio como en el original).
- `renderizador_emulado.txt`: si existe, se usa el renderizador emulado en lugar del nativo.

## Créditos

- [**nfsmw-android**](https://github.com/codepdbh/nfsmw-android), de codepdbh: base del port
  (proyecto Android, runtime y SDK adaptados a Android).
- [**ReXGlue SDK**](https://github.com/rexglue/rexglue-sdk): recompilador estático de Xbox 360 y runtime.
- [**NFS Carbon 360 Android Recomp**](https://github.com/codepdbh/NFS-CARBON-360-ANDROID-RECOMP),
  de codepdbh: referencia durante el desarrollo.
- [**BattleBlockRecomp-NX**](https://github.com/andresarevalo1/BattleBlockRecomp-NX), de DashX
  (Andres Arevalo): port de BattleBlock Theater a Nintendo Switch; de él viene la idea de la
  espera eficiente a la GPU, adaptada a las direcciones de este juego.
- **SDL 3**, las cabeceras de **Vulkan** y el resto de bibliotecas incluidas en el SDK, cada una con
  su propia licencia.
- Fuente **Montserrat**, bajo la SIL Open Font License (ver `licenses/Montserrat-OFL.txt`).
- [**Lua 5.4**](https://www.lua.org) (Lua.org, PUC-Rio, licencia MIT): scripts de los mods (`third_party/lua`).
- [**stb_image**](https://github.com/nothings/stb) (Sean Barrett, dominio público): lectura de los PNG de las texturas
  de reemplazo (`src/native_nx/stb_image.h`, v2.34).

## Licencia

El código de este repositorio se distribuye bajo la **GNU General Public License v3.0**
(ver [`LICENSE`](LICENSE)), la misma licencia del SDK en el que se basa.

## Renderizador nativo
El renderizador nativo, el predeterminado, está adaptado del de
[BattleBlockRecomp-NX](https://github.com/andresarevalo1/BattleBlockRecomp-NX) (GPL-3.0), con cambios para Android:
texturas DXT descomprimidas en la CPU, subida inmediata de las texturas pequeñas y render passes clásicos para las GPU
sin dynamic rendering.
