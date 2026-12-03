#!/usr/bin/env bash
# Cambia la noticia del menú del juego y la sube al repositorio.
#   tools/noticia.sh es "Texto en español" en "Text in English"   (uno o varios idiomas)
#   tools/noticia.sh es ""                                          (vaciar: sin noticia en ese idioma)
#   tools/noticia.sh ver                                            (mostrar las noticias actuales)
# Idiomas: es en fr de it pt ja ko zh-CN zh-TW ru pl (si falta uno, el juego usa el inglés).
set -e
cd "$(dirname "$0")/.."
if [ "$1" = "ver" ] || [ $# -eq 0 ]; then
  for f in noticias/*.txt; do printf '%-10s %s\n' "$(basename "$f" .txt)" "$(cat "$f")"; done
  exit 0
fi
[ $(( $# % 2 )) -eq 0 ] || { echo "Uso: tools/noticia.sh idioma \"texto\" [idioma \"texto\"...]"; exit 1; }
cambiados=()
while [ $# -gt 0 ]; do
  idioma="$1"; texto="$2"; shift 2
  case "$idioma" in es|en|fr|de|it|pt|ja|ko|zh-CN|zh-TW|ru|pl) ;; *) echo "Idioma no válido: $idioma"; exit 1;; esac
  texto="$(printf '%s' "$texto" | tr '\n\r' '  ')"
  largo=$(printf '%s' "$texto" | python3 -c 'import sys; print(len(sys.stdin.read()))')
  if [ "$largo" -gt 140 ]; then echo "Demasiado largo ($idioma): $largo caracteres (máximo 140)"; exit 1; fi
  printf '%s\n' "$texto" > "noticias/$idioma.txt"
  [ -z "$texto" ] && : > "noticias/$idioma.txt"
  cambiados+=("noticias/$idioma.txt")
  echo "$idioma ($largo caracteres): ${texto:-<vacía>}"
done
git add -- "${cambiados[@]}"
git commit -q -m "Noticias: $(date '+%Y-%m-%d')" -- "${cambiados[@]}"
git push -q && echo "Noticia subida. El juego la mostrará al volver a abrir el lanzador (GitHub puede tardar unos minutos)."
