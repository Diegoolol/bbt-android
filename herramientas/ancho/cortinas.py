# Personalización (playerselect.baf): añade junto a cada cortina una copia reflejada hacia fuera, separada G unidades.
# Uso: cortinas.py original.baf salida.baf G
import sys, zlib, struct
src, dst, G = sys.argv[1], sys.argv[2], float(sys.argv[3])
CORTINA = 13
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
f32 = lambda d, o: struct.unpack_from(">f", d, o)[0]
crudo = open(src, "rb").read()
d = bytearray(zlib.decompress(crudo[4:]))
if len(d) != u32(crudo, 0): print("NO cuadra el tamaño del .baf"); sys.exit(1)
ns, osp = u16(d, 2), u32(d, 12)
e0 = next((osp + k * 12 for k in range(ns) if u16(d, osp + k * 12) == 0), None)
if e0 is None: print("NO encontré el sprite 0"); sys.exit(1)
nl, pl = u32(d, e0 + 4), u32(d, e0 + 8)
extra = bytearray()
def poner(b):
    while (len(d) + len(extra)) % 4: extra.append(0)
    p = len(d) + len(extra); extra.extend(b); return p
capas, nuevas = [], 0
for l in range(nl):
    ent = bytes(d[pl + l * 8:pl + l * 8 + 8])
    capas.append(ent)
    nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
    cambios = bytearray(d[op:op + nobj * 0x24])
    if not any(u16(cambios, q * 0x24 + 2) == CORTINA for q in range(nobj)): continue
    for q in range(nobj):
        c = q * 0x24
        sim = u16(cambios, c + 2)
        if sim == CORTINA:
            a, tx = f32(cambios, c + 12), f32(cambios, c + 20)
            s = 1.0 if a > 0 else -1.0
            struct.pack_into(">f", cambios, c + 12, -a)
            struct.pack_into(">f", cambios, c + 20, tx - s * G)
            cambios[c + 4] = 0x01 if -a < 0 else 0x02     # 01 reflejada, 02 normal (como en el original)
            print(f"capa {l} cuadro {u16(cambios, c)}: cortina en {tx:.0f} -> copia reflejada en {tx - s * G:.0f}")
        elif sim != 0:
            struct.pack_into(">H", cambios, c + 2, 0)     # en la copia solo van las cortinas
            cambios[c + 4] = 0
    capas.append(ent[:4] + struct.pack(">I", poner(cambios)))
    nuevas += 1
if not nuevas: print("NO encontré capas con cortinas"); sys.exit(1)
tabla = poner(b"".join(capas))
struct.pack_into(">I", d, e0 + 4, len(capas))
struct.pack_into(">I", d, e0 + 8, tabla)
d.extend(extra)
open(dst, "wb").write(struct.pack(">I", len(d)) + zlib.compress(bytes(d), 9))
print(nuevas, "capas nuevas con cortinas reflejadas")
