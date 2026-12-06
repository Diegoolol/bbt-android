package com.bbt.recomp;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Cabezas personalizadas: catálogo de las cabezas del juego leído de GameData/AnimFiles/LittleGuyAnims.baf, con el
 * mismo hash que da a cada textura el renderizador nativo (XXH3 de los píxeles RGBA), y las imágenes de reemplazo de
 * files/texturas_reemplazo. Sin nada de Android, para poder probarlo en el PC.
 *
 * Formato del .baf (big-endian, tras 4 bytes de tamaño y zlib): u16 imágenes, u16 sprites, u16 clips; u32 tabla de
 * imágenes (0x38 bytes c/u: id en +4, ancho/alto/tamaño/desplazamiento en +0x20; DXT de Xbox 360, tiled y 8in16),
 * u32 tabla de sprites (12 bytes: id, cuadros, capas, puntero a las capas), u32 tabla de clips (id + nombre de 64).
 * Capa: u16 cuadro, u16 nº de cambios, u32 puntero a cambios de 0x24 bytes (u16 cuadro, u16 símbolo; 0 = vacío).
 * La cabeza del prisionero es kHeadClip: cuadros 0-3 = formas (círculo, triángulo, cuadrado, cilindro) y encima el
 * clip de caras de esa forma, con una cara por cuadro; kSpecialFaceClip son las especiales. Solo se ofrecen las
 * cabezas de una sola imagen fija: las de varias capas o animadas no se pueden cambiar con una imagen.
 */
final class Cabezas {
    static final String REEMPLAZO = "texturas_reemplazo", SUFIJO = "_personalizada.png";
    static final String ARCHIVO = "GameData/AnimFiles/LittleGuyAnims.baf";
    /** Grupos en el orden de la pantalla: 0 formas, 1-4 caras de cada forma, 5 especiales. */
    static final int FORMAS = 0, ESPECIALES = 5, GRUPOS = 6;
    private static final String[][] CLIPS = {{"kSphereFaceClip"}, {"kTriFaceClip"}, {"kBlockFaceClip"},
            {"kCylinderFaceClip"}, {"kSpecialFaceClip"}};

    static final class Cabeza {
        final int grupo, cuadro, ancho, alto;
        final String hash;        // 16 cifras en mayúsculas, como el nombre que usa el juego
        final int[] argb;         // la imagen original (para la miniatura)
        File reemplazo;           // la imagen puesta, o null

        Cabeza(int grupo, int cuadro, int ancho, int alto, String hash, int[] argb) {
            this.grupo = grupo;
            this.cuadro = cuadro;
            this.ancho = ancho;
            this.alto = alto;
            this.hash = hash;
            this.argb = argb;
        }
    }

    private Cabezas() {}

    // ---------------------------------------------------------------- catálogo

    /** Lee las cabezas del .baf del juego y busca sus reemplazos en base/texturas_reemplazo. */
    static List<Cabeza> leer(File baf, File base) throws IOException {
        List<Cabeza> lista = catalogo(descomprimir(baf));
        for (Cabeza c : lista) c.reemplazo = reemplazo(base, c.hash);
        return lista;
    }

    static byte[] descomprimir(File baf) throws IOException {
        byte[] crudo;
        try (InputStream in = new FileInputStream(baf)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream((int) Math.min(Integer.MAX_VALUE, baf.length()));
            byte[] buf = new byte[1 << 16];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            crudo = b.toByteArray();
        }
        if (crudo.length < 6) throw new IOException("baf corto");
        int tam = u32(crudo, 0);
        if (tam <= 0 || tam > (256 << 20)) throw new IOException("tamaño no válido");
        byte[] d = new byte[tam];
        Inflater inf = new Inflater();
        try {
            inf.setInput(crudo, 4, crudo.length - 4);
            int n = 0;
            while (n < tam && !inf.finished()) {
                int r = inf.inflate(d, n, tam - n);
                if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                n += r;
            }
            if (n != tam) throw new IOException("zlib incompleto");
        } catch (DataFormatException e) {
            throw new IOException(e);
        } finally {
            inf.end();
        }
        return d;
    }

    private static final class Img {
        final int w, h, tam, off;
        Img(int w, int h, int tam, int off) { this.w = w; this.h = h; this.tam = tam; this.off = off; }
    }

