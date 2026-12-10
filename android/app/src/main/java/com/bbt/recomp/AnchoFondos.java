package com.bbt.recomp;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pantalla ancha (experimental): genera, a partir de los .baf del juego de cada persona, el mod "Pantalla ancha: fondos"
 * con los fondos de los menús, las cortinas y las pantallas de capítulo ensanchados (nunca se distribuye arte del juego).
 * Es la misma receta que herramientas/ancho/receta_ancho.sh, con las mismas operaciones que sus herramientas en Python
 * (espejo, escalar, simbolo, ajustar, cortinas): los .baf resultantes, ya descomprimidos, son idénticos byte a byte.
 * Java puro (sin Android), para poder probarlo en el PC.
 */
final class AnchoFondos {
    /** Súbelo al cambiar la receta: el mod se vuelve a generar. */
    static final int VERSION = 5;
    static final String CARPETA = "pantalla_ancha_fondos";
    private static final String MARCA = ".receta";
    private static final int SPR = 12, CAMBIO = 0x24;

    private AnchoFondos() {}

    // ---------------------------------------------------------------- uso desde el lanzador

    /**
     * Antes de arrancar el juego: con el modo 2 (pantalla ancha) genera el mod si falta o es de otra versión y lo
     * activa; con los demás modos lo desactiva. Devuelve un texto para el registro.
     */
    static String preparar(File base, File juego, int modo) throws IOException {
        if (modo != 2) return activar(base, false) ? "desactivado" : "sin cambios";
        String r = "al día";
        if (!alDia(base, juego)) {
            long t = System.currentTimeMillis();
            int n = instalar(base, juego);
            r = "generado (" + n + " archivos, " + (System.currentTimeMillis() - t) + " ms)";
        }
        activar(base, true);
        return r;
    }

    private static String firma(File juego) { return VERSION + "\n" + juego.getAbsolutePath(); }

    static boolean alDia(File base, File juego) {
        File m = new File(new File(Mods.dirMods(base), CARPETA), MARCA);
        try {
            return m.isFile() && new String(java.nio.file.Files.readAllBytes(m.toPath()), StandardCharsets.UTF_8)
                    .equals(firma(juego));
        } catch (IOException e) {
            return false;
        }
    }

    /** Genera el mod entero en una carpeta temporal y luego lo pone en su sitio. Devuelve cuántos .baf escribió. */
    static int instalar(File base, File juego) throws IOException {
        File anim = buscarRuta(juego, "GameData", "AnimFiles");
        if (anim == null) throw new IOException("no está GameData/AnimFiles en " + juego);
        File raiz = Mods.dirMods(base);
        raiz.mkdirs();
        File tmp = new File(raiz, ".ancho_tmp");
        Mods.borrarTodo(tmp);
        File destino = new File(tmp, "GameData/" + anim.getName());
        if (!destino.mkdirs()) throw new IOException("no se pudo crear " + destino);
        int n = generar(anim, destino);
        texto(new File(tmp, "mod.json"), "{\"nombre\": \"Pantalla ancha: fondos\", \"version\": \"" + VERSION
                + "\", \"descripcion\": \"Fondos de menús, cortinas y pantallas de capítulo ensanchados para la "
                + "pantalla ancha. Lo genera el lanzador a partir de tu copia del juego.\"}\n");
        texto(new File(tmp, MARCA), firma(juego));
        File fin = new File(raiz, CARPETA);
        Mods.borrarTodo(fin);
        if (!tmp.renameTo(fin)) throw new IOException("no se pudo mover el mod a " + fin);
        return n;
    }

    /** Activa o desactiva el mod (si existe). Devuelve si cambió algo. */
    static boolean activar(File base, boolean activo) throws IOException {
        List<Mods.Mod> lista = Mods.listar(base);
        boolean esta = false, cambio = false;
        for (Mods.Mod m : lista) {
            if (!m.carpeta.equals(CARPETA)) continue;
            esta = true;
            if (m.activo != activo) { m.activo = activo; cambio = true; }
        }
        // Al activar se guarda siempre: un mod recién generado sale "activo" en listar() pero aún no está en
        // mods_activos.txt (lo que lee el juego); así entra en mods_activos aunque sea nuevo.
        if (esta && (cambio || activo)) Mods.guardar(base, lista);
        return cambio;
    }

    // ---------------------------------------------------------------- la receta

