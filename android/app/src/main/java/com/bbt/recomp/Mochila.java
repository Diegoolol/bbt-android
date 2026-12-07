package com.bbt.recomp;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;

/**
 * Mochila y mascota propias en LittleGuyAnims.baf:
 *  - mochila: un cuadro 9 en el hueco de la espalda (sprites 58 reposo y 843 movimiento), copia del cuadro 1 (mochila
 *    cohete) apuntando a un sprite nuevo con una imagen nueva;
 *  - mascota: una capa más en el sprite raíz (kMainClip, sprite 0) con un cambio en cada uno de sus cuadros, siempre en
 *    el mismo sitio, con un sprite nuevo (clip kBbtMascota) que muestra otra imagen nueva. Al ir en el raíz sigue al
 *    personaje sin girar con sus poses; el runtime la enseña u oculta en cada personaje por el nombre del clip.
 * Las imágenes son marcadores DXT5 lisos de 128x128 (magenta la mochila, cian la mascota; con un solo color el orden de
 * la Xbox da igual) que el runtime sustituye por los PNG de texturas/ con el nombre de su hash. El .baf se reconstruye
 * con su misma estructura: tablas, datos de imagen (movidos un múltiplo de 0x1000) y capas y cambios, con todas las
 * posiciones ajustadas.
 */
final class Mochila {
    static final int CUADRO = 9, LADO = 128;
    static final float MASCOTA_X = -750f, MASCOTA_Y = -1150f, MASCOTA_ESCALA = 0.8f;
    private static final int TAM = 0x4000, IMG = 0x38, SPR = 12, CLIP = 0x44, CAMBIO = 0x24;
    private static final int[] ESPALDA = {58, 843};
    private static final float[] IDENTIDAD = {1, 0, 0, 0, 1, 0};

    private Mochila() {}

    static long hashMochila() { return hashColor(0xFF, 0x00, 0xFF); }
    static long hashMascota() { return hashColor(0x00, 0xFF, 0xFF); }
    static String nombreTextura() { return String.format(Locale.ROOT, "%016X.png", hashMochila()); }
    static String nombreTexturaMascota() { return String.format(Locale.ROOT, "%016X.png", hashMascota()); }

    /** Hash de un marcador liso tal como lo ve el runtime: 128x128 RGBA. */
    private static long hashColor(int r, int g, int b) {
        byte[] px = new byte[LADO * LADO * 4];
        for (int i = 0; i < px.length; i += 4) {
            px[i] = (byte) r; px[i + 1] = (byte) g; px[i + 2] = (byte) b; px[i + 3] = (byte) 0xFF;
        }
        return Xxh3.hash64(px);
    }

