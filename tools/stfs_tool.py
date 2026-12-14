#!/usr/bin/env python3
"""Lista o extrae un paquete STFS de Xbox 360 (CON/LIVE/PIRS): actualizaciones, contenido descargable, partidas.
Uso: stfs_tool.py paquete            -> lista
     stfs_tool.py paquete carpeta    -> extrae todo en carpeta"""
import struct, sys, os
d = open(sys.argv[1], "rb").read()
magia = d[:4]
assert magia in (b"CON ", b"LIVE", b"PIRS"), f"No es un paquete STFS ({magia})"
hs = (struct.unpack_from(">I", d, 0x340)[0] + 0xFFF) & ~0xFFF
solo_lectura = d[0x37B] & 1
t = 1 if solo_lectura else 2
titulo, tipo = struct.unpack_from(">I", d, 0x360)[0], struct.unpack_from(">I", d, 0x344)[0]
nombre = d[0x411:0x411 + 0x80].decode("utf-16-be", "replace").split("\x00")[0]
def off(blk):
    base, b = 170, blk
    for i in range(3):
        b += ((blk + base) // base) * t
        if blk < base: break
        base *= 170
    return hs + (b << 12)
def hashblk(blk):
    s0 = 170 + t
    if blk < 170: return 0
    b = (blk // 170) * s0 + ((blk // 28900) + 1) * t
    return b if blk < 28900 else b + t
def siguiente(blk):
    o = hs + (hashblk(blk) << 12) + (blk % 170) * 0x18 + 0x15
    return int.from_bytes(d[o:o + 3], "big")
tabla_n = struct.unpack_from("<H", d, 0x37C)[0]
tabla_ini = int.from_bytes(d[0x37E:0x381], "little")
entradas, blk = [], tabla_ini
for _ in range(tabla_n):
    o = off(blk)
    for i in range(64):
        e = d[o + i * 0x40:o + (i + 1) * 0x40]
        if e[0] == 0: continue
        n = e[:e[0x28] & 0x3F].decode("latin-1")
        entradas.append(dict(nombre=n, dir=bool(e[0x28] & 0x80), contiguo=bool(e[0x28] & 0x40),
                             bloques=int.from_bytes(e[0x29:0x2C], "little"), inicio=int.from_bytes(e[0x2F:0x32], "little"),
                             padre=struct.unpack_from(">H", e, 0x32)[0], tam=struct.unpack_from(">I", e, 0x34)[0]))
    blk = siguiente(blk)
def ruta(i):
    p, e = [], entradas[i]
    while True:
        p.append(e["nombre"])
        if e["padre"] == 0xFFFF: break
        e = entradas[e["padre"]]
    return "/".join(reversed(p))
def leer(e):
    out, blk, falta = bytearray(), e["inicio"], e["tam"]
    for k in range((e["tam"] + 0xFFF) // 0x1000):
        o = off(blk); n = min(0x1000, falta)
        out += d[o:o + n]; falta -= n
        blk = blk + 1 if e["contiguo"] else siguiente(blk)
    return bytes(out)
print(f"{magia.decode().strip()} · título {titulo:08X} · tipo {tipo:08X} · «{nombre}» · {len(entradas)} entradas")
dest = sys.argv[2] if len(sys.argv) > 2 else None
for i, e in enumerate(entradas):
    r = ruta(i)
    if e["dir"]:
        if dest: os.makedirs(os.path.join(dest, r), exist_ok=True)
        continue
    print(f"{e['tam']:>12,}  {r}")
    if dest:
        p = os.path.join(dest, r); os.makedirs(os.path.dirname(p) or ".", exist_ok=True)
        open(p, "wb").write(leer(e))
