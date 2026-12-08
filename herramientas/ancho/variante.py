# Cortina variante para el teatro: añade al .baf una imagen nueva (marca DXT5 cian lisa, con su propio hash) y una copia
# de la cortina (sprites 5 y 8) que la usa, y genera el PNG de reemplazo: la cortina original (img 4) con el hueco de la
# ventana rellenado por detrás con el degradado (img 2).
# Uso: variante.py entrada.baf salida.baf carpeta_png  ->  imprime "SPRITE_VARIANTE <id>"
import sys, os, zlib, struct
src, dst, dir_png = sys.argv[1], sys.argv[2], sys.argv[3]
IMG_CORTINA, IMG_DEGRADADO, SPR_PIEZA, SPR_CORTINA = 4, 2, 5, 8
herr = open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "extraer.py"), encoding="utf-8").read()
exec(herr[herr.index("u16 = lambda"):herr.index("d = zlib.decompress(open(src")])   # tiled, decodificar, png...
import xxhash
IMG, SPR, CLIP, CAMBIO = 0x38, 12, 0x44, 0x24
crudo = open(src, "rb").read()
d = zlib.decompress(crudo[4:])
if len(d) != u32(crudo, 0): print("NO cuadra el tamaño del .baf"); sys.exit(1)
ni, ns, nc = u16(d, 0), u16(d, 2), u16(d, 4)
oi, osp, oc = u32(d, 8), u32(d, 12), u32(d, 16)
if oi != 0x28 or osp != oi + ni * IMG or oc != osp + ns * SPR: print("estructura de tablas inesperada"); sys.exit(1)
img = [bytearray(d[oi + k * IMG:oi + (k + 1) * IMG]) for k in range(ni)]
spr = [bytearray(d[osp + k * SPR:osp + (k + 1) * SPR]) for k in range(ns)]
porId = {u16(e, 4): e for e in img}; sprId = {u16(e, 0): e for e in spr}
maxId = max([u16(e, 4) for e in img] + [u16(e, 0) for e in spr])
pos0 = u32(img[0], 0x2C); fin = max(u32(e, 0x2C) + u32(e, 0x28) for e in img)
if pos0 != oc + nc * CLIP: print("los datos de imagen no empiezan tras los clips"); sys.exit(1)

# --- textura de reemplazo
def rgba_de(iid):
    e = porId[iid]; return u32(e, 0x20), u32(e, 0x24), decodificar(d, u32(e, 0x20), u32(e, 0x24), u32(e, 0x28), u32(e, 0x2C), u32(e, 0))
W, H, cort = rgba_de(IMG_CORTINA)
gw, gh, grad = rgba_de(IMG_DEGRADADO)
if cort is None or grad is None: print("NO pude decodificar las imágenes"); sys.exit(1)
fr = [sum(1 for x in range(W) if cort[(y * W + x) * 4 + 3] < 128) / W for y in range(H)]
filas = [y for y in range(int(H * 0.6)) if fr[y] > 0.25]
if not filas: print("NO encontré el hueco de la ventana"); sys.exit(1)
tramos, ini, ant = [], filas[0], filas[0]               # tramos seguidos, admitiendo cortes de hasta 12 filas
for y in filas[1:]:
    if y - ant > 12: tramos.append((ini, ant)); ini = y
    ant = y
