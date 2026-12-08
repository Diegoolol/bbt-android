#!/bin/bash
# Receta del mod "Ancho": regenera desde los .baf originales todos los fondos ensanchados y crea el zip.
# Uso: receta_ancho.sh [subir]   (con "subir" además lo copia a la carpeta del mod en el móvil)
H=$(cd "$(dirname "$0")" && pwd); A=~/ref/bbt_game/GameData/AnimFiles
S=/tmp/receta_ancho; rm -rf $S; mkdir -p $S/GameData/AnimFiles; T=$S/GameData/AnimFiles
fallo() { echo "FALLÓ: $1"; exit 1; }
paso() { python3 "$@" >/dev/null || fallo "$*"; }
# Personalización: cortinas reflejadas por fuera
paso $H/cortinas.py $A/playerselect.baf $T/playerselect.baf 5136
# Intro de The Behemoth: bordes, ladrillos, cortinas de arriba y el parpadeo/fundido negro
paso $H/espejo.py $A/workingtitle.baf /tmp/r1.baf 22 13,14 6000 222
paso $H/espejo.py /tmp/r1.baf /tmp/r2.baf 22 9,10,11,12 4910 -456 repetir
paso $H/espejo.py /tmp/r2.baf /tmp/r3.baf 13 2,3 6000 208
paso $H/escalar.py /tmp/r3.baf /tmp/r4.baf 22 2 1.5
paso $H/escalar.py /tmp/r4.baf $T/workingtitle.baf 34 2 1.5
# Jugar local: un mosaico más del plano a cada lado
paso $H/espejo.py $A/Menu_BluePrint.baf $T/Menu_BluePrint.baf 3 0,2 6720 -399 repetir
# Teatro: tela de la cortina por fuera, volteada y estirada
paso $H/espejo.py $A/Menu_MovieTheater.baf /tmp/r1.baf 0 7,8 5136 6390
paso $H/simbolo.py /tmp/r1.baf /tmp/r2.baf 0 8,10 8 7
paso $H/ajustar.py /tmp/r2.baf $T/Menu_MovieTheater.baf 0 8,10 6390 1068 4200 3.0 voltear
# Cortinas y jaula del nivel: tela del borde repetida (al final de la lista) y jaula ensanchada x1.25
paso $H/espejo.py $A/curtains.baf /tmp/c.baf 18 1 6000 0 repetir alfinal
JAULAS=$(python3 - $A/curtains.baf <<'EOF_PY'
import sys, zlib, struct
d = zlib.decompress(open(sys.argv[1], "rb").read()[4:])
u16 = lambda o: (d[o] << 8) | d[o + 1]; u32 = lambda o: struct.unpack_from(">I", d, o)[0]
ns, osp = u16(2), u32(12)
print(" ".join(str(u16(osp + k * 12)) for k in range(ns) if any(u16(u32(u32(osp + k * 12 + 8) + l * 8 + 4) + q * 0x24 + 2) == 10
      for l in range(u32(osp + k * 12 + 4)) for q in range(u16(u32(osp + k * 12 + 8) + l * 8 + 2)))))
EOF_PY
)
[ -n "$JAULAS" ] || fallo "no encontré los clips de la jaula"
for J in $JAULAS; do paso $H/escalar.py /tmp/c.baf /tmp/c2.baf $J 10 1.25 x; mv /tmp/c2.baf /tmp/c.baf; done
cp /tmp/c.baf $T/curtains.baf
# Carga de capítulo: marco x1.25 y panel x1.1
paso $H/escalar.py $A/Chapter_Intro.baf /tmp/r1.baf 0 3 1.25
paso $H/escalar.py /tmp/r1.baf /tmp/r2.baf 0 5 1.1
paso $H/escalar.py /tmp/r2.baf $T/Chapter_Intro.baf 0 9 1.1
# Chapter complete (Cinematic_Boss1-8): panel (capa 0) x1.1 y marco (512x512 centrado) x1.25
for F in $A/Cinematic_Boss*.baf; do
  PLAN=$(python3 - $F <<'EOF_PY'
import sys, zlib, struct
d = zlib.decompress(open(sys.argv[1], "rb").read()[4:])
u16 = lambda o: (d[o] << 8) | d[o + 1]; u32 = lambda o: struct.unpack_from(">I", d, o)[0]; f32 = lambda o: struct.unpack_from(">f", d, o)[0]
ni, ns, oi, osp = u16(0), u16(2), u32(8), u32(12)
imgs = {u16(oi + k * 0x38 + 4): (u32(oi + k * 0x38 + 0x20), u32(oi + k * 0x38 + 0x24)) for k in range(ni)}
spr = {}
for k in range(ns):
    e = osp + k * 12; sid, nl, pl = u16(e), u32(e + 4), u32(e + 8)
    spr[sid] = [[(u16(u32(pl + l * 8 + 4) + q * 0x24 + 2), f32(u32(pl + l * 8 + 4) + q * 0x24 + 20)) for q in range(u16(pl + l * 8 + 2))] for l in range(nl)]
def grande(s, v=None):
    v = v or set()
    if s in imgs: return imgs[s] == (512, 512)
    if s not in spr or s in v: return False
    v.add(s); return any(grande(x, v) for capa in spr[s] for x, _ in capa if x)
capas = spr.get(0, [])
if not capas: sys.exit(0)
panel = {s for s, _ in capas[0] if s}; marco = set()
for capa in capas[1:]:
    vis = [(s, x) for s, x in capa if s]
    if vis and all(grande(s) and abs(x - 8000) < 400 for s, x in vis): marco |= {s for s, _ in vis}
for s in sorted(panel): print(s, 1.1)
for s in sorted(marco - panel): print(s, 1.25)
EOF_PY
)
  [ -n "$PLAN" ] || { echo "aviso: $(basename $F) sin cambios"; continue; }
  cp $F /tmp/cb.baf
  while read SIM K; do paso $H/escalar.py /tmp/cb.baf /tmp/cb2.baf 0 $SIM $K; mv /tmp/cb2.baf /tmp/cb.baf; done <<< "$PLAN"
  cp /tmp/cb.baf $T/$(basename $F)
done
printf '{"nombre": "Pantalla ancha: fondos", "descripcion": "Fondos de menús, cortinas y pantallas de capítulo ensanchados para pantalla ancha"}\n' > $S/mod.json
rm -f /tmp/Pantalla_ancha_fondos.zip
(cd $S && python3 -c "import zipfile,os
z=zipfile.ZipFile('/tmp/Pantalla_ancha_fondos.zip','w',zipfile.ZIP_DEFLATED)
[z.write(os.path.join(r,f), os.path.relpath(os.path.join(r,f))) for r,_,fs in os.walk('.') for f in fs]
z.close()")
echo "receta lista: $(ls $T | wc -l) archivos .baf en /tmp/Pantalla_ancha_fondos.zip"
if [ "$1" = "subir" ]; then
  C=$(adb shell "ls -d /sdcard/Android/data/com.bbt.recomp/files/mods/*" | tr -d '\r' | grep -i ancho | head -1)
  [ -n "$C" ] || fallo "no encontré la carpeta del mod en el móvil"
  adb shell rm -rf "$C/GameData" "$C/texturas" "$C/curtains.baf.apagado"
  adb push $T/. "$C/GameData/AnimFiles/" >/dev/null && echo "subido a $C"
fi
