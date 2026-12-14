# Parches para el SDK (nfsmw-android)

Cambios que necesita este port sobre el SDK de nfsmw-android (probado sobre la versión v0.5.4).
Para aplicarlos, desde la carpeta del SDK:

    git am /ruta/a/bbt-android/parches_sdk/*.patch

- **0001** Kernel: aviso opcional al salir del título (`rex_on_exit_to_dashboard`), para volver al lanzador con el
  botón Salir del juego. Si nadie define la función, no cambia nada.
- **0002** Red local: partidas de Xbox Live por la Wi-Fi. Anuncio y búsqueda de sesiones por difusión, QoS, envío
  directo al socket nativo, recepción con `WSARecvFrom`, `ioctl` FIONBIO/FIONREAD y puertos menores de 1024
  desplazados (`bbt_lan.h`, `bbt_qos.h`, `bbt_red_log.h`).
- **0003** Red LAN: QoS y búsqueda con nombre del anfitrión, modo y plazas (`XNetQosLookup/Listen`, puerto 37021);
  plazas privadas abiertas para los invitados y partidas privadas con playlists propias; `bbt_red_rol`
  (anfitrión/invitado) para los controles táctiles; registros de red solo con `BBT_RED_LOG`.
- **0004** XUID propio por dispositivo con migración del progreso: `BBT_XUID` (el que ve el juego) y
  `BBT_XUID_ANTERIOR` (durante 5 s tras cargar el progreso, para descifrarlo). Al guardar se anota con qué XUID quedó
  cifrado (`HOME/xuid_progreso/<perfil>.txt`); lo usa también la importación de perfiles de Xbox 360.
- **0005** LAN por internet: preguntar directamente a las IP del anfitrión y, con `BBT_LAN_VPN=1`, usar la IP de la
  VPN (Tailscale/ZeroTier) como IP local.