    /** Escribe en destino los .baf ensanchados (comprimidos como los del juego). Devuelve cuántos. */
    static int generar(File anim, File destino) throws IOException {
        int n = 0;
        byte[] d;
        // Personalización: cortinas reflejadas por fuera
        n += guardar(anim, destino, "playerselect.baf", cortinas(leer(anim, "playerselect.baf"), 5136));
        // Intro de The Behemoth: bordes, ladrillos, cortinas de arriba y el parpadeo/fundido negro
        d = leer(anim, "workingtitle.baf");
        d = bordesOscuros(d, 22, new int[] {13, 14}, 6.0, 2700, 222);   // ladrillo oscuro por fuera, sin curva
        d = espejo(d, 22, new int[] {9, 10, 11, 12}, 4910, -456, true, false);
        d = espejo(d, 13, new int[] {2, 3}, 6000, 208, false, false);
        d = escalar(d, 22, 2, 1.5, false);
        d = escalar(d, 34, 2, 1.5, false);
        n += guardar(anim, destino, "workingtitle.baf", d);
        // Jugar local: un mosaico más del plano a cada lado
        n += guardar(anim, destino, "Menu_BluePrint.baf",
                espejo(leer(anim, "Menu_BluePrint.baf"), 3, new int[] {0, 2}, 6720, -399, true, false));
        // Teatro: tela de la cortina por fuera, volteada y estirada
        d = leer(anim, "Menu_MovieTheater.baf");
        d = espejo(d, 0, new int[] {7, 8}, 5136, 6390, false, false);
        d = simbolo(d, 0, new int[] {8, 10}, 8, 7);
        d = ajustar(d, 0, new int[] {8, 10}, 6390, 1068, 4200, 3.0, true);
        n += guardar(anim, destino, "Menu_MovieTheater.baf", d);
        // Lobby multijugador: piso reflejado por fuera, 1.5 veces más ancho (solo se ve su borde oscuro, sin la luz
        // del centro) y por debajo del original (su borde tapa la costura); fondo estirado x1.5 desde su borde interior
        // (sin copia, así no queda línea donde terminaba)
        d = leer(anim, "MenuMultiplayerLobby.baf");
        d = espejo(d, 0, new int[] {3, 6}, 11462, 6384, false, false, 1.5, true);
        d = estirar(d, 3, new int[] {0, 1}, 1.5, 0, 2630);
        n += guardar(anim, destino, "MenuMultiplayerLobby.baf", d);
        // Cortinas y jaula del nivel: tela del borde repetida (al final de la lista) y jaula ensanchada x1.25
        byte[] orig = leer(anim, "curtains.baf");
        List<Integer> jaulas = usan(orig, 10);
        if (jaulas.isEmpty()) throw new IOException("no encontré los clips de la jaula");
        d = espejo(orig, 18, new int[] {1}, 6000, 0, true, true);
        for (int j : jaulas) d = escalar(d, j, 10, 1.25, true);
        n += guardar(anim, destino, "curtains.baf", d);
        // Carga de capítulo: marco x1.25 y panel x1.1
        d = leer(anim, "Chapter_Intro.baf");
        d = escalar(d, 0, 3, 1.25, false);
        d = escalar(d, 0, 5, 1.1, false);
        d = escalar(d, 0, 9, 1.1, false);
        n += guardar(anim, destino, "Chapter_Intro.baf", d);
        // Chapter complete (Cinematic_Boss1-8): panel (capa 0) x1.1 y marco (512x512 centrado) x1.25
        File[] todos = anim.listFiles();
        if (todos != null) {
            Arrays.sort(todos);
            for (File f : todos) {
                String bajo = f.getName().toLowerCase(Locale.ROOT);
                if (!f.isFile() || !bajo.startsWith("cinematic_boss") || !bajo.endsWith(".baf")) continue;
                d = Cabezas.descomprimir(f);
                List<double[]> plan = planCinematica(d);
                if (plan.isEmpty()) continue;
                for (double[] p : plan) d = escalar(d, 0, (int) p[0], p[1], false);
                escribir(new File(destino, f.getName()), Mochila.comprimir(d));
                n++;
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- operaciones (como las herramientas en Python)

    /**
     * espejo.py: copia las capas indicadas de un sprite; en la copia cada pieza va ANCHO más allá hacia el lado en que
     * está respecto a CENTRO, reflejada (o con la misma orientación si repetir). Las copias van justo después de su
     * capa, o al final de la lista si alFinal (así las capas originales conservan su número).
     */
    static byte[] espejo(byte[] d, int spr, int[] sel, double ancho, double centro, boolean repetir, boolean alFinal) {
        return espejo(d, spr, sel, ancho, centro, repetir, alFinal, 1.0, false);
    }

    /**
     * Igual, y además la copia queda k veces más ancha (para que lo que se ve por fuera sea solo el borde) y, si
     * debajo, va justo antes de su capa (así el borde de la pieza original tapa la costura).
     */
    static byte[] espejo(byte[] d, int spr, int[] sel, double ancho, double centro, boolean repetir, boolean alFinal,
            double k, boolean debajo) {
        int e0 = entrada(d, spr), nl = u32(d, e0 + 4), pl = u32(d, e0 + 8);
        Set<Integer> capasSel = conjunto(sel);
        for (int l : capasSel) if (l >= nl) throw new IllegalArgumentException("el sprite " + spr + " tiene " + nl + " capas");
        Extra x = new Extra(d.length);
        List<byte[]> capas = new ArrayList<>(), copias = new ArrayList<>();
        for (int l = 0; l < nl; l++) {
            byte[] ent = Arrays.copyOfRange(d, pl + l * 8, pl + l * 8 + 8);
            if (!capasSel.contains(l)) { capas.add(ent); continue; }
            if (!debajo) capas.add(ent);
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            byte[] ch = Arrays.copyOfRange(d, op, op + nobj * CAMBIO);
            for (int q = 0; q < nobj; q++) {
                int c = q * CAMBIO;
                if (u16(ch, c + 2) == 0) continue;
                double a = f32(ch, c + 12), b = f32(ch, c + 16), tx = f32(ch, c + 20);
                double lado = tx >= centro ? 1.0 : -1.0;
                if (repetir) {
                    putF(ch, c + 12, a * k);
                    putF(ch, c + 16, b * k);
                    putF(ch, c + 20, tx + lado * ancho);
                } else {
                    putF(ch, c + 12, -a * k);
                    putF(ch, c + 16, -b * k);
                    putF(ch, c + 20, tx + lado * ancho);
                    ch[c + 4] = 0x01;
                }
            }
            byte[] nueva = Arrays.copyOf(ent, 8);
            put32(nueva, 4, x.poner(ch));
            (alFinal ? copias : capas).add(nueva);
            if (debajo) capas.add(ent);
        }
        capas.addAll(copias);
        int tabla = x.poner(unir(capas));
        byte[] o = x.terminar(d);
        put32(o, e0 + 4, capas.size());
        put32(o, e0 + 8, tabla);
        return o;
    }

    /**
     * Estira k veces a lo ancho las piezas de esas capas, dejando fijo su borde interior: el punto a PIVOTE del centro,
     * hacia el lado en que está cada pieza (sin copias, así no queda costura).
     */
    static byte[] estirar(byte[] d0, int spr, int[] sel, double k, double centro, double pivote) {
        byte[] d = d0.clone();
        int e0 = entrada(d, spr), pl = u32(d, e0 + 8), n = 0;
        for (int l : conjunto(sel)) {
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            for (int q = 0; q < nobj; q++) {
                int c = op + q * CAMBIO;
                if (u16(d, c + 2) == 0) continue;
                double a = f32(d, c + 12), b = f32(d, c + 16), tx = f32(d, c + 20);
                double p = centro + (tx >= centro ? pivote : -pivote);
                putF(d, c + 12, a * k);
                putF(d, c + 16, b * k);
                putF(d, c + 20, p + (tx - p) * k);
                d[c + 4] = 0x01;
                n++;
            }
        }
        if (n == 0) throw new IllegalArgumentException("no hay piezas en esas capas");
        return d;
    }

    /**
     * bordes.py (intro): por fuera de cada borde de ladrillo oscuro (símbolo 6, imagen centrada en su punto) va una
     * copia volteada, estirada k veces y metida SOLAPE bajo el original, con su columna totalmente oscura en la
     * costura: la franja nueva queda oscura y plana, sin la curva ni el ladrillo claro. Las copias van justo antes
     * de su capa (debajo del original).
     */
    static byte[] bordesOscuros(byte[] d, int spr, int[] sel, double k, double solape, double centro) {
        int e6 = entrada(d, 6), op6 = u32(d, u32(d, e6 + 8) + 4);
        double ox = f32(d, op6 + 20), w = 512 * 20 * f32(d, op6 + 12);
        int e0 = entrada(d, spr), nl = u32(d, e0 + 4), pl = u32(d, e0 + 8);
        Set<Integer> capasSel = conjunto(sel);
        Extra x = new Extra(d.length);
        List<byte[]> capas = new ArrayList<>();
        for (int l = 0; l < nl; l++) {
            byte[] ent = Arrays.copyOfRange(d, pl + l * 8, pl + l * 8 + 8);
            if (capasSel.contains(l)) {
                int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
                byte[] ch = Arrays.copyOfRange(d, op, op + nobj * CAMBIO);
                for (int q = 0; q < nobj; q++) {
                    int c = q * CAMBIO;
                    if (u16(ch, c + 2) == 0) continue;
                    double a = f32(ch, c + 12), tx = f32(ch, c + 20);
                    double x1 = tx + a * (ox - w / 2), x2 = tx + a * (ox + w / 2);
                    double lado = (x1 + x2) / 2 >= centro ? 1.0 : -1.0;
                    double fin = lado > 0 ? Math.max(x1, x2) : Math.min(x1, x2);
                    double costura = fin - lado * solape, na = -lado * k;
                    putF(ch, c + 12, na);
                    putF(ch, c + 20, costura + lado * k * w / 2 - na * ox);
                    ch[c + 4] = 0x01;
                }
                byte[] nueva = Arrays.copyOf(ent, 8);
                put32(nueva, 4, x.poner(ch));
                capas.add(nueva);
            }
            capas.add(ent);
        }
        int tabla = x.poner(unir(capas));
        byte[] o = x.terminar(d);
        put32(o, e0 + 4, capas.size());
        put32(o, e0 + 8, tabla);
        return o;
    }

    /** escalar.py: multiplica por k el ancho de todas las apariciones de un símbolo en un sprite (a y b; o a y c). */
    static byte[] escalar(byte[] d0, int spr, int sim, double k, boolean horizontal) {
        byte[] d = d0.clone();
        int e0 = entrada(d, spr), nl = u32(d, e0 + 4), pl = u32(d, e0 + 8), n = 0;
        for (int l = 0; l < nl; l++) {
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            for (int q = 0; q < nobj; q++) {
                int c = op + q * CAMBIO;
                if (u16(d, c + 2) != sim) continue;
                if (horizontal) {
                    double a = f32(d, c + 12), cc = f32(d, c + 24);
                    putF(d, c + 12, a * k);
                    putF(d, c + 24, cc * k);
                } else {
                    double a = f32(d, c + 12), b = f32(d, c + 16);
                    putF(d, c + 12, a * k);
                    putF(d, c + 16, b * k);
                }
                d[c + 4] = 0x01;
                n++;
            }
        }
        if (n == 0) throw new IllegalArgumentException("no está el símbolo " + sim + " en el sprite " + spr);
        return d;
    }

    /** simbolo.py: cambia un símbolo por otro en capas concretas de un sprite. */
    static byte[] simbolo(byte[] d0, int spr, int[] sel, int viejo, int nuevo) {
        byte[] d = d0.clone();
        int e0 = entrada(d, spr), pl = u32(d, e0 + 8), n = 0;
        for (int l : conjunto(sel)) {
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            for (int q = 0; q < nobj; q++)
                if (u16(d, op + q * CAMBIO + 2) == viejo) { put16(d, op + q * CAMBIO + 2, nuevo); n++; }
        }
        if (n == 0) throw new IllegalArgumentException("no está el símbolo " + viejo + " en esas capas");
        return d;
    }

    /** ajustar.py: mueve DX hacia el centro, pone Y y la escala vertical, y si voltear refleja cada pieza. */
    static byte[] ajustar(byte[] d0, int spr, int[] sel, double centro, double dx, double y, double sy, boolean voltear) {
        byte[] d = d0.clone();
        int e0 = entrada(d, spr), pl = u32(d, e0 + 8), n = 0;
        for (int l : conjunto(sel)) {
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            for (int q = 0; q < nobj; q++) {
                int c = op + q * CAMBIO;
                if (u16(d, c + 2) == 0) continue;
                double tx = f32(d, c + 20);
                putF(d, c + 20, tx + (tx < centro ? dx : -dx));
                putF(d, c + 28, sy);
                if (voltear) {
                    double a = f32(d, c + 12), b = f32(d, c + 16);
                    putF(d, c + 12, -a);
                    putF(d, c + 16, -b);
                }
                putF(d, c + 32, y);
                d[c + 4] = 0x01;
                n++;
            }
        }
        if (n == 0) throw new IllegalArgumentException("no hay piezas en esas capas");
        return d;
    }

    /** cortinas.py (playerselect): junto a cada cortina (símbolo 13) del sprite 0, una copia reflejada a G hacia fuera. */
    static byte[] cortinas(byte[] d, double g) {
        final int cortina = 13;
        int e0 = entrada(d, 0), nl = u32(d, e0 + 4), pl = u32(d, e0 + 8), nuevas = 0;
        Extra x = new Extra(d.length);
        List<byte[]> capas = new ArrayList<>();
        for (int l = 0; l < nl; l++) {
            byte[] ent = Arrays.copyOfRange(d, pl + l * 8, pl + l * 8 + 8);
            capas.add(ent);
            int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
            byte[] ch = Arrays.copyOfRange(d, op, op + nobj * CAMBIO);
            boolean hay = false;
            for (int q = 0; q < nobj; q++) if (u16(ch, q * CAMBIO + 2) == cortina) hay = true;
            if (!hay) continue;
            for (int q = 0; q < nobj; q++) {
                int c = q * CAMBIO, sim = u16(ch, c + 2);
                if (sim == cortina) {
                    double a = f32(ch, c + 12), tx = f32(ch, c + 20), s = a > 0 ? 1.0 : -1.0;
                    putF(ch, c + 12, -a);
                    putF(ch, c + 20, tx - s * g);
                    ch[c + 4] = (byte) (-a < 0 ? 0x01 : 0x02);
                } else if (sim != 0) {
                    put16(ch, c + 2, 0);
                    ch[c + 4] = 0;
                }
            }
            byte[] nueva = Arrays.copyOf(ent, 8);
            put32(nueva, 4, x.poner(ch));
            capas.add(nueva);
            nuevas++;
        }
        if (nuevas == 0) throw new IllegalArgumentException("no encontré capas con cortinas");
        int tabla = x.poner(unir(capas));
        byte[] o = x.terminar(d);
        put32(o, e0 + 4, capas.size());
        put32(o, e0 + 8, tabla);
        return o;
    }

    /** Sprites (en el orden de la tabla) que colocan el símbolo sim en alguna capa. */
    static List<Integer> usan(byte[] d, int sim) {
        int ns = u16(d, 2), osp = u32(d, 12);
        List<Integer> r = new ArrayList<>();
        for (int k = 0; k < ns; k++) {
            int e = osp + k * SPR, nl = u32(d, e + 4), pl = u32(d, e + 8);
            boolean hay = false;
            for (int l = 0; l < nl && !hay; l++) {
                int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
                for (int q = 0; q < nobj && !hay; q++) if (u16(d, op + q * CAMBIO + 2) == sim) hay = true;
            }
            if (hay) r.add(u16(d, e));
        }
        return r;
    }

    /** Plan de una Cinematic_Boss: {símbolo, factor}: los del panel (capa 0) x1.1 y los del marco x1.25. */
    static List<double[]> planCinematica(byte[] d) {
        int ni = u16(d, 0), ns = u16(d, 2), oi = u32(d, 8), osp = u32(d, 12);
        Map<Integer, int[]> imgs = new HashMap<>();
        for (int k = 0; k < ni; k++) {
            int e = oi + k * 0x38;
            imgs.put(u16(d, e + 4), new int[] {u32(d, e + 0x20), u32(d, e + 0x24)});
        }
        Map<Integer, List<List<double[]>>> spr = new HashMap<>();   // capas -> piezas {símbolo, x}
        for (int k = 0; k < ns; k++) {
            int e = osp + k * SPR, sid = u16(d, e), nl = u32(d, e + 4), pl = u32(d, e + 8);
            List<List<double[]>> capas = new ArrayList<>();
            for (int l = 0; l < nl; l++) {
                int nobj = u16(d, pl + l * 8 + 2), op = u32(d, pl + l * 8 + 4);
                List<double[]> piezas = new ArrayList<>();
                for (int q = 0; q < nobj; q++)
                    piezas.add(new double[] {u16(d, op + q * CAMBIO + 2), f32(d, op + q * CAMBIO + 20)});
                capas.add(piezas);
            }
            spr.put(sid, capas);
        }
        List<double[]> plan = new ArrayList<>();
        List<List<double[]>> capas = spr.get(0);
        if (capas == null || capas.isEmpty()) return plan;
        TreeSet<Integer> panel = new TreeSet<>(), marco = new TreeSet<>();
        for (double[] p : capas.get(0)) if (p[0] != 0) panel.add((int) p[0]);
        for (int l = 1; l < capas.size(); l++) {
            List<double[]> vis = new ArrayList<>();
            for (double[] p : capas.get(l)) if (p[0] != 0) vis.add(p);
            if (vis.isEmpty()) continue;
            boolean todos = true;
            for (double[] p : vis)
                if (!grande((int) p[0], imgs, spr, new HashSet<>()) || Math.abs(p[1] - 8000) >= 400) todos = false;
            if (todos) for (double[] p : vis) marco.add((int) p[0]);
        }
        for (int s : panel) plan.add(new double[] {s, 1.1});
        for (int s : marco) if (!panel.contains(s)) plan.add(new double[] {s, 1.25});
        return plan;
    }

    private static boolean grande(int s, Map<Integer, int[]> imgs, Map<Integer, List<List<double[]>>> spr, Set<Integer> v) {
        int[] im = imgs.get(s);
        if (im != null) return im[0] == 512 && im[1] == 512;
        List<List<double[]>> capas = spr.get(s);
        if (capas == null || !v.add(s)) return false;
        for (List<double[]> capa : capas)
            for (double[] p : capa) if (p[0] != 0 && grande((int) p[0], imgs, spr, v)) return true;
        return false;
    }

    // ---------------------------------------------------------------- utilidades

    /** Datos que se añaden al final del .baf, alineados a 4 como en las herramientas en Python. */
    private static final class Extra {
        final int base;
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        Extra(int base) { this.base = base; }
        int poner(byte[] x) {
            while ((base + b.size()) % 4 != 0) b.write(0);
            int p = base + b.size();
            b.write(x, 0, x.length);
            return p;
        }
        byte[] terminar(byte[] d) {
            byte[] e = b.toByteArray(), o = Arrays.copyOf(d, d.length + e.length);
            System.arraycopy(e, 0, o, d.length, e.length);
            return o;
        }
    }

    private static int entrada(byte[] d, int spr) {
        int ns = u16(d, 2), osp = u32(d, 12);
        for (int k = 0; k < ns; k++) if (u16(d, osp + k * SPR) == spr) return osp + k * SPR;
        throw new IllegalArgumentException("no está el sprite " + spr);
    }

    private static Set<Integer> conjunto(int[] v) {
        Set<Integer> s = new TreeSet<>();
        for (int x : v) s.add(x);
        return s;
    }

    private static byte[] unir(List<byte[]> l) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] x : l) b.write(x, 0, x.length);
        return b.toByteArray();
    }

