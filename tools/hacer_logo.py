from PIL import Image, ImageDraw, ImageFont
import os, subprocess

# ---- Opciones ----
TITULO_MAYUSCULAS = False          # True = "BBT PARA ANDROID"
FAMILIA = "Montserrat"

ORIG = os.path.expanduser("~/bbtrex/assets/GameData/Textures/XBLA_Logo.xpr")
W, H, OFF, PITCH = 1280, 720, 0x800, 1280 * 2

def fuente(tam, estilo="Bold"):
    try:
        ruta = subprocess.run(["fc-match", "-f", "%{file}", f"{FAMILIA}:style={estilo}"],
                              capture_output=True, text=True).stdout.strip()
        return ImageFont.truetype(ruta, tam)
    except (OSError, FileNotFoundError):
        print("aviso: no se encontró", FAMILIA, estilo)
        return ImageFont.load_default()

def diseno_propio():
    img = Image.new("RGBA", (W, H), (34, 34, 38, 255))
    d = ImageDraw.Draw(img)
    titulo = "BBT PARA ANDROID" if TITULO_MAYUSCULAS else "BBT para Android"
    gris = (150, 150, 155, 255)
    textos = (
        (titulo, fuente(80, "Bold"), 270, (236, 236, 236, 255)),
        ("port hecho por Curved", fuente(36, "Medium"), 375, (158, 211, 154, 255)),
        ("BattleBlock Theater, sus archivos, gráficos e ilustraciones son propiedad",
         fuente(19, "Regular"), 618, gris),
        ("de The Behemoth y Microsoft. Proyecto no oficial: no poseo ninguno de sus derechos.",
         fuente(19, "Regular"), 646, gris),
    )
    for texto, f, y, color in textos:
        ancho = d.textlength(texto, font=f)
        d.text(((W - ancho) / 2, y), texto, font=f, fill=color)
    return img

src = os.path.expanduser("~/bbt_logo/mi_logo.png")
if os.path.exists(src):
    img = Image.open(src).convert("RGBA").resize((W, H), Image.LANCZOS)
    print("usando tu imagen:", src)
else:
    img = diseno_propio()
    print("usando el diseño propio")
img.save("logo_nuevo_vista_previa.png")

# Tramado ordenado 4x4 para pasar de 8 a 4 bits por canal sin escalones.
BAYER = [[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]]
def q(v, x, y):
    return min(15, max(0, int((v + (BAYER[y & 3][x & 3] / 16.0 - 0.5) * 17) / 17 + 0.5)))

data = bytearray(open(ORIG, "rb").read())        # conserva cabecera y relleno originales
px = img.load()
for y in range(H):
    fila = OFF + y * PITCH
    for x in range(W):
        r, g, b, a = px[x, y]
        v = (q(a, x, y) << 12) | (q(r, x, y) << 8) | (q(g, x, y) << 4) | q(b, x, y)   # ARGB 4444
        data[fila + 2 * x] = v >> 8                # big-endian, como el original
        data[fila + 2 * x + 1] = v & 0xFF
open("XBLA_Logo.xpr", "wb").write(data)
print("generado XBLA_Logo.xpr:", len(data), "bytes")