    /** El .baf descomprimido -> con mochila y mascota. Lanza IllegalArgumentException si no encaja. */
    static byte[] parchear(byte[] d) {
        final int ni = u16(d, 0), ns = u16(d, 2), nc = u16(d, 4);
        final int oi = u32(d, 8), osp = u32(d, 12), oc = u32(d, 16);
        if (oi != 0x28 || osp != oi + ni * IMG || oc != osp + ns * SPR)
            throw new IllegalArgumentException("estructura de tablas inesperada");
        byte[][] img = new byte[ni][], spr = new byte[ns][];
        Map<Integer, Integer> idxImg = new HashMap<>(), idxSpr = new HashMap<>();
        int maxId = 0;
        for (int k = 0; k < ni; k++) {
            img[k] = Arrays.copyOfRange(d, oi + k * IMG, oi + (k + 1) * IMG);
            idxImg.put(u16(img[k], 4), k); maxId = Math.max(maxId, u16(img[k], 4));
        }
        for (int k = 0; k < ns; k++) {
            spr[k] = Arrays.copyOfRange(d, osp + k * SPR, osp + (k + 1) * SPR);
            idxSpr.put(u16(spr[k], 0), k); maxId = Math.max(maxId, u16(spr[k], 0));
        }
        final int pos0 = u32(img[0], 0x2C);
        int fin = 0;
        for (byte[] e : img) fin = Math.max(fin, u32(e, 0x2C) + u32(e, 0x28));
        if (pos0 != oc + nc * CLIP) throw new IllegalArgumentException("los datos de imagen no empiezan tras los clips");
        int[][] previo = new int[ESPALDA.length][];
        for (int k = 0; k < ESPALDA.length; k++) {
            Integer i = idxSpr.get(ESPALDA[k]);
            if (i == null) throw new IllegalArgumentException("no está el sprite " + ESPALDA[k]);
            previo[k] = capaUnica(d, spr[i]);
            if (previo[k][2] != 9 || u16(spr[i], 2) != 9)
                throw new IllegalArgumentException("el sprite " + ESPALDA[k] + " no tiene 9 cuadros (¿ya tiene la mochila?)");
        }
        Integer iRaiz = idxSpr.get(0);
        if (iRaiz == null) throw new IllegalArgumentException("no está el sprite raíz");
        final byte[] raiz = spr[iRaiz];
        final int cuadrosRaiz = u16(raiz, 2), capasRaiz = u32(raiz, 4), plRaiz = u32(raiz, 8);
        if (capasRaiz < 1 || plRaiz < fin) throw new IllegalArgumentException("sprite raíz inesperado");
        Integer sCohete = idxSpr.get(u16(d, previo[0][1] + CAMBIO + 2));
        if (sCohete == null) throw new IllegalArgumentException("cuadro 1 de la espalda inesperado");
        Integer iCohete = idxImg.get(u16(d, capaUnica(d, spr[sCohete])[1] + 2));
        if (iCohete == null) throw new IllegalArgumentException("imagen de la mochila cohete no encontrada");
        final int idImgM = maxId + 1, idSprM = maxId + 2, idImgP = maxId + 3, idSprP = maxId + 4;

        final int tablasFin = 0x28 + (ni + 2) * IMG + (ns + 2) * SPR + (nc + 1) * CLIP;
        int d1 = 0;
        while (pos0 + d1 < tablasFin) d1 += 0x1000;
        final int d2 = d1 + 2 * TAM;
        for (byte[] e : img) put32(e, 0x2C, u32(e, 0x2C) + d1);
        byte[] nuevaM = imagen(img[iCohete], idImgM, fin + d1), nuevaP = imagen(img[iCohete], idImgP, fin + d1 + TAM);

        Buf r = new Buf(Arrays.copyOfRange(d, fin, d.length));
        Set<Integer> hechas = new HashSet<>();
        for (byte[] e : spr) {
            int nl = u32(e, 4), pl = u32(e, 8);
            if (nl == 0) continue;
            if (pl < fin) throw new IllegalArgumentException("capas fuera de sitio");
            put32(e, 8, pl + d2);
            for (int l = 0; l < nl; l++) {
                int o = pl + l * 8 - fin;
                if (!hechas.add(o)) continue;
                int pc = u32(r.b, o + 4);
                if (pc < fin) throw new IllegalArgumentException("cambios fuera de sitio");
                put32(r.b, o + 4, pc + d2);
            }
        }
        final int baseResto = fin + d2;
        for (int k = 0; k < ESPALDA.length; k++) {   // cuadro 9: copia del 1 apuntando a la mochila propia
            byte[] e = spr[idxSpr.get(ESPALDA[k])];
            int pl = previo[k][0], pc = previo[k][1], nch = previo[k][2];
            byte[] viejos = Arrays.copyOfRange(d, pc, pc + nch * CAMBIO);
            byte[] c9 = Arrays.copyOfRange(viejos, CAMBIO, 2 * CAMBIO);
            put16(c9, 0, CUADRO); put16(c9, 2, idSprM);
            r.alinear();
            int nuevoPc = baseResto + r.n;
            r.add(viejos); r.add(c9);
            put16(r.b, pl - fin, u16(d, pl)); put16(r.b, pl - fin + 2, nch + 1); put32(r.b, pl - fin + 4, nuevoPc);
            put16(e, 2, 10);
        }
        // Raíz: una capa más con la mascota en todos sus cuadros, siempre en el mismo sitio
        r.alinear();
        final int pcm = baseResto + r.n;
        final float[] mm = {MASCOTA_ESCALA, 0, MASCOTA_X, 0, MASCOTA_ESCALA, MASCOTA_Y};
        for (int k = 0; k < cuadrosRaiz; k++) r.add(cambio(k, idSprP, 0x01, mm));
        byte[] capas = Arrays.copyOfRange(r.b, plRaiz - fin, plRaiz - fin + capasRaiz * 8);
        int profMax = 0;
        for (int l = 0; l < capasRaiz; l++) profMax = Math.max(profMax, u16(capas, l * 8));
        r.alinear();
        final int plN = baseResto + r.n;
        r.add(capas);
        byte[] capa = new byte[8];
        put16(capa, 0, profMax + 2); put16(capa, 2, cuadrosRaiz); put32(capa, 4, pcm);
        r.add(capa);
        put32(raiz, 4, capasRaiz + 1); put32(raiz, 8, plN);
        byte[] sprM = spriteImagen(r, baseResto, idSprM, idImgM), sprP = spriteImagen(r, baseResto, idSprP, idImgP);
        byte[] clipP = new byte[CLIP];
        put32(clipP, 0, idSprP);
        byte[] nombre = "kBbtMascota".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(nombre, 0, clipP, 4, nombre.length);

        final int datos0 = pos0 + d1;
        byte[] out = new byte[datos0 + (fin - pos0) + 2 * TAM + r.n];
        System.arraycopy(d, 0, out, 0, 0x28);
        put16(out, 0, ni + 2); put16(out, 2, ns + 2); put16(out, 4, nc + 1);
        final int nOsp = 0x28 + (ni + 2) * IMG, nOc = nOsp + (ns + 2) * SPR;
        put32(out, 8, 0x28); put32(out, 12, nOsp); put32(out, 16, nOc);
        int p = 0x28;
        for (byte[] e : img) { System.arraycopy(e, 0, out, p, IMG); p += IMG; }
        System.arraycopy(nuevaM, 0, out, p, IMG); p += IMG;
        System.arraycopy(nuevaP, 0, out, p, IMG); p += IMG;
        for (byte[] e : spr) { System.arraycopy(e, 0, out, p, SPR); p += SPR; }
        System.arraycopy(sprM, 0, out, p, SPR); p += SPR;
        System.arraycopy(sprP, 0, out, p, SPR); p += SPR;
        System.arraycopy(d, oc, out, p, nc * CLIP); p += nc * CLIP;
        System.arraycopy(clipP, 0, out, p, CLIP);
        System.arraycopy(d, pos0, out, datos0, fin - pos0);
        p = datos0 + (fin - pos0);
        rellenar(out, p, 0xF81F);
        rellenar(out, p + TAM, 0x07FF);
        System.arraycopy(r.b, 0, out, p + 2 * TAM, r.n);
        int malos = fueraDeSitio(out, pos0 % 0x1000);
        if (malos != 0) throw new IllegalStateException(malos + " posiciones fuera de sitio al releer");
        return out;
    }