    private static byte[] leer(File anim, String nombre) throws IOException {
        File f = Mods.buscar(anim, nombre);
        if (f == null) throw new IOException("no está " + nombre);
        return Cabezas.descomprimir(f);
    }

    private static int guardar(File anim, File destino, String nombre, byte[] d) throws IOException {
        File f = Mods.buscar(anim, nombre);
        escribir(new File(destino, f != null ? f.getName() : nombre), Mochila.comprimir(d));
        return 1;
    }

    /** Ruta dentro de dir sin distinguir mayúsculas (carpetas). */
    private static File buscarRuta(File dir, String... partes) {
        File actual = dir;
        for (String p : partes) {
            File[] hijos = actual.listFiles();
            File sig = null;
            if (hijos != null) for (File h : hijos) if (h.isDirectory() && h.getName().equalsIgnoreCase(p)) sig = h;
            if (sig == null) return null;
            actual = sig;
        }
        return actual;
    }

    private static void escribir(File f, byte[] datos) throws IOException {
        try (OutputStream o = new FileOutputStream(f)) { o.write(datos); }
    }

    private static void texto(File f, String s) throws IOException { escribir(f, s.getBytes(StandardCharsets.UTF_8)); }

    private static int u16(byte[] d, int o) { return ((d[o] & 0xFF) << 8) | (d[o + 1] & 0xFF); }
    private static int u32(byte[] d, int o) {
        return ((d[o] & 0xFF) << 24) | ((d[o + 1] & 0xFF) << 16) | ((d[o + 2] & 0xFF) << 8) | (d[o + 3] & 0xFF);
    }
    private static double f32(byte[] d, int o) { return Float.intBitsToFloat(u32(d, o)); }
    private static void put16(byte[] d, int o, int v) { d[o] = (byte) (v >>> 8); d[o + 1] = (byte) v; }
    private static void put32(byte[] d, int o, int v) {
        d[o] = (byte) (v >>> 24); d[o + 1] = (byte) (v >>> 16); d[o + 2] = (byte) (v >>> 8); d[o + 3] = (byte) v;
    }
    private static void putF(byte[] d, int o, double v) { put32(d, o, Float.floatToIntBits((float) v)); }
}
