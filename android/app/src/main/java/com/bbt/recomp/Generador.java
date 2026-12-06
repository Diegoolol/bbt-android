package com.bbt.recomp;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Playlists generadas para el editor, a partir de los niveles oficiales de un jugador del propio juego
 * (GameData/Playlists/Campaign1-8 y ChallengeSolo). Sin nada de Android, para poder probarlo en el PC; es la
 * misma lógica que tools/bbt_editor.py de las pruebas.
 *
 * - REMIX: niveles oficiales completos, adaptados al editor (gema -> fresa, sin estambre ni cosas de la
 *   historia) y la mitad en espejo.
 * - PIEZAS_*: niveles nuevos hechos con trozos cortos de los oficiales; cada trozo y cada nivel se comprueba
 *   con un recorrido de un jugador (medidas del juego: 1 bloque de alto, sube 3, cruza fosos de 5, el agua
 *   mata, la lava rebota 6 arriba y 7 de lado, la nube aguanta encima); se usan con 1 de margen.
 * - ALEATORIA: suelo con subidas, plataformas, pinchos y lava sin usar nada del juego.
 *
 * Nivel: 16 bytes de cabecera (1 ancho, 2 alto, 4 estilo de bloques...) y la cuadrícula fila a fila, de arriba
 * abajo, un byte por casilla. La playlist se instala con Playlists.importar, como un zip importado.
 */
final class Generador {
    enum Modo { REMIX, PIEZAS_FACIL, PIEZAS_NORMAL, PIEZAS_DIFICIL, ALEATORIA }

    static final String CARPETA = "GameData/Playlists";
    static final int NIVELES = 15;

    static final int AIRE = 0x00, JAULA = 0x01, META = 0x06, BLOQUE = 0x07, BLOQUE2 = 0x08, HIELO = 0x15,
            LAVA = 0x16, NUBE = 0x14, FRESA = 0x83;
    /** Cabecera de los niveles nuevos: la de un nivel hecho en el editor (estilo 8, cielo de estrellas). */
    static final byte[] CABECERA = hex("00281400070102000007131511003C00");

    private static final String[] HISTORIA = {"Campaign1", "Campaign2", "Campaign3", "Campaign4", "Campaign5",
            "Campaign6", "Campaign7", "Campaign8"};
    private static final String DESAFIOS = "ChallengeSolo";

    // gema -> fresa, gato con gema -> gato con fresa, bloques con gema -> bloques con fresa
    private static final int[] CAMBIAR = new int[256];
    // lo que no está en el editor: cosas de la historia, la "T" azul, mochilas y carteles (menos flechas y rayo)
    private static final int[] QUITAR = {0x02, 0x19, 0x1A, 0x6F, 0x70, 0x71, 0x72, 0x73, 0x75, 0x76, 0x77, 0x78,
            0x82, 0x84, 0x85, 0x88, 0x8B, 0x8C, 0x9B, 0x9C, 0xAF, 0xB0, 0xB2, 0xB3, 0xB4, 0xB5, 0xB6, 0xB7, 0xB8, 0xBA,
            0xCC, 0xCD, 0xCE};
    private static final int[][] PARES = {{0x10, 0x11}, {0x21, 0x22}, {0x23, 0x25}, {0x27, 0x29}, {0x28, 0x2A},
            {0x31, 0x33}, {0x32, 0x34}, {0x39, 0x3B}, {0x3A, 0x3C}, {0x43, 0x45}, {0x44, 0x46}, {0x5C, 0x5E},
            {0x5D, 0x5F}, {0x64, 0x67}, {0x65, 0x68}, {0x66, 0x69}, {0x99, 0x9A}, {0xAB, 0xAC}, {0xBE, 0xBF},
            {0xCF, 0xD3}, {0xD0, 0xD4}, {0xD1, 0xD5}, {0xD2, 0xD6}};
    private static final int[] ESPEJO = new int[256];

    // Casillas de las piezas (solo las de comportamiento claro).
    private static final boolean[] SOLIDO = new boolean[256], PELIGRO = new boolean[256], LIBRE = new boolean[256],
            APOYABLE = new boolean[256], AGUA = new boolean[256], PIEZA = new boolean[256];
    private static final int SALTO_ALTO = 3, SALTO_LARGO = 5, REBOTE_ALTO = 5, REBOTE_LARGO = 6;

