# Añade copias reflejadas hacia fuera de capas de un sprite de un .baf (para ensanchar fondos).
# Uso: espejo.py entrada.baf salida.baf SPRITE CAPAS(1,2,3) ANCHO CENTRO
# Cada capa indicada se duplica justo después de la original; en la copia, cada pieza visible se refleja en
# horizontal y se coloca pegada por fuera: x' = x + ANCHO hacia el lado en que está respecto a CENTRO.
import sys, zlib, struct
src, dst, SPR = sys.argv[1], sys.argv[2], int(sys.argv[3])
CAPAS = {int(x) for x in sys.argv[4].split(",")}
W, CENTRO = float(sys.argv[5]), float(sys.argv[6])
# 7º argumento opcional "repetir": la copia va con la misma orientación (patrones que se repiten).
REPETIR = "repetir" in sys.argv[7:]
# "alfinal": las copias van al final de la lista; las capas originales conservan su número (el juego usa algunos)
ALFINAL = "alfinal" in sys.argv[7:]
copias = []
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
if max(CAPAS) >= nl: print(f"el sprite {SPR} solo tiene {nl} capas"); sys.exit(1)
extra = bytearray()
def poner(b):
    while (len(d) + len(extra)) % 4: extra.append(0)
    p = len(d) + len(extra); extra.extend(b); return p
capas = []
for l in range(nl):
    ent = bytes(d[pl + l * 8:pl + l * 8 + 8])
    capas.append(ent)
    if l not in CAPAS: continue
    nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
    cambios = bytearray(d[op:op + nobj * 0x24])
    for q in range(nobj):
        c = q * 0x24
        if u16(cambios, c + 2) == 0: continue
        a, b, tx = f32(cambios, c + 12), f32(cambios, c + 16), f32(cambios, c + 20)
        lado = 1.0 if tx >= CENTRO else -1.0
        if REPETIR:
            struct.pack_into(">f", cambios, c + 20, tx + lado * W)
        else:
            struct.pack_into(">fff", cambios, c + 12, -a, -b, tx + lado * W)
            cambios[c + 4] = 0x01
        if q == 0: print(f"sprite {SPR} capa {l}: pieza en {tx:.0f} -> copia en {tx + lado * W:.0f}")
    (copias if ALFINAL else capas).append(ent[:4] + struct.pack(">I", poner(cambios)))
if ALFINAL: capas += copias
tabla = poner(b"".join(capas))
struct.pack_into(">I", d, e0 + 4, len(capas))
struct.pack_into(">I", d, e0 + 8, tabla)
d.extend(extra)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9))
print(f"sprite {SPR}: {len(CAPAS)} capas copiadas")