    private static final class Sprite {
        final int cuadros;
        final int[][] capas;   // por capa: pares cuadro, símbolo
        Sprite(int cuadros, int[][] capas) { this.cuadros = cuadros; this.capas = capas; }
    }

    private static final class Baf {
        final Map<Integer, Img> imgs = new HashMap<>();
        final Map<Integer, Sprite> sprites = new HashMap<>();
        final Map<String, Integer> clips = new HashMap<>();
    }

    private static Baf leerEstructura(byte[] d) {
        Baf b = new Baf();
        int ni = u16(d, 0), ns = u16(d, 2), nc = u16(d, 4);
        int oi = u32(d, 8), os = u32(d, 12), oc = u32(d, 16);
        for (int k = 0; k < ni; k++) {
            int e = oi + k * 0x38;
            b.imgs.put(u16(d, e + 4), new Img(u32(d, e + 0x20), u32(d, e + 0x24), u32(d, e + 0x28), u32(d, e + 0x2C)));
        }
        for (int k = 0; k < ns; k++) {
            int e = os + k * 12;
            int id = u16(d, e), cuadros = u16(d, e + 2), ncapas = u32(d, e + 4), p = u32(d, e + 8);
            int[][] capas = new int[ncapas][];
            for (int j = 0; j < ncapas; j++) {
                int nobj = u16(d, p + j * 8 + 2), op = u32(d, p + j * 8 + 4);
                int[] c = new int[nobj * 2];
                for (int q = 0; q < nobj; q++) {
                    c[2 * q] = u16(d, op + q * 0x24);
                    c[2 * q + 1] = u16(d, op + q * 0x24 + 2);
                }
                capas[j] = c;
            }
            b.sprites.put(id, new Sprite(cuadros, capas));
        }
        for (int k = 0; k < nc; k++) {
            int e = oc + k * 0x44, fin = e + 4;
            while (fin < e + 0x44 && d[fin] != 0) fin++;
            b.clips.put(new String(d, e + 4, fin - e - 4, java.nio.charset.StandardCharsets.ISO_8859_1), u32(d, e));
        }
        return b;
    }

    /** Símbolo de una capa en el cuadro n (0 si está vacía). */
    private static int activo(int[] capa, int n) {
        int s = 0;
        for (int q = 0; q < capa.length; q += 2) {
            if (capa[q] <= n) s = capa[q + 1];
            else break;
        }
        return s;
    }

    /** Todas las imágenes que puede mostrar un símbolo (en cualquier cuadro). */
    private static void imagenes(Baf b, int s, Set<Integer> vistos, List<Integer> out) {
        if (b.imgs.containsKey(s)) {
            if (!out.contains(s)) out.add(s);
            return;
        }
        Sprite sp = b.sprites.get(s);
        if (sp == null || !vistos.add(s)) return;
        for (int[] capa : sp.capas)
            for (int q = 1; q < capa.length; q += 2)
                if (capa[q] != 0) imagenes(b, capa[q], vistos, out);
    }

    private static List<Integer> imagenes(Baf b, int s) {
        List<Integer> out = new ArrayList<>();
        imagenes(b, s, new HashSet<>(), out);
        return out;
    }

    private static boolean animado(Baf b, int s, Set<Integer> vistos) {
        Sprite sp = b.sprites.get(s);
        if (sp == null || b.imgs.containsKey(s) || !vistos.add(s)) return false;
        if (sp.cuadros > 1) return true;
        for (int[] capa : sp.capas)
            for (int q = 1; q < capa.length; q += 2)
                if (capa[q] != 0 && animado(b, capa[q], vistos)) return true;
        return false;
    }

