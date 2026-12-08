# Saca a PNG las imágenes de un .baf (DXT de Xbox 360, tiled, 8in16), igual que Cabezas.java.
# Uso: extraer.py archivo.baf carpeta_salida [lado_mínimo]
import sys, os, zlib, struct
src, dst = sys.argv[1], sys.argv[2]; MIN = int(sys.argv[3]) if len(sys.argv) > 3 else 64
os.makedirs(dst, exist_ok=True)
u16 = lambda d, o: (d[o] << 8) | d[o + 1]
u32 = lambda d, o: struct.unpack_from(">I", d, o)[0]
def tiled(x, y, pitch, log2):
    pitch = (pitch + 31) & ~31
    macro = ((x >> 5) + (y >> 5) * (pitch >> 5)) << (log2 + 7)
    micro = ((x & 7) + ((y & 0xE) << 2)) << log2
    off = macro + ((micro & ~15) << 1) + (micro & 15) + ((y & 1) << 4)
    return ((off & ~511) << 3) + ((y & 16) << 7) + ((off & 448) << 2) + (((((y & 8) >> 2) + (x >> 3)) & 3) << 6) + (off & 63)
def c565(c):
    r, g, b = (c >> 11) & 31, (c >> 5) & 63, c & 31
    return [(r << 3) | (r >> 2), (g << 2) | (g >> 4), (b << 3) | (b >> 2), 255]
def color(b, o, cuatro):
    c0 = b[o] | (b[o + 1] << 8); c1 = b[o + 2] | (b[o + 3] << 8)
    idx = b[o + 4] | (b[o + 5] << 8) | (b[o + 6] << 16) | (b[o + 7] << 24)
    p0, p1 = c565(c0), c565(c1)
    if cuatro or c0 > c1:
        p2 = [(2 * p0[k] + p1[k]) // 3 for k in range(3)] + [255]; p3 = [(p0[k] + 2 * p1[k]) // 3 for k in range(3)] + [255]
    else:
        p2 = [(p0[k] + p1[k]) // 2 for k in range(3)] + [255]; p3 = [0, 0, 0, 0]
    pal = [p0, p1, p2, p3]
    return [pal[(idx >> (2 * i)) & 3][:] for i in range(16)]
def alfa(b):
    a0, a1 = b[0], b[1]; pal = [a0, a1] + [0] * 6
    if a0 > a1:
        for i in range(1, 7): pal[1 + i] = ((7 - i) * a0 + i * a1) // 7
    else:
        for i in range(1, 5): pal[1 + i] = ((5 - i) * a0 + i * a1) // 5
        pal[6], pal[7] = 0, 255
    bits = int.from_bytes(bytes(b[2:8]), "little")
    return [pal[(bits >> (3 * i)) & 7] for i in range(16)]
def decodificar(d, w, h, tam, off, fmt):
    bx, by = (w + 3) // 4, (h + 3) // 4; pitch, alto = (bx + 31) & ~31, (by + 31) & ~31
    if fmt == 3 or tam >= pitch * alto * 16: bpb = 16
    elif tam >= pitch * alto * 8: bpb = 8
    else: return None
    if off + tam > len(d): return None
    log2 = 4 if bpb == 16 else 3; img = bytearray(w * h * 4)
    for y in range(by):
        for x in range(bx):
            o = off + tiled(x, y, pitch, log2); blk = bytearray(bpb)
            blk[0::2] = d[o + 1:o + bpb:2]; blk[1::2] = d[o:o + bpb:2]
            if bpb == 8: px = color(blk, 0, False)
            else:
                px = color(blk, 8, True); a = alfa(blk)
                for i in range(16): px[i][3] = a[i]
            for i in range(16):
                xx, yy = x * 4 + (i & 3), y * 4 + (i >> 2)
                if xx < w and yy < h: p = (yy * w + xx) * 4; img[p:p + 4] = bytes(px[i])
    return img
def png(ruta, w, h, rgba):
    raw = b"".join(b"\x00" + bytes(rgba[y * w * 4:(y + 1) * w * 4]) for y in range(h))
    ch = lambda t, x: struct.pack(">I", len(x)) + t + x + struct.pack(">I", zlib.crc32(t + x) & 0xFFFFFFFF)
    open(ruta, "wb").write(b"\x89PNG\r\n\x1a\n" + ch(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)) + ch(b"IDAT", zlib.compress(raw, 6)) + ch(b"IEND", b""))
d = zlib.decompress(open(src, "rb").read()[4:]); base = os.path.splitext(os.path.basename(src))[0]
ni, oi = u16(d, 0), u32(d, 8)
for k in range(ni):
    e = oi + k * 0x38; fmt, iid = u32(d, e), u16(d, e + 4)
    w, h, tam, off = u32(d, e + 0x20), u32(d, e + 0x24), u32(d, e + 0x28), u32(d, e + 0x2C)
    if max(w, h) < MIN: continue
    rgba = decodificar(d, w, h, tam, off, fmt)
    if rgba: png(os.path.join(dst, f"{base}_{iid}_{w}x{h}.png"), w, h, rgba)
print(base, "listo")
