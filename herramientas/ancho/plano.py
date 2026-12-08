# Plano de un sprite de un .baf: cada capa con sus piezas visibles (posición, escala) y las imágenes que hay debajo.
# Uso: plano.py archivo.baf [SPRITE]  (por defecto el 0, la pantalla entera)
import sys, zlib, struct
d = zlib.decompress(open(sys.argv[1], "rb").read()[4:])
ARG = sys.argv[2] if len(sys.argv) > 2 else "0"
u16 = lambda o: (d[o] << 8) | d[o + 1]
u32 = lambda o: struct.unpack_from(">I", d, o)[0]
f32 = lambda o: struct.unpack_from(">f", d, o)[0]
ni, ns, nc = u16(0), u16(2), u16(4); oi, osp, oc = u32(8), u32(12), u32(16)
imgs = {u16(oi + k * 0x38 + 4): (u32(oi + k * 0x38 + 0x20), u32(oi + k * 0x38 + 0x24)) for k in range(ni)}
clips = {}
for k in range(nc):
    e = oc + k * 0x44; clips.setdefault(u32(e), []).append(d[e + 4:e + 0x44].split(b"\0")[0].decode("latin-1"))
spr = {}
for k in range(ns):
    e = osp + k * 12; sid, cu, nl, pl = u16(e), u16(e + 2), u32(e + 4), u32(e + 8)
    capas = []
    for l in range(nl):
        n, op = u16(pl + l * 8 + 2), u32(pl + l * 8 + 4)
        capas.append([(u16(op + q * 0x24), u16(op + q * 0x24 + 2), [f32(op + q * 0x24 + 12 + 4 * i) for i in range(6)]) for q in range(n)])
    spr[sid] = (cu, capas)
def debajo(s, vistos=None):
    vistos = vistos or set()
    if s in imgs: return {s}
    if s not in spr or s in vistos: return set()
    vistos.add(s); r = set()
    for capa in spr[s][1]:
        for (_, sim, _) in capa:
            if sim: r |= debajo(sim, vistos)
    return r
def nombre(s):
    if s in imgs: return f"img {s} {imgs[s][0]}x{imgs[s][1]}"
    im = sorted(debajo(s))
    t = f"sprite {s}" + (f" ({'/'.join(clips[s])})" if s in clips else "")
    return t + " [" + " ".join(f"{i}:{imgs[i][0]}x{imgs[i][1]}" for i in im[:6]) + (" ..." if len(im) > 6 else "") + "]"
# el sprite se puede dar por número o por nombre de clip
SPR = int(ARG) if ARG.isdigit() else next((i for i, ns_ in clips.items() if ARG in ns_), None)
if SPR is None or SPR not in spr: print(f"NO encontré el sprite {ARG}"); sys.exit(1)
cu, capas = spr[SPR]
print(f"== sprite {SPR}{' (' + '/'.join(clips[SPR]) + ')' if SPR in clips else ''}: {cu} cuadros, {len(capas)} capas")
for l, capa in enumerate(capas):
    vis = [(c, s, m) for (c, s, m) in capa if s]
    for (c, s, m) in vis[:3]:
        print(f"  capa {l:3d} cuadro {c:3d}: {nombre(s)[:90]:90s} | esc {m[0]:6.2f} {m[4]:6.2f} | pos {m[2]:8.0f} {m[5]:8.0f}")
    if len(vis) > 3: print(f"  capa {l:3d} ... {len(vis) - 3} más")
