# Ajusta la posición/escala de las piezas de capas concretas de un sprite.
# Uso: ajustar.py entrada salida SPRITE CAPAS(1,2) CENTRO DX Y ESCALA_Y
# x: se mueve DX hacia el centro (a la derecha si está a la izquierda de CENTRO y al revés); y: se pone Y; escala vertical ESCALA_Y.
import sys, zlib, struct
src, dst, SPR = sys.argv[1], sys.argv[2], int(sys.argv[3])
CAPAS = {int(x) for x in sys.argv[4].split(",")}
CENTRO, DX, Y, SY = map(float, sys.argv[5:9])
VOLTEAR = len(sys.argv) > 9 and sys.argv[9] == "voltear"   # refleja cada pieza sobre sí misma
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
f32 = lambda d, o: struct.unpack_from(">f", d, o)[0]
crudo = open(src, "rb").read(); d = bytearray(zlib.decompress(crudo[4:]))
ns, osp = u16(d, 2), u32(d, 12)
e0 = next((osp + k * 12 for k in range(ns) if u16(d, osp + k * 12) == SPR), None)
if e0 is None: print(f"NO encontré el sprite {SPR}"); sys.exit(1)
pl, n = u32(d, e0 + 8), 0
for l in CAPAS:
    nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
    for q in range(nobj):
        c = op + q * 0x24
        if u16(d, c + 2) == 0: continue
        tx = f32(d, c + 20)
        struct.pack_into(">f", d, c + 20, tx + (DX if tx < CENTRO else -DX))
        struct.pack_into(">f", d, c + 28, SY)
        if VOLTEAR: struct.pack_into(">ff", d, c + 12, -f32(d, c + 12), -f32(d, c + 16))
        struct.pack_into(">f", d, c + 32, Y)
        d[c + 4] = 0x01; n += 1
        print(f"capa {l}: x {tx:.0f} -> {tx + (DX if tx < CENTRO else -DX):.0f}, y {Y:.0f}, escala vertical {SY}")
if not n: print("NO encontré piezas en esas capas"); sys.exit(1)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9))