    /** Prefijo de 4 bytes con el tamaño (big-endian, como el original) + zlib. */
    static byte[] comprimir(byte[] d) {
        Deflater z = new Deflater(9);
        z.setInput(d);
        z.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream(d.length / 4);
        byte[] cab = new byte[4];
        put32(cab, 0, d.length);
        out.write(cab, 0, 4);
        byte[] buf = new byte[1 << 16];
        while (!z.finished()) { int n = z.deflate(buf); out.write(buf, 0, n); }
        z.end();
        return out.toByteArray();
    }

    private static byte[] imagen(byte[] modelo, int id, int pos) {
        byte[] n = modelo.clone();
        put16(n, 4, id);
        put32(n, 0x20, LADO); put32(n, 0x24, LADO); put32(n, 0x28, TAM); put32(n, 0x2C, pos);
        return n;
    }

    private static byte[] cambio(int cuadro, int sym, int ctrl, float[] m) {
        byte[] c = new byte[CAMBIO];
        put16(c, 0, cuadro); put16(c, 2, sym);
        c[4] = (byte) ctrl; c[5] = c[6] = c[7] = (byte) 0xCD;
        c[8] = c[9] = c[10] = c[11] = (byte) 0xFF;
        for (int i = 0; i < 6; i++) put32(c, 12 + i * 4, Float.floatToIntBits(m[i]));
        return c;
    }