    static {
        for (int i = 0; i < 256; i++) { CAMBIAR[i] = i; ESPEJO[i] = i; }
        CAMBIAR[0x81] = 0x83; CAMBIAR[0x86] = 0x87; CAMBIAR[0x1D] = 0x1F; CAMBIAR[0x1E] = 0x20;
        for (int q : QUITAR) CAMBIAR[q] = AIRE;
        for (int[] p : PARES) { ESPEJO[p[0]] = p[1]; ESPEJO[p[1]] = p[0]; }
        for (int c : new int[] {BLOQUE, BLOQUE2, HIELO, 0x10, 0x11, 0x1F, 0x20}) SOLIDO[c] = true;
        AGUA[0x0B] = AGUA[0x0C] = true;
        for (int c = 0x2F; c <= 0x36; c++) PELIGRO[c] = true;
        PELIGRO[0x0B] = PELIGRO[0x0C] = true;
        LIBRE[AIRE] = LIBRE[FRESA] = LIBRE[NUBE] = LIBRE[0x6A] = true;
        for (int c = 0x79; c <= 0x80; c++) LIBRE[c] = true;
        for (int i = 0; i < 256; i++) {
            APOYABLE[i] = SOLIDO[i] || i == NUBE;
            PIEZA[i] = SOLIDO[i] || PELIGRO[i] || LIBRE[i];   // la lava solo en el suelo de la pieza
        }
    }

    static final class Nivel {
        final String nombre;
        final byte[] datos;
        Nivel(String nombre, byte[] datos) { this.nombre = nombre; this.datos = datos; }
    }

    private Generador() {}

    // ---------------------------------------------------------------- uso desde el lanzador

    /** Genera la playlist y la instala en raiz (como Playlists.importar). Devuelve su nombre o null. */
    static String generarEInstalar(Modo modo, File juego, File raiz, long semilla) throws IOException {
        List<Nivel> niveles = generar(modo, new File(juego, CARPETA), new Random(semilla));
        if (niveles.isEmpty()) return null;
        String nombre = nombre(modo, semilla);
        Playlists.Resultado r = Playlists.importar(new ByteArrayInputStream(zip(nombre, niveles)), nombre + ".zip", raiz);
        return r.importadas.isEmpty() ? null : r.importadas.get(0);
    }

    static String nombre(Modo modo, long semilla) {
        String base;
        switch (modo) {
            case REMIX: base = "Remix"; break;
            case PIEZAS_FACIL: base = "Piezas facil"; break;
            case PIEZAS_NORMAL: base = "Piezas normal"; break;
            case PIEZAS_DIFICIL: base = "Piezas dificil"; break;
            default: base = "Aleatoria"; break;
        }
        return base + " " + (Math.abs(semilla) % 100000);
    }

    static List<Nivel> generar(Modo modo, File oficiales, Random r) throws IOException {
        switch (modo) {
            case REMIX: return remix(oficiales, r);
            case ALEATORIA: return aleatoria(r);
            default: return piezas(modo, oficiales, r);
        }
    }

