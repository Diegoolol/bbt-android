# Bordes de la intro para pantalla ancha: dos copias del ladrillo oscuro (volteada = abajo, girada 180° = arriba)
# justo donde termina cada borde original, con su columna oscura pegada a la costura y estiradas k veces.
# Uso: bordes2.py entrada salida k solape     (solape: cuánto se meten las copias bajo el borde original)
import sys, zlib, struct
src, dst, k, solape = sys.argv[1], sys.argv[2], float(sys.argv[3]), float(sys.argv[4])
raw = open(src, "rb").read()
d = bytearray(zlib.decompress(raw[4:]))
cab_es_tam = struct.unpack(">I", raw[:4])[0] == len(d)
u16 = lambda b, o: (b[o] << 8) | b[o + 1]
u32 = lambda b, o: struct.unpack_from(">I", b, o)[0]
f32 = lambda b, o: struct.unpack_from(">f", b, o)[0]
def pf(b, o, v): struct.pack_into(">f", b, o, v)
def p32(b, o, v): struct.pack_into(">I", b, o, v)
ns, osp = u16(d, 2), u32(d, 12)
def entrada(spr):
    for i in range(ns):
        if u16(d, osp + i * 12) == spr: return osp + i * 12
    raise SystemExit("no está el sprite %d" % spr)
e6 = entrada(6); pl6 = u32(d, e6 + 8); op6 = u32(d, pl6 + 4)
ox, oy, sa, sd = f32(d, op6 + 20), f32(d, op6 + 32), f32(d, op6 + 12), f32(d, op6 + 28)
W, Hh = 512 * 20 * sa, 512 * 20 * sd
print("símbolo 6: imagen en (%.0f, %.0f), escala %.3f/%.3f -> %.0f x %.0f" % (ox, oy, sa, sd, W, Hh))
C = 222.0
e0 = entrada(22); nl, pl = u32(d, e0 + 4), u32(d, e0 + 8)
extra = bytearray(); base = len(d)
def poner(b):
    while (base + len(extra)) % 4: extra.append(0)
    p = base + len(extra); extra.extend(b); return p
capas = []
for l in range(nl):
    ent = bytes(d[pl + l * 8: pl + l * 8 + 8])
    if l in (13, 14):
        nobj, op = u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
        ch = d[op: op + nobj * 0x24]
        for arriba in (False,):   # solo la de abajo: arriba la pared es clara
            c2 = bytearray(ch)
            for q in range(nobj):
                c = q * 0x24
                if u16(c2, c + 2) == 0: continue
                a, tx, ty, dd = f32(c2, c + 12), f32(c2, c + 20), f32(c2, c + 32), f32(c2, c + 28)
                x1, x2 = tx + a * (ox - W / 2), tx + a * (ox + W / 2)   # imagen centrada en su punto
                lado = 1.0 if (x1 + x2) / 2 >= C else -1.0
                fin = max(x1, x2) if lado > 0 else min(x1, x2)   # su orilla de afuera
                costura = fin - lado * solape
                na = -lado * k                                   # columna oscura hacia la costura
                # la imagen de la copia va de costura hacia afuera: tx + na*(ox..ox+W)
                ntx = costura + lado * k * W / 2 - na * ox   # la copia va de la costura hacia afuera
                pf(c2, c + 12, na)
                pf(c2, c + 20, ntx)
                if arriba:
                    pf(c2, c + 28, -dd)
                    pf(c2, c + 32, ty + dd * (2 * oy + Hh))
                c2[c + 4] = 1
                if not arriba:
                    y1, y2 = sorted((ntx + na * (ox - W / 2), ntx + na * (ox + W / 2)))
                    print("capa %d (%s): original %.0f..%.0f -> copias %.0f..%.0f" %
                          (l, "derecha" if lado > 0 else "izquierda", min(x1, x2), max(x1, x2), y1, y2))
            nueva = bytearray(ent); p32(nueva, 4, poner(c2)); capas.append(bytes(nueva))
    capas.append(ent)
p32(d, e0 + 4, len(capas)); p32(d, e0 + 8, poner(b"".join(capas)))
d.extend(extra)
cab = struct.pack(">I", len(d)) if cab_es_tam else raw[:4]
open(dst, "wb").write(cab + zlib.compress(bytes(d), 9))
