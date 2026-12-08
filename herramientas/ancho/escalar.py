# Ensancha (escala en horizontal) todas las apariciones de un símbolo dentro de un sprite de un .baf.
# Uso: escalar.py entrada.baf salida.baf SPRITE SIMBOLO FACTOR
import sys, zlib, struct
src, dst, SPR, SIM, K = sys.argv[1], sys.argv[2], int(sys.argv[3]), int(sys.argv[4]), float(sys.argv[5])
# 6º argumento "x": escala a y c (lo que estira en horizontal aunque la pieza esté girada)
HORIZONTAL = len(sys.argv) > 6 and sys.argv[6] == "x"
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
f32 = lambda d, o: struct.unpack_from(">f", d, o)[0]
crudo = open(src, "rb").read()
d = bytearray(zlib.decompress(crudo[4:]))
if len(d) != u32(crudo, 0): print("NO cuadra el tamaño del .baf"); sys.exit(1)
ns, osp = u16(d, 2), u32(d, 12)
e0 = next((osp + k * 12 for k in range(ns) if u16(d, osp + k * 12) == SPR), None)
if e0 is None: print(f"NO encontré el sprite {SPR}"); sys.exit(1)
nl, pl = u32(d, e0 + 4), u32(d, e0 + 8)
n = 0
for l in range(nl):
    nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
    for q in range(nobj):
        c = op + q * 0x24
        if u16(d, c + 2) != SIM: continue
        if HORIZONTAL:
            a, cc = f32(d, c + 12), f32(d, c + 24)
            struct.pack_into(">f", d, c + 12, a * K); struct.pack_into(">f", d, c + 24, cc * K)
        else:
            a, b = f32(d, c + 12), f32(d, c + 16)
            struct.pack_into(">ff", d, c + 12, a * K, b * K)
        d[c + 4] = 0x01
        n += 1
if not n: print(f"NO encontré el símbolo {SIM} en el sprite {SPR}"); sys.exit(1)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9))
print(f"sprite {SPR}: {n} apariciones del símbolo {SIM} ensanchadas x{K}")
