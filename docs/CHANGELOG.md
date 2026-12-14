# Historial de versiones

## BBT-Android-v1.9.1 — BBT_android_final-release(v1.9.1) (2026-12-10)

# BattleBlock Theater para Android — v1.9.1

Pequeña actualización de la 1.9.

## Cambios
- **Renderizador nativo siempre activo**: el juego va a 60 fps en todos los dispositivos y se quita la opción *Renderizador* de los ajustes.
- **Pantalla ancha** deja de ser experimental.
- Las **cabezas personalizadas** ya no piden cambiar de renderizador.

Si tu dispositivo tiene problemas con el nuevo renderizador, crea un archivo vacío llamado `renderizador_emulado.txt` en `Android/data/com.bbt.recomp/files/` para volver al anterior, y avísanos.

## Instalación
Instala **BBT-Android-v1.9.1.apk** encima de la versión que tengas. Se conservan tu progreso, tus ajustes y tus mods. Las instrucciones completas (LAN, internet y la primera instalación) están en la [release 1.9](../../releases/tag/BBT-Android-v1.9).

## BBT-Android-v1.9 — BBT_android_final-release(v1.9) (2026-12-10)

# BattleBlock Theater para Android - v1.9

## Novedades

### Multijugador en red local (LAN)
- La opción **"LAN Game"** del menú principal (antes "Xbox LIVE Game") permite crear y unirse a partidas entre celulares conectados al mismo Wi-Fi, usando el Teatro de comunidad del juego.
- Lista de partidas, sala del anfitrión y del invitado con sus propios botones táctiles, incluido expulsar jugador.
- Controles táctiles en la pausa en línea; el menú ya no parpadea al cambiar de submenú.
- Activado por defecto; se puede apagar en *Ajustes → Juego*.

### Jugar por internet (experimental)
- Con una VPN como **Tailscale** o **ZeroTier**, se puede jugar con alguien fuera de tu red.
- En *Ajustes → Juego*, activa **"Jugar por internet (VPN)"** en todos los celulares, y en los invitados escribe la **IP del anfitrión** (la de la VPN).

### Perfil
- Cada celular tiene su **propio ID de jugador**, así los jugadores no se confunden en LAN. El progreso se migra solo, sin perder nada.
- Las copias de seguridad de versiones anteriores se siguen importando sin problema.
- El **nombre de jugador** se elige la primera vez que abres el lanzador y queda fijo.

### Mochila
- La mochila elegida solo aparece en tu personaje, también en LAN.
- Una sola opción en el lanzador: **Elegir mochila**.

### Pantalla ancha
- Lobby multijugador ensanchado.
- La intro de The Behemoth ya no muestra zonas iluminadas de más en los lados.

### Lanzador
- Animaciones nuevas: brillo en el botón Jugar y transición suave entre pantallas.
- Ajustes reorganizados: Multijugador LAN en *Juego*, Restablecer ajustes en *Acerca de*.
- El aviso de Xbox Live se omite siempre.
- Botón **Install .zip** de mods más visible.
- "LAN Game" en el menú y crédito del port en los créditos del juego.

### Correcciones
- El juego ya no se cierra si falta la carpeta externa de la app.

## Instalación

1. Descarga **BBT-Android-v1.9.apk** desde esta release.
2. Si Android lo pide, permite instalar apps de fuentes desconocidas para tu navegador o gestor de archivos.
3. Instala el APK. **Si ya tenías una versión anterior, instálalo encima**: se conservan tu progreso, tus ajustes y tus mods.
4. Abre el lanzador, concede el permiso de archivos y elige la carpeta con **tu copia del juego** (por defecto `/sdcard/BBT`). El juego no viene incluido.
5. La primera vez, elige tu **nombre de jugador** (no se puede cambiar después).
6. Pulsa **Jugar**.

### Para jugar en LAN
1. Conecta todos los celulares al **mismo Wi-Fi**.
2. El anfitrión entra a **LAN Game** y crea una partida.
3. Los demás entran a **LAN Game** y la eligen de la lista.

### Para jugar por internet (experimental)
1. Instala **Tailscale** (o ZeroTier) en todos los celulares, en la misma cuenta o red.
2. Activa **Ajustes → Juego → Jugar por internet (VPN)** en todos.
3. En los invitados, escribe la **IP del anfitrión** que muestra Tailscale (empieza con `100.`).
4. Sigue los mismos pasos que en LAN.

## BBT-Android-v1.8(release) — BBT-Android-v1.8(release) (2026-12-09)

# BattleBlock Theater para Android – v1.8

Cambios desde la v1.5.

## Multijugador LAN (nuevo)
- Juega los modos en línea con otros dispositivos en la **misma red Wi-Fi**: crea una partida, búscala desde otro dispositivo y únete.
- Funciona en **campaña cooperativa, arenas y partidas privadas**, incluso con tus propias playlists.
- La lista de partidas muestra el **nombre del anfitrión, el modo y la calidad de conexión**.
- Opción **"Multijugador LAN"** en el lanzador, **activada por defecto**.

