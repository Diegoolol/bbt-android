package com.bbt.recomp;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.Deflater;

/**
 * Mochila propia: añade al hueco de la espalda de LittleGuyAnims.baf (sprites 58 reposo y 843 movimiento) un cuadro 9
 * con una imagen nueva de 128x128. La imagen es un marcador DXT5 magenta liso (todos los bloques iguales, así que el
 * orden de la Xbox da igual); el runtime lo sustituye por el PNG de texturas/ cuyo nombre es el hash XXH3 de sus
 * píxeles. El .baf se reconstruye con su misma estructura: tablas de imágenes, sprites y clips; datos de imagen (se
 * mueven un múltiplo de 0x1000 para conservar su alineación); luego capas y cambios, con todas las posiciones
 * ajustadas. El cuadro 9 copia el 1 (mochila cohete) apuntando a un sprite nuevo que muestra la imagen nueva, que a su
 * vez copia el recuadro de la imagen de la mochila cohete, así sale en el mismo sitio.
 */
final class Mochila {
    static final int CUADRO = 9, LADO = 128;
    private static final int TAM = 0x4000, IMG = 0x38, SPR = 12, CLIP = 0x44, CAMBIO = 0x24;
    private static final int[] ESPALDA = {58, 843};

    private Mochila() {}

    /** Hash de la textura marcador tal como la ve el runtime: 128x128 RGBA (255, 0, 255, 255). */
    static long hashMarcador() {
        byte[] px = new byte[LADO * LADO * 4];
        for (int i = 0; i < px.length; i += 4) {
            px[i] = (byte) 0xFF; px[i + 1] = 0; px[i + 2] = (byte) 0xFF; px[i + 3] = (byte) 0xFF;
        }
        return Xxh3.hash64(px);
    }

    static String nombreTextura() { return String.format(Locale.ROOT, "%016X.png", hashMarcador()); }

    /** El .baf ya descomprimido -> el .baf (descomprimido) con el cuadro 9. Lanza IllegalArgumentException si no encaja. */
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
        // La imagen de la mochila cohete: espalda cuadro 1 -> su sprite -> su imagen
        Integer sCohete = idxSpr.get(u16(d, previo[0][1] + CAMBIO + 2));
        if (sCohete == null) throw new IllegalArgumentException("cuadro 1 de la espalda inesperado");
        Integer iCohete = idxImg.get(u16(d, capaUnica(d, spr[sCohete])[1] + 2));
        if (iCohete == null) throw new IllegalArgumentException("imagen de la mochila cohete no encontrada");
        final int idImg = maxId + 1, idSpr = maxId + 2;

        final int tablasFin = 0x28 + (ni + 1) * IMG + (ns + 1) * SPR + nc * CLIP;
        int d1 = 0;
        while (pos0 + d1 < tablasFin) d1 += 0x1000;
        final int d2 = d1 + TAM;
        for (byte[] e : img) put32(e, 0x2C, u32(e, 0x2C) + d1);
        byte[] nueva = img[iCohete].clone();
        put16(nueva, 4, idImg);
        put32(nueva, 0x20, LADO); put32(nueva, 0x24, LADO); put32(nueva, 0x28, TAM); put32(nueva, 0x2C, fin + d1);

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
        for (int k = 0; k < ESPALDA.length; k++) {   // cuadro 9: copia del 1 apuntando al sprite nuevo
            byte[] e = spr[idxSpr.get(ESPALDA[k])];
            int pl = previo[k][0], pc = previo[k][1], nch = previo[k][2];
            byte[] viejos = Arrays.copyOfRange(d, pc, pc + nch * CAMBIO);
            byte[] c9 = Arrays.copyOfRange(viejos, CAMBIO, 2 * CAMBIO);
            put16(c9, 0, CUADRO); put16(c9, 2, idSpr);
            r.alinear();
            int nuevoPc = baseResto + r.n;
            r.add(viejos); r.add(c9);
            put16(r.b, pl - fin, u16(d, pl)); put16(r.b, pl - fin + 2, nch + 1); put32(r.b, pl - fin + 4, nuevoPc);
            put16(e, 2, 10);
        }
        r.alinear();   // sprite nuevo: 1 cuadro, 1 capa, 1 cambio que pone la imagen sin moverla
        final int pCapa = baseResto + r.n;
        byte[] capa = new byte[8 + CAMBIO];
        put16(capa, 0, 1); put16(capa, 2, 1); put32(capa, 4, pCapa + 8);
        put16(capa, 8, 0); put16(capa, 10, idImg);
        capa[12] = 0; capa[13] = capa[14] = capa[15] = (byte) 0xCD;
        capa[16] = capa[17] = capa[18] = capa[19] = (byte) 0xFF;
        float[] m = {1, 0, 0, 0, 1, 0};
        for (int i = 0; i < 6; i++) put32(capa, 20 + i * 4, Float.floatToIntBits(m[i]));
        r.add(capa);
        byte[] nuevoSpr = new byte[SPR];
        put16(nuevoSpr, 0, idSpr); put16(nuevoSpr, 2, 1); put32(nuevoSpr, 4, 1); put32(nuevoSpr, 8, pCapa);

        final int datos0 = pos0 + d1;
        byte[] out = new byte[datos0 + (fin - pos0) + TAM + r.n];
        System.arraycopy(d, 0, out, 0, 0x28);
        put16(out, 0, ni + 1); put16(out, 2, ns + 1); put16(out, 4, nc);
        final int nOsp = 0x28 + (ni + 1) * IMG, nOc = nOsp + (ns + 1) * SPR;
        put32(out, 8, 0x28); put32(out, 12, nOsp); put32(out, 16, nOc);
        int p = 0x28;
        for (byte[] e : img) { System.arraycopy(e, 0, out, p, IMG); p += IMG; }
        System.arraycopy(nueva, 0, out, p, IMG); p += IMG;
        for (byte[] e : spr) { System.arraycopy(e, 0, out, p, SPR); p += SPR; }
        System.arraycopy(nuevoSpr, 0, out, p, SPR); p += SPR;
        System.arraycopy(d, oc, out, p, nc * CLIP);
        System.arraycopy(d, pos0, out, datos0, fin - pos0);
        p = datos0 + (fin - pos0);
        final byte[] bloque = {(byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0, 0, 0, (byte) 0xF8, 0x1F, (byte) 0xF8, 0x1F, 0, 0, 0, 0};
        for (int i = 0; i < TAM; i += 16) System.arraycopy(bloque, 0, out, p + i, 16);
        System.arraycopy(r.b, 0, out, p + TAM, r.n);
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

    /** {posición de la capa, posición de sus cambios, nº de cambios} de un sprite de una sola capa. */
    private static int[] capaUnica(byte[] d, byte[] e) {
        if (u32(e, 4) != 1) throw new IllegalArgumentException("sprite " + u16(e, 0) + " con más de una capa");
        int pl = u32(e, 8);
        return new int[]{pl, u32(d, pl + 4), u16(d, pl + 2)};
    }

    private static final class Buf {
        byte[] b; int n;
        Buf(byte[] ini) { b = Arrays.copyOf(ini, ini.length + 4096); n = ini.length; }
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
