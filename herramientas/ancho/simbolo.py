# Cambia un símbolo por otro en capas concretas de un sprite. Uso: simbolo.py entrada salida SPRITE CAPAS(1,2) VIEJO NUEVO
import sys, zlib, struct
src, dst, SPR = sys.argv[1], sys.argv[2], int(sys.argv[3])
CAPAS = {int(x) for x in sys.argv[4].split(",")}; VIEJO, NUEVO = int(sys.argv[5]), int(sys.argv[6])
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
crudo = open(src, "rb").read(); d = bytearray(zlib.decompress(crudo[4:]))
ns, osp = u16(d, 2), u32(d, 12)
e0 = next((osp + k * 12 for k in range(ns) if u16(d, osp + k * 12) == SPR), None)
if e0 is None: print(f"NO encontré el sprite {SPR}"); sys.exit(1)
pl, n = u32(d, e0 + 8), 0
for l in CAPAS:
    nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
    for q in range(nobj):
        if u16(d, op + q * 0x24 + 2) == VIEJO: struct.pack_into(">H", d, op + q * 0x24 + 2, NUEVO); n += 1
if not n: print(f"NO encontré el símbolo {VIEJO} en esas capas"); sys.exit(1)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9)); print(f"{n} piezas cambiadas a {NUEVO}")