## Mods y personalización
- **Sección Mods** en el lanzador: instala mods desde un `.zip`, actívalos, ordénalos, revisa conflictos y bórralos. Se aplican por capas sobre los archivos del juego.
- **Mochila personalizada**: elige una para cada jugador (1–4) o crea la tuya desde un PNG.
- **Texturas propias**: vuelca las texturas del juego a PNG y reemplázalas por imágenes tuyas.
- **Cabezas personalizadas**, leídas desde tu copia del juego.
- **Playlists del editor**: impórtalas, expórtalas o genéralas a partir de los niveles oficiales, y juégalas desde el **Teatro de la comunidad**.

## Pantalla ancha (experimental)
- Selector de imagen y fondos de menús, cortinas, pantallas de capítulo y **lobby multijugador** ensanchados, generados a partir de tu copia del juego.

## Controles
- **Vibración por evento**: morir, golpes, explosiones, recoger objetos, final de nivel, impulso, aleteo, puntos de control y más, también en el mando.
- Controles táctiles renovados: **cruceta**, gatillos en forma de píldora, iconos por pantalla (menús, editor, personalización) y botones del lobby y la lista de partidas en línea.
- Pausa al instante y botones correctos en las pantallas que se abren desde la pausa, también en partidas en línea.
- Editor de niveles: stick derecho invisible para girar objetos y botones de consejos y controles.

## Lanzador
- **Volver al lanzador** desde el juego, con pantalla de carga.
- **Informe para reportar problemas** (GPU, driver, Vulkan y registro), también tras un cierre inesperado.
- Restablecer ajustes y comprobación completa de la copia del juego.

## Rendimiento y correcciones
- Renderizador nativo compatible con GPU sin *dynamic rendering* (Adreno 6xx) y sin parpadeos en texturas pequeñas.
- El juego ya no borra contenido cuando falta su cabecera.
- Corregido el cierre al iniciar en dispositivos donde la carpeta `Android/data` no se puede usar.

## Notas
- Para jugar en LAN, todos los dispositivos deben estar en la misma Wi-Fi con "Multijugador LAN" activado.
- La mochila personalizada también se ve en los demás jugadores en partidas LAN.
- Multijugador probado con dos dispositivos.

## Instalación

**Requisitos**
- Android 64-bit con soporte para Vulkan.
- Tu propia copia de **BattleBlock Theater para Xbox 360**, con los archivos ya extraídos. El APK **no incluye ningún archivo del juego**.

**Pasos**
1. Descarga el APK de esta release e instálalo. Si Android lo pide, permite instalar apps de origen desconocido.
2. Copia los archivos de tu juego a la carpeta **`BBT`** del almacenamiento interno, de modo que quede así:

/sdcard/BBT/
├── GameData/ (AnimFiles, Sounds, Textures, Video, TxtFiles.pak, …)
└── default.xex

3. Abre el lanzador y concede el permiso de acceso a archivos cuando lo pida.
4. Pulsa **Jugar**. La primera vez, el lanzador comprueba tu copia del juego y prepara los mods activados (por ejemplo, la pantalla ancha), así que puede tardar un poco más.

**Actualizar desde una versión anterior**
- Instala el APK nuevo encima del anterior: tus ajustes, mods y partidas guardadas se conservan.
- Los mods generados, como la pantalla ancha, se regeneran solos si cambiaron en esta versión.

**Multijugador LAN**
- Conecta todos los dispositivos a la **misma red Wi-Fi**.
- Comprueba que **"Multijugador LAN"** esté activado en los ajustes del lanzador (viene activado por defecto).
- En el juego: *LAN Game* → *Host Player Match* en uno, *Find Player Match* en los demás.

**Si algo falla**
- Usa el **informe para reportar problemas** del lanzador y adjúntalo en un issue.

## v1.5-final-release — BBT_android(v1.5) (2026-12-03)

# Cambios desde la v1.4.

## v1.5
- **Contador de fps** (Ajustes > Pantalla), visible también con un mando conectado.
- **Joystick fijo**: opción para que el joystick se quede siempre en su sitio en lugar de aparecer donde pones el dedo.
- **Sensibilidad de la cámara** táctil, del 50% al 200%.
- **Copias de seguridad** (Ajustes > Datos): exporta la partida, el perfil y los logros a Descargas/BBT, e impórtalos cuando quieras. Antes de importar se guarda automáticamente una copia de la partida actual.
- **Carpeta del juego** a elegir: ya no hace falta que los archivos estén en Almacenamiento interno/BBT.
- Vibración más cómoda en la partida: el B vibra como un golpe, RT da solo un toque suave (ya no vibra mientras lo mantienes) y la explosión con Y es más suave.
- El botón de saltar solo aparece en la pantalla de carga al empezar a jugar desde el menú principal, no al volver de la tienda o de la pausa.