    static List<Cabeza> catalogo(byte[] d) {
        Baf b = leerEstructura(d);
        List<Cabeza> out = new ArrayList<>();
        Integer cab = b.clips.get("kHeadClip");
        Sprite cabeza = cab != null ? b.sprites.get(cab) : null;
        if (cabeza == null || cabeza.capas.length == 0) return out;
        Set<Integer> formas = new HashSet<>();
        for (int n = 0; n < 4; n++) {
            int s = activo(cabeza.capas[0], n);
            List<Integer> ims = s != 0 ? imagenes(b, s) : new ArrayList<>();
            if (ims.size() != 1) continue;
            formas.add(ims.get(0));
            agregar(b, d, out, FORMAS, n, ims.get(0));
        }
        for (int g = 0; g < CLIPS.length; g++) {
            Integer sid = b.clips.get(CLIPS[g][0]);
            Sprite sp = sid != null ? b.sprites.get(sid) : null;
            if (sp == null) continue;
            for (int n = 0; n < sp.cuadros; n++) {
                List<Integer> simbolos = new ArrayList<>();
                for (int[] capa : sp.capas) {
                    int s = activo(capa, n);
                    if (s == 0 || formas.contains(s)) continue;
                    List<Integer> ims = imagenes(b, s);
                    if (!ims.isEmpty() && formas.containsAll(ims)) continue;   // la forma de debajo
                    simbolos.add(s);
                }
                if (simbolos.size() != 1 || animado(b, simbolos.get(0), new HashSet<>())) continue;
                List<Integer> ims = imagenes(b, simbolos.get(0));
                if (ims.size() == 1) agregar(b, d, out, g + 1, n, ims.get(0));
            }
        }
        return out;
    }

    private static void agregar(Baf b, byte[] d, List<Cabeza> out, int grupo, int cuadro, int id) {
        Img im = b.imgs.get(id);
        byte[] rgba = im != null ? decodificar(d, im) : null;
        if (rgba == null) return;
        int[] argb = new int[im.w * im.h];
        for (int i = 0; i < argb.length; i++)
            argb[i] = ((rgba[4 * i + 3] & 0xFF) << 24) | ((rgba[4 * i] & 0xFF) << 16) | ((rgba[4 * i + 1] & 0xFF) << 8)
                    | (rgba[4 * i + 2] & 0xFF);
        out.add(new Cabeza(grupo, cuadro, im.w, im.h, String.format(Locale.ROOT, "%016X", Xxh3.hash64(rgba)), argb));
    }

    // ---------------------------------------------------------------- texturas de Xbox 360

    /** RGBA del nivel 0 (DXT1 o DXT5, tiled, 8in16), igual que el renderizador nativo; null si no se reconoce. */
    static byte[] decodificar(byte[] d, Img im) {
        int bx = (im.w + 3) / 4, by = (im.h + 3) / 4, pitch = (bx + 31) & ~31, alto = (by + 31) & ~31;
        int bpb;
        if (pitch * alto * 16 == im.tam) bpb = 16;
        else if (pitch * alto * 8 == im.tam) bpb = 8;
        else return null;
        if (im.off < 0 || (long) im.off + im.tam > d.length || im.w * im.h * 4 <= 240) return null;
        int log2 = bpb == 16 ? 4 : 3;
        byte[] img = new byte[im.w * im.h * 4];
        byte[] blk = new byte[16];
        int[][] px = new int[16][4];
        int[] a = new int[16];
        for (int y = 0; y < by; y++)
            for (int x = 0; x < bx; x++) {
                int o = im.off + offsetTiled(x, y, pitch, log2);
                for (int k = 0; k < bpb; k += 2) {   // 8in16
                    blk[k] = d[o + k + 1];
                    blk[k + 1] = d[o + k];
                }
                if (bpb == 8) {
                    color(blk, 0, false, px);
                } else {
                    color(blk, 8, true, px);
                    alfa(blk, a);
                    for (int i = 0; i < 16; i++) px[i][3] = a[i];
                }
                for (int i = 0; i < 16; i++) {
                    int xx = x * 4 + (i & 3), yy = y * 4 + (i >> 2);
                    if (xx >= im.w || yy >= im.h) continue;
                    int p = (yy * im.w + xx) * 4;
                    for (int c = 0; c < 4; c++) img[p + c] = (byte) px[i][c];
                }
            }
        return img;
    }

    /** texture_util::GetTiledOffset2D del SDK (x, y y pitch en bloques). */
    static int offsetTiled(int x, int y, int pitch, int log2) {
        pitch = (pitch + 31) & ~31;
        int macro = ((x >> 5) + (y >> 5) * (pitch >> 5)) << (log2 + 7);
        int micro = ((x & 7) + ((y & 0xE) << 2)) << log2;
        int off = macro + ((micro & ~15) << 1) + (micro & 15) + ((y & 1) << 4);
        return ((off & ~511) << 3) + ((y & 16) << 7) + ((off & 448) << 2)
                + (((((y & 8) >> 2) + (x >> 3)) & 3) << 6) + (off & 63);
    }