tramos.append((ini, ant)); y0, y1 = max(tramos, key=lambda t: t[1] - t[0])
print(f"ventana: filas {y0}-{y1} de {H}")
out = bytearray(cort)
# relleno con img 11 (tela del teatro, 128x256): dos veces a lo ancho (la segunda reflejada), a su tamaño real a lo alto
# tomando la parte central; donde sea transparente, el color medio de la tela
tw, th, tela = rgba_de(11)
if tela is None: print("NO pude decodificar la img 11"); sys.exit(1)
op = [tela[i:i + 3] for i in range(0, len(tela), 4) if tela[i + 3] > 200]
medio = [sum(c[k] for c in op) // max(1, len(op)) for k in range(3)] if op else [90, 20, 25]
alto = y1 - y0 + 1; ty0 = max(0, (th - alto) // 2)
print(f"tela {tw}x{th}: filas {ty0}-{ty0 + alto - 1}; color medio {medio}")
for y in range(y0, y1 + 1):
    ty = min(th - 1, ty0 + (y - y0))
    for x in range(W):
        p = (y * W + x) * 4; a = cort[p + 3] / 255.0
        a = 0.0   # la tela tapa también los barrotes: toda la franja de la ventana
        tx = (x * tw // (W // 2)) % tw if x < W // 2 else (tw - 1 - ((x - W // 2) * tw // (W // 2)) % tw)
        q = (ty * tw + tx) * 4
        g = tela[q:q + 3] if tela[q + 3] > 200 else medio
        for c in range(3): out[p + c] = int(cort[p + c] * a + g[c] * (1 - a) + 0.5)
        out[p + 3] = 255
# marca: DXT5 lisa cian (alfa 255, color 565 0x07FF) -> RGBA (0, 255, 255, 255)
bloque = bytes([0xFF, 0xFF, 0, 0, 0, 0, 0, 0, 0x07, 0xFF, 0x07, 0xFF, 0, 0, 0, 0])
TAM = ((W // 4 + 31) & ~31) * ((H // 4 + 31) & ~31) * 16
hashm = xxhash.xxh3_64_intdigest(bytes([0, 255, 255, 255]) * (W * H))
os.makedirs(dir_png, exist_ok=True)
png(os.path.join(dir_png, f"{hashm:016X}.png"), W, H, out)
print(f"textura: {hashm:016X}.png")

# --- .baf: imagen nueva + sprite pieza nuevo + sprite cortina nuevo (como Mochila.java)
idImg, idPieza, idCort = maxId + 1, maxId + 2, maxId + 3
tablasFin = 0x28 + (ni + 1) * IMG + (ns + 2) * SPR + nc * CLIP
d1 = 0
while pos0 + d1 < tablasFin: d1 += 0x1000
d2 = d1 + TAM
for e in img: struct.pack_into(">I", e, 0x2C, u32(e, 0x2C) + d1)
nueva = bytearray(porId[IMG_CORTINA]); struct.pack_into(">H", nueva, 4, idImg)
struct.pack_into(">II", nueva, 0x28, TAM, fin + d1)
r = bytearray(d[fin:]); hechas = set()
for e in spr:
    nl, pl = u32(e, 4), u32(e, 8)
    if nl == 0: continue
    if pl < fin: print("capas fuera de sitio"); sys.exit(1)
    struct.pack_into(">I", e, 8, pl + d2)
    for l in range(nl):
        o = pl + l * 8 - fin
        if o in hechas: continue
        hechas.add(o); pc = u32(r, o + 4)
        if pc < fin: print("cambios fuera de sitio"); sys.exit(1)
        struct.pack_into(">I", r, o + 4, pc + d2)
base = fin + d2
def poner(b):
    while len(r) % 4: r.append(0)
    p = base + len(r); r.extend(b); return p
def clonar(sid, cambiar):   # copia un sprite con sus capas y cambios; cambiar = {símbolo viejo: nuevo}
    e = sprId[sid]; nl, pl = u32(e, 4), u32(e, 8) - d2   # posición original (ya se movió d2)
    capas = []
    for l in range(nl):
        cab, n, pc = u16(d, pl + l * 8), u16(d, pl + l * 8 + 2), u32(d, pl + l * 8 + 4)
        ch = bytearray(d[pc:pc + n * CAMBIO])
        for q in range(n):
            s = u16(ch, q * CAMBIO + 2)
            if s in cambiar: struct.pack_into(">H", ch, q * CAMBIO + 2, cambiar[s])
        capas.append(struct.pack(">HHI", cab, n, poner(ch)))
    tabla = poner(b"".join(capas))
    return struct.pack(">HHII", 0, u16(e, 2), nl, tabla)
sPieza = bytearray(clonar(SPR_PIEZA, {IMG_CORTINA: idImg})); struct.pack_into(">H", sPieza, 0, idPieza)
sCort = bytearray(clonar(SPR_CORTINA, {SPR_PIEZA: idPieza})); struct.pack_into(">H", sCort, 0, idCort)
datos0 = pos0 + d1
o = bytearray(datos0 + (fin - pos0) + TAM + len(r))
o[0:0x28] = d[0:0x28]
struct.pack_into(">HHH", o, 0, ni + 1, ns + 2, nc)
nOsp = 0x28 + (ni + 1) * IMG; nOc = nOsp + (ns + 2) * SPR
struct.pack_into(">III", o, 8, 0x28, nOsp, nOc)
p = 0x28
for e in img + [nueva]: o[p:p + IMG] = e; p += IMG
for e in spr + [sPieza, sCort]: o[p:p + SPR] = e; p += SPR
o[p:p + nc * CLIP] = d[oc:oc + nc * CLIP]
o[datos0:datos0 + fin - pos0] = d[pos0:fin]
p = datos0 + fin - pos0
for i in range(0, TAM, 16): o[p + i:p + i + 16] = bloque
o[p + TAM:p + TAM + len(r)] = r
for k in range(ni + 1):   # comprobación como Mochila.fueraDeSitio
    e = 0x28 + k * IMG; ps = u32(o, e + 0x2C)
    if ps % 0x1000 != pos0 % 0x1000 or ps + u32(o, e + 0x28) > len(o): print("imagen fuera de sitio al releer"); sys.exit(1)
open(dst, "wb").write(struct.pack(">I", len(o)) + zlib.compress(bytes(o), 9))
print(f"SPRITE_VARIANTE {idCort}")