### v1.4
- **Multijugador local de hasta 4 jugadores**:
  - Los mandos son los jugadores en orden de conexión (el primero que conectes es el jugador 1).
  - Con la opción **Multijugador local: táctil + mandos** (Ajustes > Controles), la pantalla táctil es el jugador 1 y los mandos, los jugadores 2 a 4.
- La tarjeta del lanzador está ahora abajo a la izquierda, con el aviso legal a su lado, para que se vea más la imagen de fondo.

### Notas
- Si un jugador que no es el 1 empieza el modo historia, el juego le pide iniciar sesión en Xbox Live (como en la consola). Elige **jugar sin iniciar sesión**. Si la partida la empieza el jugador 1, los demás se unen sin ningún aviso.
- Al omitir el aviso de Xbox Live puede verse un instante de una ventana del juego. Es un detalle conocido y no afecta al funcionamiento.

## v1.4-final-release — BBT_android_final-release(v1.4) (2026-12-03)

# Cambios

## v1.4
- Multijugador local de hasta 4 jugadores (mandos en orden de conexión, o pantalla táctil + mandos

## v1.3-final-release — BBT_android_final-release(v1.3) (2026-12-03)


# Cambios

## v1.3
- Vibración en los controles táctiles, con un efecto para cada botón: clic en A y X, vibración continua al mantener LT y RT, y un efecto de explosión al mantener Y.
- La vibración completa solo se usa al jugar (también en la tienda y al probar niveles); en menús y al editar niveles, un clic simple.
- Nuevas opciones en Ajustes > Controles: vibración al tocar e intensidad.

#### v1.2
- Noticias del menú con la versión del port, un consejo al azar y, si hay conexión, la noticia más reciente del repositorio.
- Lanzador y ajustes traducidos a los 12 idiomas del juego.
- El botón para saltar cinemáticas y pantallas de carga ahora es un icono.
- Los controles de la partida aparecen antes al saltar una pantalla de carga.

#### v1.1
- Ajustes por secciones (Jugador, Juego, Controles y Acerca de), que se guardan al momento.
- Opacidad, tamaño y tiempo de desvanecimiento de los controles táctiles, y opción para mantenerlos visibles con un mando conectado.

#### v1.0
- Lanzador con estilo de consola: jugador y progreso de logros, botón Jugar, acceso a Ajustes, y el dispositivo y la versión a la vista.
- El menú principal muestra solo el joystick y A.
- Los controles completos ya no parpadean al entrar al editor de niveles ni al moverse por sus menús.

#### v0.97 - v0.99
- La pantalla de carga que se puede saltar se trata como una cinemática, con un solo botón.
- Los controles de la partida ya no tardan en aparecer al probar un nivel desde el editor.

#### v0.96
- El editor de niveles muestra los botones que usa cada una de sus pantallas (A y B siempre, y X, Y o LB cuando hacen falta).
- El nombre del nivel en el creador de niveles se escribe con el teclado del teléfono, en un diálogo con el estilo de la app.
- Los logros se guardan por jugador, y los que solo se podían conseguir en línea se desbloquean automáticamente.
- Nombre del jugador personalizable (por defecto, Curved) e idioma del juego a elegir.
- Los botones aparecen y desaparecen con un fundido suave.
- Botón de pausa arriba en el centro con icono de pausa, gema a su lado y joystick más limpio.

## v0.96-release — BBT_android(v0.96) (2026-12-02)

- Lista de logros
- Nuevo diseño para logros
- Pantalla de ajustes (cambiar nombre, desactivar/activar salto de inicio de sesión a Xbox Live)
- Mejoras en los botones automáticos y animaciones aplicadas
- Editor de niveles funcional (guardar, cargar, probar. TODO MENOS SUBIR NIVEL)
- Texto de noticias en el menú con info. del port
- Desbloqueo de ciertos logros que solo se pueden conseguir en el modo online

## v0.74-release — BBT_android(v0.74) (2026-12-01)

Mejoras de estabilidad
Lectura y escritura de shaders

## v0.66-release — BBT_android(v0.66) (2026-12-01)

Mejoras y cambios hechos:
Mejoras:
- Botones táctiles situacionales
- Ventana de inicio de xbox live al seleccionar "Jugar local" oculta
- Menos calor en el procesador
- Audio corregido usando OpenSL ES

## v0.31-release — BBT_android(v0.31) (2026-11-29)

Lanzamiento estable

## v0.9-alpha — BBT_android(v0.9) (2026-11-29)

Soporte para mandos agregado. Cambio a modo táctil y modo mando en cualquier momento

## v0.1-alpha — BBT_android_release (2026-11-29)

Primer versión.