    /** El zip con la playlist, con el formato que acepta Playlists.importar. */
    static byte[] zip(String nombre, List<Nivel> niveles) throws IOException {
        byte[] indice = new byte[Playlists.TAM_INDICE];
        long perfil = Playlists.PERFIL;
        for (int i = 0; i < 8; i++) indice[8 + i] = (byte) (perfil >>> (56 - 8 * i));
        int n = Math.min(niveles.size(), Playlists.MAX_NIVELES);
        indice[0x10] = (byte) (n >>> 24); indice[0x11] = (byte) (n >>> 16); indice[0x12] = (byte) (n >>> 8); indice[0x13] = (byte) n;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        String dir = Playlists.PREFIJO + nombre + "/";
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (int i = 0; i < n; i++) {
                Nivel nv = niveles.get(i);
                byte[] u = nv.nombre.getBytes(StandardCharsets.UTF_16BE);
                System.arraycopy(u, 0, indice, 0x14 + 32 * i, Math.min(u.length, 30));
                z.putNextEntry(new ZipEntry(dir + nv.nombre));
                z.write(nv.datos);
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry(dir + Playlists.INDICE));
            z.write(indice);
            z.closeEntry();
        }
        return b.toByteArray();
    }

    // ---------------------------------------------------------------- comunes

    static byte[] adaptar(byte[] g) {
        byte[] o = new byte[g.length];
        for (int i = 0; i < g.length; i++) o[i] = (byte) CAMBIAR[g[i] & 0xFF];
        return o;
    }

    static byte[] espejo(byte[] g, int w, int h) {
        byte[] o = new byte[g.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) o[y * w + x] = (byte) ESPEJO[g[y * w + (w - 1 - x)] & 0xFF];
        return o;
    }

    /** Niveles oficiales de un jugador con el formato del editor, sin los finales: {carpeta, archivo, datos}. */
    static List<Object[]> oficiales(File base, boolean historia, boolean desafios) throws IOException {
        List<String> carpetas = new ArrayList<>();
        if (historia) carpetas.addAll(Arrays.asList(HISTORIA));
        if (desafios) carpetas.add(DESAFIOS);
        List<Object[]> out = new ArrayList<>();
        for (String c : carpetas) {
            File[] fs = new File(base, c).listFiles();
            if (fs == null) continue;
            Arrays.sort(fs, (a, b) -> a.getName().compareTo(b.getName()));
            for (File f : fs) {
                if (f.getName().startsWith("#") || !f.isFile() || f.length() > 64 * 1024) continue;
                // Los finales de cada capítulo (Finale-1, Finale-2) llevan objetos que no hay en el editor.
                if (f.getName().toLowerCase(java.util.Locale.ROOT).startsWith("finale")) continue;
                byte[] d = Files.readAllBytes(f.toPath());
                if (d.length >= 16 && d.length == 16 + (d[1] & 0xFF) * (d[2] & 0xFF)) out.add(new Object[] {c, f.getName(), d});
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- remix

    static List<Nivel> remix(File base, Random r) throws IOException {
        List<Object[]> cand = new ArrayList<>();
        for (Object[] o : oficiales(base, true, true)) {
            byte[] d = (byte[]) o[2];
            boolean jaula = false, meta = false;
            for (int i = 16; i < d.length; i++) {
                int c = d[i] & 0xFF;
                jaula |= c == JAULA;
                meta |= c >= 0x03 && c <= 0x06;
            }
            if (jaula && meta) cand.add(o);
        }
        java.util.Collections.shuffle(cand, r);
        List<Nivel> niveles = new ArrayList<>();
        for (int i = 0; i < Math.min(NIVELES, cand.size()); i++) {
            String carpeta = (String) cand.get(i)[0], archivo = (String) cand.get(i)[1];
            byte[] d = (byte[]) cand.get(i)[2];
            int w = d[1] & 0xFF, h = d[2] & 0xFF;
            byte[] g = adaptar(Arrays.copyOfRange(d, 16, d.length));
            for (int k = 0; k < g.length; k++) if (g[k] >= 0x03 && g[k] <= 0x06) g[k] = (byte) META;
            if (r.nextBoolean()) g = espejo(g, w, h);
            String n = String.format(java.util.Locale.ROOT, "%02d %s %s", i + 1,
                    carpeta.replace("ChallengeSolo", "D").replace("Campaign", "H"), archivo);
            n = n.replace('/', '-');
            if (n.length() > 15) n = n.substring(0, 15);
            niveles.add(new Nivel(n.trim(), unir(Arrays.copyOf(d, 16), g)));
        }
        return niveles;
    }

    // ---------------------------------------------------------------- recorrido de un jugador

    /** ¿Se llega de (x0,y0) a (x1,y1) con las medidas del juego? (ver la clase) */
    static boolean recorrible(byte[] g, int w, int h, int x0, int y0, int x1, int y1) {
        Mapa m = new Mapa(g, w, h);
        if (!m.dePie(x0, y0)) return false;
        Set<Long> vistos = new HashSet<>();
        ArrayDeque<long[]> cola = new ArrayDeque<>();
        long inicio = clave(0, x0, y0);
        vistos.add(inicio);
        cola.add(new long[] {0, x0, y0});
        while (!cola.isEmpty()) {
            long[] e = cola.poll();
            int estado = (int) e[0], x = (int) e[1], y = (int) e[2];
            if (estado == 0 && x == x1 && y == y1) return true;
            if (estado == 1) {   // rebote en lava
                for (int k = 1; k <= REBOTE_ALTO; k++) {
                    int ya = y - k;
                    if (!LIBRE[m.c(x, ya)]) break;
                    for (int dx = -REBOTE_LARGO; dx <= REBOTE_LARGO; dx++)
                        if (m.cajaLibre(x, x + dx, ya, ya)) meter(m.caer(x + dx, ya), vistos, cola);
                }
                continue;
            }
            for (int dx = -SALTO_LARGO; dx <= SALTO_LARGO; dx++) {
                if (dx == 0) continue;
                int nx = x + dx;
                for (int dy = 0; dy <= SALTO_ALTO; dy++) {
                    int ny = y - dy;
                    if (!m.dePie(nx, ny)) continue;
                    int hueco = (dy != 0 || Math.abs(dx) > 1) ? 1 : 0;
                    if (m.cajaLibre(x, x, ny - hueco, y) && m.cajaLibre(x, nx, ny - hueco, ny))
                        meter(new long[] {0, nx, ny}, vistos, cola);
                }
                if (m.cajaLibre(x, nx, y - 1, y)) meter(m.caer(nx, y), vistos, cola);
            }
        }
        return false;
    }

    private static long clave(long estado, long x, long y) { return (estado << 40) | ((x & 0xFFFFF) << 20) | (y & 0xFFFFF); }

    private static void meter(long[] e, Set<Long> vistos, ArrayDeque<long[]> cola) {
        if (e != null && vistos.add(clave(e[0], e[1], e[2]))) cola.add(e);
    }

    private static final class Mapa {
        final byte[] g;
        final int w, h;
        Mapa(byte[] g, int w, int h) { this.g = g; this.w = w; this.h = h; }

        int c(int x, int y) {
            if (x < 0 || x >= w) return BLOQUE;
            if (y < 0) return AIRE;
            if (y >= h) return BLOQUE;
            return g[y * w + x] & 0xFF;
        }

        boolean dePie(int x, int y) { return LIBRE[c(x, y)] && APOYABLE[c(x, y + 1)]; }

        boolean cajaLibre(int xa, int xb, int ya, int yb) {
            for (int x = Math.min(xa, xb); x <= Math.max(xa, xb); x++)
                for (int y = ya; y <= yb; y++) if (!LIBRE[c(x, y)]) return false;
            return true;
        }

        /** Cae desde (x, y): {0, x, y} de pie, {1, x, y} rebote en lava o null (peligro). */
        long[] caer(int x, int y) {
            while (y < h && LIBRE[c(x, y + 1)] && c(x, y + 1) != NUBE) y++;
            int abajo = c(x, y + 1);
            if (abajo == LAVA) return new long[] {1, x, y};
            if (PELIGRO[abajo] || !dePie(x, y)) return null;
            return new long[] {0, x, y};
        }
    }

    // ---------------------------------------------------------------- piezas

    static final class Pieza {
        final int ancho, alto, peligros;
        final byte[] p;
        Pieza(int ancho, int alto, byte[] p, int peligros) { this.ancho = ancho; this.alto = alto; this.p = p; this.peligros = peligros; }
    }

    private static boolean sujetos(byte[] p, int w, int h) {
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int c = p[y * w + x] & 0xFF, dx, dy;
                if (c == 0x2F || c == 0x30 || c == LAVA || AGUA[c]) { dx = 0; dy = 1; }
                else if (c == 0x31 || c == 0x32) { dx = -1; dy = 0; }
                else if (c == 0x33 || c == 0x34) { dx = 1; dy = 0; }
                else if (c == 0x35 || c == 0x36) { dx = 0; dy = -1; }
                else continue;
                int ax = x + dx, ay = y + dy;
                if (ay >= h) continue;
                if (ax < 0 || ax >= w || ay < 0) return false;
                int a = p[ay * w + ax] & 0xFF;
                boolean liquido = c == LAVA || AGUA[c], liquidoA = a == LAVA || AGUA[a];
                if (!SOLIDO[a] && !(liquido && liquidoA)) return false;
            }
        return true;
    }

    /** Trozos de 4 a 10 columnas y 3 a 8 filas (más el suelo) que un jugador puede cruzar (ver bbt_editor.py). */
    static List<Pieza> sacarPiezas(File base) throws IOException {
        List<Pieza> piezas = new ArrayList<>();
        Set<String> vistas = new HashSet<>();
        for (Object[] o : oficiales(base, true, true)) {
            byte[] d = (byte[]) o[2];
            int w = d[1] & 0xFF, h = d[2] & 0xFF;
            byte[] g0 = adaptar(Arrays.copyOfRange(d, 16, d.length));
            for (byte[] g : new byte[][] {g0, espejo(g0, w, h)}) {
                for (int yb = 4; yb < h; yb++)
                    for (int x0 = 0; x0 < w - 4; x0++)
                        for (int ancho = 4; ancho <= 10 && x0 + ancho <= w; ancho++) {
                            // el suelo puede tener fosos (aire, lava o agua), pero empieza y acaba en sólido
                            boolean sueloOk = true;
                            for (int x = x0; x < x0 + ancho && sueloOk; x++) {
                                int c = g[yb * w + x] & 0xFF;
                                sueloOk = SOLIDO[c] || c == AIRE || c == LAVA || AGUA[c];
                            }
                            if (!sueloOk) break;
                            int ultima = g[yb * w + x0 + ancho - 1] & 0xFF;
                            if (!SOLIDO[g[yb * w + x0] & 0xFF] || !SOLIDO[ultima]) continue;
                            for (int alto = 3; alto <= 8; alto++) {
                                int ya = yb - alto;
                                if (ya < 0) break;
                                byte[] p = new byte[ancho * (alto + 1)];
                                for (int y = ya; y <= yb; y++)
                                    System.arraycopy(g, y * w + x0, p, (y - ya) * ancho, ancho);
                                String k = Base64.clave(p, ancho);
                                if (vistas.contains(k)) continue;
                                if (!valida(p, ancho, alto)) continue;
                                vistas.add(k);
                                int peligros = 0;
                                for (byte b : p) if (PELIGRO[b & 0xFF]) peligros++;
                                piezas.add(new Pieza(ancho, alto + 1, p, peligros));
                            }
                        }
            }
        }
        return piezas;
    }

    private static boolean valida(byte[] p, int ancho, int alto) {
        int cuerpo = ancho * alto, cosas = 0;
        for (int i = 0; i < cuerpo; i++) {
            int c = p[i] & 0xFF;
            if (!PIEZA[c]) return false;
            if (!LIBRE[c]) cosas++;
        }
        if (!LIBRE[p[(alto - 1) * ancho] & 0xFF] || !LIBRE[p[(alto - 1) * ancho + ancho - 1] & 0xFF]) return false;
        for (int x = 0; x < ancho; x++) {
            int c = p[x] & 0xFF;
            if (SOLIDO[c] || PELIGRO[c]) return false;
        }
        if (!sujetos(p, ancho, alto + 1)) return false;
        if (cosas < 2) return false;
        return recorrible(p, ancho, alto + 1, 0, alto - 1, ancho - 1, alto - 1);
    }

    static List<Nivel> piezas(Modo modo, File base, Random r) throws IOException {
        List<Pieza> todas = sacarPiezas(base), piezas = new ArrayList<>();
        for (Pieza p : todas) {
            if (modo == Modo.PIEZAS_FACIL ? p.peligros == 0 : modo == Modo.PIEZAS_NORMAL ? p.peligros <= 2 : p.peligros >= 1)
                piezas.add(p);
        }
        if (piezas.isEmpty() && modo == Modo.PIEZAS_DIFICIL) piezas = todas;
        List<Nivel> niveles = new ArrayList<>();
        if (piezas.isEmpty()) return niveles;
        final int ancho = 40, alto = 20;
        for (int i = 0; i < NIVELES; i++) {
            byte[] g = null;
            for (int intento = 0; intento < 50 && g == null; intento++) g = armar(r, piezas, ancho, alto);
            if (g == null) continue;
            byte[] cab = CABECERA.clone();
            cab[1] = (byte) ancho; cab[2] = (byte) alto;
            niveles.add(new Nivel(String.format(java.util.Locale.ROOT, "Nivel %02d", niveles.size() + 1), unir(cab, g)));
        }
        return niveles;
    }

    /** Un nivel de piezas, o null si no se puede recorrer. */
    private static byte[] armar(Random r, List<Pieza> piezas, int ancho, int alto) {
        byte[] g = new byte[ancho * alto];
        int[] suelo = new int[ancho];
        marco(g, ancho, alto);
        int nivel = alto - (4 + r.nextInt(3));
        int x = 1, usadas = 0;
        for (int k = 0; k < 4; k++) columna(g, ancho, alto, suelo, x++, nivel);
        while (true) {
            int hueco = 1 + r.nextInt(2);
            List<Pieza> cabe = new ArrayList<>();
            for (Pieza p : piezas) if (x + hueco + p.ancho + 5 <= ancho - 1 && nivel - p.alto + 1 >= 3) cabe.add(p);
            if (cabe.isEmpty()) break;
            Pieza p = cabe.get(r.nextInt(cabe.size()));
            for (int k = 0; k < hueco; k++) columna(g, ancho, alto, suelo, x++, nivel);
            for (int dx = 0; dx < p.ancho; dx++) {
                for (int dy = 0; dy < p.alto; dy++) g[(nivel - p.alto + 1 + dy) * ancho + x + dx] = p.p[dy * p.ancho + dx];
                for (int y = nivel + 1; y < alto - 1; y++) g[y * ancho + x + dx] = BLOQUE;
                suelo[x + dx] = nivel;
            }
            x += p.ancho;
            usadas++;
            nivel = Math.max(alto - 8, Math.min(alto - 3, nivel + new int[] {-1, 0, 0, 1}[r.nextInt(4)]));
        }
        while (x < ancho - 1) columna(g, ancho, alto, suelo, x++, nivel);
        int jx = 3, mx = ancho - 4;
        g[(suelo[jx] - 1) * ancho + jx] = JAULA;
        g[(suelo[mx] - 1) * ancho + mx] = META;
        fresas(g, ancho, suelo, r);
        if (usadas == 0) return null;
        byte[] prueba = g.clone();
        for (int i = 0; i < prueba.length; i++) if (prueba[i] == JAULA || prueba[i] == META) prueba[i] = AIRE;
        return recorrible(prueba, ancho, alto, jx, suelo[jx] - 1, mx, suelo[mx] - 1) ? g : null;
    }

    private static void marco(byte[] g, int ancho, int alto) {
        for (int x = 0; x < ancho; x++) { g[x] = BLOQUE; g[(alto - 1) * ancho + x] = BLOQUE; }
        for (int y = 0; y < alto; y++) { g[y * ancho] = BLOQUE; g[y * ancho + ancho - 1] = BLOQUE; }
    }

    private static void columna(byte[] g, int ancho, int alto, int[] suelo, int x, int s) {
        suelo[x] = s;
        for (int y = s; y < alto - 1; y++) g[y * ancho + x] = (byte) ((x + y) % 7 != 0 ? BLOQUE : BLOQUE2);
    }

    /** Al menos 3 fresas: se añaden sobre el suelo llano si faltan. */
    private static void fresas(byte[] g, int ancho, int[] suelo, Random r) {
        int hay = 0;
        for (byte b : g) if ((b & 0xFF) == FRESA) hay++;
        List<Integer> llanos = new ArrayList<>();
        for (int x = 5; x < ancho - 6; x++)
            if (g[(suelo[x] - 1) * ancho + x] == AIRE && SOLIDO[g[suelo[x] * ancho + x] & 0xFF]) llanos.add(x);
        java.util.Collections.shuffle(llanos, r);
        for (int k = 0; k < 3 - hay && k < llanos.size(); k++) {
            int x = llanos.get(k);
            g[(suelo[x] - 1) * ancho + x] = (byte) FRESA;
        }
    }

    // ---------------------------------------------------------------- aleatoria simple

    static List<Nivel> aleatoria(Random r) {
        List<Nivel> niveles = new ArrayList<>();
        final int ancho = 30, alto = 20;
        while (niveles.size() < NIVELES) {
            byte[] g = simple(r, ancho, alto);
            if (g == null) continue;
            byte[] cab = CABECERA.clone();
            cab[1] = (byte) ancho; cab[2] = (byte) alto;
            niveles.add(new Nivel(String.format(java.util.Locale.ROOT, "Nivel %02d", niveles.size() + 1), unir(cab, g)));
        }
        return niveles;
    }

    private static byte[] simple(Random r, int ancho, int alto) {
        byte[] g = new byte[ancho * alto];
        int[] suelo = new int[ancho];
        marco(g, ancho, alto);
        int h = 14 + r.nextInt(3), x = 1;
        while (x < ancho - 1) {
            int largo = 2 + r.nextInt(4);
            for (int i = 0; i < largo && x < ancho - 1; i++) suelo[x++] = h;
            h = Math.max(10, Math.min(17, h + new int[] {-2, -1, -1, 0, 1, 1, 2}[r.nextInt(7)]));
        }
        for (x = 1; x < 6; x++) suelo[x] = suelo[5];
        for (x = ancho - 6; x < ancho - 1; x++) suelo[x] = suelo[ancho - 6];
        for (x = 1; x < ancho - 1; x++) columna(g, ancho, alto, suelo, x, suelo[x]);
        Set<Integer> peligro = new HashSet<>();
        int pinchos = 2 + r.nextInt(3);
        for (int k = 0; k < pinchos; k++) {
            int px = 7 + r.nextInt(ancho - 14);
            if (peligro.contains(px - 1) || peligro.contains(px + 1)) continue;
            g[(suelo[px] - 1) * ancho + px] = 0x2F;
            peligro.add(px);
        }
        for (int k = 0, n = 2 + r.nextInt(3); k < n; k++) {
            int largo = 3 + r.nextInt(3), x0 = 6 + r.nextInt(Math.max(1, ancho - 13 - largo)), min = alto;
            boolean ok = true;
            for (int c = x0; c < x0 + largo; c++) {
                min = Math.min(min, suelo[c]);
                if (peligro.contains(c - 1) || peligro.contains(c) || peligro.contains(c + 1)) ok = false;
            }
            int y = min - 4 - r.nextInt(2);
            if (!ok || y < 3) continue;
            for (int c = x0; c < x0 + largo; c++)
                for (int yy = y - 2; yy < suelo[c]; yy++) if (g[yy * ancho + c] != AIRE) ok = false;
            if (!ok) continue;
            for (int c = x0; c < x0 + largo; c++) g[y * ancho + c] = BLOQUE;
            g[(y - 1) * ancho + x0 + r.nextInt(largo)] = (byte) FRESA;
        }
        g[(suelo[3] - 1) * ancho + 3] = JAULA;
        g[(suelo[ancho - 4] - 1) * ancho + ancho - 4] = META;
        fresas(g, ancho, suelo, r);
        byte[] prueba = g.clone();
        for (int i = 0; i < prueba.length; i++) if (prueba[i] == JAULA || prueba[i] == META) prueba[i] = AIRE;
        return recorrible(prueba, ancho, alto, 3, suelo[3] - 1, ancho - 4, suelo[ancho - 4] - 1) ? g : null;
    }

    // ---------------------------------------------------------------- utilidades

    static byte[] unir(byte[] a, byte[] b) {
        byte[] o = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, o, a.length, b.length);
        return o;
    }

    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Clave de una pieza para no repetirla. */
    private static final class Base64 {
        static String clave(byte[] p, int ancho) { return ancho + ":" + new String(p, StandardCharsets.ISO_8859_1); }
    }
}
