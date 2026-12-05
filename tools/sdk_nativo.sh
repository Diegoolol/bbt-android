#!/usr/bin/env bash
# Parches del runtime que necesita el renderizador nativo (de BattleBlockRecomp-NX, BSD-3-Clause como el SDK).
#   tools/sdk_nativo.sh aplicar   -> en la rama renderizador-nativo, antes de compilar
#   tools/sdk_nativo.sh retirar   -> al volver a la rama principal
#   tools/sdk_nativo.sh estado
# Usa "patch -p1" dentro de la carpeta del runtime: "git apply" desde una subcarpeta del repositorio
# nfsmw-android ignoraba los archivos sin avisar.
set -e
cd "$(dirname "$0")/.."
SDK=~/ref/nfsmw-android/sdk
case "$1" in
  aplicar|retirar|estado) ;;
  *) echo "Uso: tools/sdk_nativo.sh aplicar|retirar|estado"; exit 1 ;;
esac
for p in patches/sdk-nativo/*.patch; do
  P="$PWD/$p"; N=$(basename "$p")
  aplicado=0
  patch -p1 -R --dry-run -s -f -d "$SDK" < "$P" > /dev/null 2>&1 && aplicado=1
  case "$1" in
    estado) [ $aplicado = 1 ] && echo "aplicado:    $N" || echo "sin aplicar: $N" ;;
    aplicar)
      if [ $aplicado = 1 ]; then echo "ya aplicado: $N"
      elif patch -p1 --dry-run -s -f -d "$SDK" < "$P" > /dev/null 2>&1; then patch -p1 -s -f -d "$SDK" < "$P" && echo "aplicado:    $N"
      else echo "ERROR, no se puede aplicar: $N"; fi ;;
    retirar)
      if [ $aplicado = 1 ]; then patch -p1 -R -s -f -d "$SDK" < "$P" && echo "retirado:    $N"
      else echo "no estaba:   $N"; fi ;;
  esac
done
