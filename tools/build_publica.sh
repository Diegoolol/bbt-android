#!/usr/bin/env bash
# Compila el APK público (sin el fondo, la caché de shaders ni los iconos de la partida personales) y lo deja en el escritorio.
set -e
cd "$(dirname "$0")/../android"
ASSETS=app/src/main/assets
APARTE=$(mktemp -d)
restaurar() {
  for d in fondo shader_cache iconos_botones; do [ -d "$APARTE/$d" ] && mv "$APARTE/$d" "$ASSETS/"; done
  rmdir "$APARTE" 2>/dev/null || true
  echo "Archivos personales devueltos a su sitio."
}
trap restaurar EXIT
for d in fondo shader_cache iconos_botones; do [ -d "$ASSETS/$d" ] && mv "$ASSETS/$d" "$APARTE/"; done

VERSION=$(grep -m1 "versionName" app/build.gradle | sed -E "s/.*versionName ['\"]([^'\"]+)['\"].*/\1/")
echo "Compilando la versión pública $VERSION..."
./gradlew assembleRelease > /tmp/build_publica.log 2>&1 || { grep -E -A3 "error:" /tmp/build_publica.log | head -30; echo "LA COMPILACIÓN FALLÓ"; exit 1; }

APK=app/build/outputs/apk/release/app-release.apk
if unzip -l "$APK" | grep -qiE "assets/(fondo|shader_cache|iconos_botones)"; then
  echo "ERROR: el APK incluye archivos personales; no se copia."; exit 1
fi
DESTINO="/mnt/c/Users/Diego/Desktop/bbtxb360/BBT-Android-v$VERSION.apk"
cp "$APK" "$DESTINO"
echo "APK público listo: $DESTINO ($(du -h "$DESTINO" | cut -f1))"