    /** Sprite de 1 cuadro y 1 capa que pone una imagen sin moverla; devuelve su entrada de la tabla de sprites. */
    private static byte[] spriteImagen(Buf r, int baseResto, int id, int imagen) {
        r.alinear();
        final int p = baseResto + r.n;
        byte[] capa = new byte[8];
        put16(capa, 0, 1); put16(capa, 2, 1); put32(capa, 4, p + 8);
        r.add(capa);
        r.add(cambio(0, imagen, 0x00, IDENTIDAD));
        byte[] e = new byte[SPR];
        put16(e, 0, id); put16(e, 2, 1); put32(e, 4, 1); put32(e, 8, p);
        return e;
    }

    /** Marcador DXT5 liso (todos los bloques iguales, con los bytes volteados de dos en dos como en la Xbox). */
    private static void rellenar(byte[] out, int p, int color565) {
        final byte hi = (byte) (color565 >>> 8), lo = (byte) color565;
        final byte[] bloque = {(byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0, 0, 0, hi, lo, hi, lo, 0, 0, 0, 0};
        for (int i = 0; i < TAM; i += 16) System.arraycopy(bloque, 0, out, p + i, 16);
    }

    private static int fueraDeSitio(byte[] o, int alin) {
        int ni = u16(o, 0), ns = u16(o, 2), osp = u32(o, 12), malos = 0;
        for (int k = 0; k < ns; k++) {
            int e = osp + k * SPR, nl = u32(o, e + 4), pl = u32(o, e + 8);
            for (int l = 0; l < nl; l++) {
                int pc = u32(o, pl + l * 8 + 4), nch = u16(o, pl + l * 8 + 2);
                if (pc <= 0 || (long) pc + (long) nch * CAMBIO > o.length) malos++;
            }
        }
        for (int k = 0; k < ni; k++) {
            int e = 0x28 + k * IMG, pos = u32(o, e + 0x2C);
            if (pos % 0x1000 != alin || (long) pos + u32(o, e + 0x28) > o.length) malos++;
        }
        return malos;
    }

    private static int[] capaUnica(byte[] d, byte[] e) {
        if (u32(e, 4) != 1) throw new IllegalArgumentException("sprite " + u16(e, 0) + " con más de una capa");
        int pl = u32(e, 8);
        return new int[]{pl, u32(d, pl + 4), u16(d, pl + 2)};
    }

    private static final class Buf {
        byte[] b; int n;
        Buf(byte[] ini) { b = Arrays.copyOf(ini, ini.length + 8192); n = ini.length; }
        void asegurar(int m) { if (n + m > b.length) b = Arrays.copyOf(b, Math.max(b.length * 2, n + m)); }
        void add(byte[] x) { asegurar(x.length); System.arraycopy(x, 0, b, n, x.length); n += x.length; }
        void alinear() { while (n % 4 != 0) { asegurar(1); b[n++] = 0; } }
    }

    private static int u16(byte[] d, int o) { return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF); }
    private static int u32(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16) | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
    }
    private static void put16(byte[] d, int o, int v) { d[o] = (byte) (v >>> 8); d[o + 1] = (byte) v; }
    private static void put32(byte[] d, int o, int v) {
        d[o] = (byte) (v >>> 24); d[o + 1] = (byte) (v >>> 16); d[o + 2] = (byte) (v >>> 8); d[o + 3] = (byte) v;
    }
}
