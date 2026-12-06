package com.bbt.recomp;

/**
 * XXH3 de 64 bits (semilla 0, secreto por defecto) para entradas de más de 240 bytes: el mismo hash que usa el
 * renderizador nativo (XXH3_64bits) para nombrar las texturas. Sin nada de Android.
 */
final class Xxh3 {
    private static final long P32_1 = 0x9E3779B1L, P32_2 = 0x85EBCA77L, P32_3 = 0xC2B2AE3DL;
    private static final long P64_1 = 0x9E3779B185EBCA87L, P64_2 = 0xC2B2AE3D27D4EB4FL, P64_3 = 0x165667B19E3779F9L,
            P64_4 = 0x85EBCA77C2B2AE63L, P64_5 = 0x27D4EB2F165667C5L;
    private static final byte[] SECRETO = hex(
            "b8fe6c3923a44bbe7c01812cf721ad1cded46de9839097db7240a4a4b7b3671fcb79e64eccc0e578825ad07dccff7221b8084674f743248ee03590e6813a264c3c2852bb91c300cb88d0658b1b532ea371644897a20df94e3819ef46a9deacd8a8fa763fe39c343ff9dcbbc7c70b4f1d8a51e04bcdb45931c89f7ec9d9787364eac5ac8334d3ebc3c581a0fffa1363eb170ddd51b7f0da49d316552629d4689e2b16be587d47a1fc8ff8b8d17ad031ce45cb3a8f95160428afd7fbcabb4b407e");
    private static final int STRIPE = 64, RONDAS = (SECRETO.length - STRIPE) / 8, BLOQUE = STRIPE * RONDAS;

    private Xxh3() {}

    static long hash64(byte[] d) {
        final int len = d.length;
        if (len <= 240) throw new IllegalArgumentException("solo entradas de más de 240 bytes");
        long[] acc = {P32_3, P64_1, P64_2, P64_3, P64_4, P32_2, P64_5, P32_1};
        final int bloques = (len - 1) / BLOQUE;
        for (int b = 0; b < bloques; b++) {
            for (int s = 0; s < RONDAS; s++) acumular(acc, d, b * BLOQUE + s * STRIPE, s * 8);
            mezclar(acc);
        }
        final int stripes = ((len - 1) - BLOQUE * bloques) / STRIPE;
        for (int s = 0; s < stripes; s++) acumular(acc, d, bloques * BLOQUE + s * STRIPE, s * 8);
        acumular(acc, d, len - STRIPE, SECRETO.length - STRIPE - 7);
        long r = len * P64_1;
        for (int i = 0; i < 4; i++)
            r += mulFold(acc[2 * i] ^ leer(SECRETO, 11 + 16 * i), acc[2 * i + 1] ^ leer(SECRETO, 11 + 16 * i + 8));
        r ^= r >>> 37;
        r *= 0x165667919E3779F9L;
        return r ^ (r >>> 32);
    }

    private static void acumular(long[] acc, byte[] d, int off, int sec) {
        for (int i = 0; i < 8; i++) {
            long v = leer(d, off + 8 * i), k = v ^ leer(SECRETO, sec + 8 * i);
            acc[i ^ 1] += v;
            acc[i] += (k & 0xFFFFFFFFL) * (k >>> 32);
        }
    }

    private static void mezclar(long[] acc) {
        for (int i = 0; i < 8; i++) {
            long a = acc[i];
            a ^= a >>> 47;
            a ^= leer(SECRETO, SECRETO.length - STRIPE + 8 * i);
            acc[i] = a * P32_1;
        }
    }

    /** Producto de 128 bits sin signo, plegado: parte baja XOR parte alta. */
    private static long mulFold(long a, long b) {
        long aLo = a & 0xFFFFFFFFL, aHi = a >>> 32, bLo = b & 0xFFFFFFFFL, bHi = b >>> 32;
        long ll = aLo * bLo, hl = aHi * bLo, lh = aLo * bHi, hh = aHi * bHi;
        long cruz = (ll >>> 32) + (hl & 0xFFFFFFFFL) + lh;
        long alto = (hl >>> 32) + (cruz >>> 32) + hh;
        long bajo = (cruz << 32) | (ll & 0xFFFFFFFFL);
        return bajo ^ alto;
    }

    private static long leer(byte[] d, int o) {
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (d[o + i] & 0xFFL);
        return v;
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }
}