    private static void c565(int c, int[] o) {
        int r = (c >> 11) & 31, g = (c >> 5) & 63, b = c & 31;
        o[0] = (r << 3) | (r >> 2);
        o[1] = (g << 2) | (g >> 4);
        o[2] = (b << 3) | (b >> 2);
        o[3] = 255;
    }

    /** BcColor de native_textures.cpp. */
    private static void color(byte[] b, int o, boolean cuatro, int[][] px) {
        int c0 = (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8), c1 = (b[o + 2] & 0xFF) | ((b[o + 3] & 0xFF) << 8);
        long idx = (b[o + 4] & 0xFFL) | ((b[o + 5] & 0xFFL) << 8) | ((b[o + 6] & 0xFFL) << 16) | ((b[o + 7] & 0xFFL) << 24);
        int[][] pal = new int[4][4];
        c565(c0, pal[0]);
        c565(c1, pal[1]);
        if (cuatro || c0 > c1) {
            for (int k = 0; k < 3; k++) {
                pal[2][k] = (2 * pal[0][k] + pal[1][k]) / 3;
                pal[3][k] = (pal[0][k] + 2 * pal[1][k]) / 3;
            }
            pal[2][3] = pal[3][3] = 255;
        } else {
            for (int k = 0; k < 3; k++) {
                pal[2][k] = (pal[0][k] + pal[1][k]) / 2;
                pal[3][k] = 0;
            }
            pal[2][3] = 255;
            pal[3][3] = 0;
        }
        for (int i = 0; i < 16; i++) System.arraycopy(pal[(int) ((idx >> (2 * i)) & 3)], 0, px[i], 0, 4);
    }

    /** BcInterpolado de native_textures.cpp. */
    private static void alfa(byte[] b, int[] v) {
        int a0 = b[0] & 0xFF, a1 = b[1] & 0xFF;
        int[] pal = new int[8];
        pal[0] = a0;
        pal[1] = a1;
        if (a0 > a1) {
            for (int i = 1; i <= 6; i++) pal[1 + i] = ((7 - i) * a0 + i * a1) / 7;
        } else {
            for (int i = 1; i <= 4; i++) pal[1 + i] = ((5 - i) * a0 + i * a1) / 5;
            pal[6] = 0;
            pal[7] = 255;
        }
        long bits = 0;
        for (int k = 0; k < 6; k++) bits |= (b[2 + k] & 0xFFL) << (8 * k);
        for (int i = 0; i < 16; i++) v[i] = pal[(int) ((bits >> (3 * i)) & 7)];
    }

    private static int u16(byte[] d, int o) { return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF); }

    private static int u32(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16) | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
    }

    // ---------------------------------------------------------------- imágenes de reemplazo

    /** La imagen de reemplazo de ese hash (la primera por nombre si hubiera varias), o null. */
    static File reemplazo(File base, String hash) {
        File[] todos = deHash(base, hash);
        if (todos.length == 0) return null;
        java.util.Arrays.sort(todos, (x, y) -> x.getName().compareTo(y.getName()));
        return todos[0];
    }

    /** Dónde guardar la imagen nueva de ese hash (crea la carpeta). */
    static File destino(File base, String hash) {
        File dir = new File(base, REEMPLAZO);
        dir.mkdirs();
        return new File(dir, hash.toUpperCase(Locale.ROOT) + SUFIJO);
    }

    /** Quita todas las imágenes de ese hash: vuelve la original. Devuelve cuántas se han borrado. */
    static int quitar(File base, String hash) {
        int n = 0;
        for (File f : deHash(base, hash)) if (f.delete()) n++;
        return n;
    }

    /** PNG de texturas_reemplazo cuyo nombre empieza por el hash (sin distinguir mayúsculas), como los lee el juego. */
    private static File[] deHash(File base, String hash) {
        final String h = hash.toUpperCase(Locale.ROOT);
        File[] r = new File(base, REEMPLAZO).listFiles((dir, nombre) -> nombre.length() >= 16
                && nombre.substring(0, 16).toUpperCase(Locale.ROOT).equals(h)
                && nombre.toLowerCase(Locale.ROOT).endsWith(".png"));
        return r != null ? r : new File[0];
    }
}
