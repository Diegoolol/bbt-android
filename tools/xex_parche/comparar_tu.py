#!/usr/bin/env python3
"""Compara la imagen original del juego con la parcheada por la TU (salida de bbt-xex-parche).
Uso: comparar_tu.py default_base.bin default_tu.bin [repo]
Dice cuánto cambia, en qué funciones (según generated/default) y si los hooks de src/bbt_hooks.cpp siguen apuntando
al mismo código."""
import sys, os, re, glob, bisect
BASE = 0x82000000
a, b = open(sys.argv[1], "rb").read(), open(sys.argv[2], "rb").read()
repo = os.path.expanduser(sys.argv[3] if len(sys.argv) > 3 else "~/ref/bbt-android")
n = min(len(a), len(b))
print(f"Tamaño: base {len(a):,} · TU {len(b):,}")
tramos, i = [], 0
while i < n:
    if a[i] != b[i]:
        j = i
        while j < n and (a[j] != b[j] or (j + 16 < n and a[j:j + 16] != b[j:j + 16])): j += 1
        tramos.append((i, j)); i = j
    else: i += 1
dif = sum(1 for k in range(n) if a[k] != b[k])
print(f"Bytes distintos: {dif:,} ({100 * dif / n:.2f} %) en {len(tramos)} tramos")
inicios = set()
for f in glob.glob(f"{repo}/generated/default/*.cpp"):
    for m in re.finditer(r"DEFINE_REX_FUNC\(sub_([0-9A-F]{8})\)", open(f, encoding="utf-8", errors="replace").read()):
        inicios.add(int(m.group(1), 16))
inicios = sorted(inicios)
print(f"Funciones conocidas: {len(inicios):,}")
def funcion(dir_):
    k = bisect.bisect_right(inicios, dir_) - 1
    return inicios[k] if k >= 0 else None
def fin_de(f):
    k = bisect.bisect_right(inicios, f)
    return inicios[k] if k < len(inicios) else f + 0x1000
cod_ini, cod_fin = (inicios[0], fin_de(inicios[-1])) if inicios else (0, 0)
en_codigo = sum(min(j, cod_fin - BASE) - max(i, cod_ini - BASE) for i, j in tramos
                if i < cod_fin - BASE and j > cod_ini - BASE)
print(f"Zona de código {cod_ini:08X}-{cod_fin:08X}: {en_codigo:,} bytes cambiados; datos/resto: {dif - en_codigo:,}")
cambiadas = {}
for i, j in tramos:
    d = BASE + i
    while d < BASE + j:
        f = funcion(d)
        if f is None or not (cod_ini <= d < cod_fin):
            break
        cambiadas[f] = cambiadas.get(f, 0) + 1
        d = fin_de(f)
print(f"Funciones con cambios: {len(cambiadas):,} de {len(inicios):,} ({100 * len(cambiadas) / max(1, len(inicios)):.1f} %)")
movidas = 0
for f in list(cambiadas)[:400]:
    o, t = f - BASE, min(64, fin_de(f) - f)
    trozo = a[o:o + t]
    if len(trozo) >= 32 and b.find(trozo) not in (-1, o): movidas += 1
print(f"De las primeras {min(400, len(cambiadas))} cambiadas, {movidas} tienen su inicio original en otra dirección (código desplazado)")
h = open(f"{repo}/src/bbt_hooks.cpp", encoding="utf-8", errors="replace").read()
hooks = sorted({int(x, 16) for x in re.findall(r"REX_(?:HOOK_RAW|STUB_RETURN)\(sub_([0-9A-F]{8})", h)})
lits = sorted({int(x, 16) for x in re.findall(r"0x(8[2-4][0-9A-Fa-f]{6})u?\b", h)})
mal = []
for f in hooks:
    o, t = f - BASE, min(0x400, fin_de(f) - f)
    if a[o:o + t] != b[o:o + t]: mal.append(f"sub_{f:08X}")
print(f"\nHooks: {len(hooks)} · con el código cambiado en la TU: {len(mal)}")
for m in mal: print("   ", m)
mal_lit = [x for x in lits if 0 <= x - BASE < n - 4 and a[x - BASE:x - BASE + 4] != b[x - BASE:x - BASE + 4]]
print(f"Direcciones fijas en bbt_hooks.cpp: {len(lits)} · con contenido distinto en la TU: {len(mal_lit)}")
for x in mal_lit[:40]: print(f"    {x:08X}  (en función sub_{funcion(x) or 0:08X})")
print("\nFunciones cambiadas (primeras 80):")
print("  " + " ".join(f"{f:08X}" for f in sorted(cambiadas)[:80]))
