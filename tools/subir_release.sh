#!/usr/bin/env bash
# Crea el release vX.Y.Z de la versión actual en GitHub con el APK público del escritorio.
# Uso: tools/subir_release.sh ["notas del release"]   (sin notas: los commits desde la etiqueta anterior)
set -e
cd "$(dirname "$0")/.."
REPO="Diegoolol/bbt-android"
VERSION=$(grep -m1 "versionName" android/app/build.gradle | sed -E "s/.*versionName ['\"]([^'\"]+)['\"].*/\1/")
TAG="v$VERSION"
APK="/mnt/c/Users/Diego/Desktop/bbtxb360/BBT-Android-$TAG.apk"
[ -f "$APK" ] || { echo "No encuentro $APK (ejecuta antes tools/build_publica.sh)"; exit 1; }
git rev-parse "$TAG" >/dev/null 2>&1 || { echo "La etiqueta $TAG no existe: git tag $TAG && git push origin $TAG"; exit 1; }
git ls-remote --tags origin "$TAG" | grep -q . || { echo "La etiqueta $TAG no está en GitHub: git push origin $TAG"; exit 1; }

if [ -n "$1" ]; then
  NOTAS="$1"
else
  ANTERIOR=$(git describe --tags --abbrev=0 "$TAG^" 2>/dev/null || true)
  NOTAS=$(git log --pretty='- %s' ${ANTERIOR:+$ANTERIOR..}"$TAG")
fi

if gh release view "$TAG" -R "$REPO" >/dev/null 2>&1; then
  echo "El release $TAG ya existía; reemplazo el APK."
  gh release upload "$TAG" "$APK" -R "$REPO" --clobber
else
  gh release create "$TAG" "$APK" -R "$REPO" --title "BBT Android $TAG" --notes "$NOTAS" --verify-tag --latest
fi
echo "Listo: https://github.com/$REPO/releases/tag/$TAG"
