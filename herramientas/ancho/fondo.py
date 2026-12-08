# Inserta en un sprite una capa nueva con una sola pieza fija (copia del símbolo de otra capa) en la posición y escala
# dadas. Uso: fondo.py entrada.baf salida.baf SPRITE CAPA_ORIGEN POSICION_NUEVA X Y ESCALA_X ESCALA_Y
import sys, zlib, struct
src, dst = sys.argv[1], sys.argv[2]
# CAPA_ORIGEN puede ser "sNUM": el símbolo NUM directamente (aunque no esté en ese sprite)
SPR, ORIG, POS = int(sys.argv[3]), sys.argv[4], int(sys.argv[5])
X, Y, SX, SY = map(float, sys.argv[6:10])
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
crudo = open(src, "rb").read()
d = bytearray(zlib.decompress(crudo[4:]))
if len(d) != u32(crudo, 0): print("NO cuadra el tamaño del .baf"); sys.exit(1)
ns, osp = u16(d, 2), u32(d, 12)
e0 = next((osp + k * 12 for k in range(ns) if u16(d, osp + k * 12) == SPR), None)
if e0 is None: print(f"NO encontré el sprite {SPR}"); sys.exit(1)
nl, pl = u32(d, e0 + 4), u32(d, e0 + 8)
if ORIG.startswith("s"):
    cambio = bytearray(b"\x00\x00" + struct.pack(">H", int(ORIG[1:])) + b"\x01\xcd\xcd\xcd\xff\xff\xff\xff" + bytes(24))
else:
    ORIG = int(ORIG)
    nobj, op = u16(d, pl + ORIG * 8 + 2), u32(d, pl + ORIG * 8 + 4)
    c = next((op + q * 0x24 for q in range(nobj) if u16(d, op + q * 0x24 + 2)), None)
    if c is None: print(f"la capa {ORIG} no tiene ninguna pieza"); sys.exit(1)
    cambio = bytearray(d[c:c + 0x24])
struct.pack_into(">H", cambio, 0, 0)
cambio[4] = 0x01
struct.pack_into(">ffffff", cambio, 12, SX, 0.0, X, 0.0, SY, Y)
extra = bytearray()
def poner(b):
    while (len(d) + len(extra)) % 4: extra.append(0)
    p = len(d) + len(extra); extra.extend(b); return p
pc = poner(cambio)
capas = [bytes(d[pl + l * 8:pl + l * 8 + 8]) for l in range(nl)]
capas.insert(POS, struct.pack(">H", u16(d, pl)) + struct.pack(">HI", 1, pc))   # cabecera de la primera capa del sprite
tabla = poner(b"".join(capas))
struct.pack_into(">I", d, e0 + 4, len(capas)); struct.pack_into(">I", d, e0 + 8, tabla)
d.extend(extra)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9))
print(f"sprite {SPR}: capa nueva en la posición {POS} con el símbolo de la capa {ORIG} en ({X:.0f}, {Y:.0f}) x{SX} y{SY}")
