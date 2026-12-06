package com.bbt.recomp;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Playlists del editor de niveles: listar, exportar a un zip e importar desde un zip.
 * Sin nada de Android, para poder probarlo en el PC.
 *
 * Formato (medido en el port; el runtime guarda el contenido en files/data/bbt/<perfil>/58410A30/):
 * - 00000001/L_<nombre>/#PlaylistInfo#: 504 bytes. 0x08 perfil que la creó (u64 BE), 0x10 número de niveles
 *   (u32 BE) y, desde 0x14, un hueco de 32 bytes por nivel con su nombre en UTF-16 BE (hasta 15 niveles).
 * - 00000001/L_<nombre>/<nivel>: 16 bytes de cabecera (byte 1 ancho, byte 2 alto, ajustes) + ancho*alto bytes
 *   de mapa (un byte por casilla, fila a fila).
 * - Headers/00000001/L_<nombre>.header: XCONTENT_AGGREGATE_DATA del runtime (0x148 bytes, big-endian):
 *   dispositivo, tipo, nombre visible (UTF-16), carpeta, perfil y juego. El juego lista las playlists con ella.
 *
 * Un zip exportado lleva, por playlist, L_<nombre>/ (índice y niveles) y L_<nombre>.header. Al importar se
 * acepta además una playlist sin cabecera (archivos sueltos extraídos de una 360, o una carpeta) y una copia
 * de seguridad del lanzador: cada #PlaylistInfo# del zip es una playlist.
 */
final class Playlists {
    /** Contenido del juego para el perfil del runtime, relativo a getExternalFilesDir(null). */
    static final String RAIZ = "data/bbt/B13EBABEBABEBABE/58410A30";
    static final long PERFIL = 0xB13EBABEBABEBABEL;
    static final int JUEGO = 0x58410A30;
    static final String TIPO = "00000001", INDICE = "#PlaylistInfo#", PREFIJO = "L_";
    static final int TAM_INDICE = 504, MAX_NIVELES = 15, HUECO_NIVEL = 32, TAM_CABECERA = 0x148;
    static final int MAX_LETRAS = 20, MAX_BYTES_NOMBRE = 38;   // nombre de la playlist (la carpeta cabe en 42 bytes)
    // Límites al leer un zip: una playlist ocupa unos 10 KB.
    static final int MAX_ARCHIVO = 64 * 1024, MAX_TOTAL = 16 * 1024 * 1024, MAX_ENTRADAS = 4000;
    private static final String PROHIBIDOS = "/\\:*?\"<>|";

    static final class Playlist {
        final String carpeta, nombre;
        final int niveles;

        Playlist(String carpeta, String nombre, int niveles) {
            this.carpeta = carpeta;
            this.nombre = nombre;
            this.niveles = niveles;
        }
    }

    static final class Resultado {
        final List<String> importadas = new ArrayList<>(), omitidas = new ArrayList<>();
    }

    private Playlists() {}

    // ---- Listar ----

    /** Playlists instaladas (carpetas con #PlaylistInfo#), por nombre. */
    static List<Playlist> listar(File raiz) {
        List<Playlist> lista = new ArrayList<>();
        File[] carpetas = new File(raiz, TIPO).listFiles();
        if (carpetas == null) return lista;
        for (File c : carpetas) {
            File indice = new File(c, INDICE);
            if (!c.isDirectory() || !indice.isFile()) continue;
            int niveles = 0;
            try {
                byte[] d = leer(indice, TAM_INDICE);
                if (d.length >= 0x14) niveles = Math.max(0, Math.min(MAX_NIVELES, u32(d, 0x10)));
            } catch (IOException e) {
                // Índice ilegible: se lista igual, con 0 niveles.
            }
            String nombre = null;
            File cab = cabecera(raiz, c.getName());
            if (cab.isFile()) {
                try {
                    nombre = nombreDeCabecera(leer(cab, TAM_CABECERA * 2));
                } catch (IOException e) {
                    nombre = null;
                }
            }
            if (nombre == null) nombre = sinPrefijo(c.getName());
            lista.add(new Playlist(c.getName(), nombre, niveles));
        }
        lista.sort((a, b) -> a.nombre.compareToIgnoreCase(b.nombre));
        return lista;
    }

    // ---- Exportar ----

    /** Escribe las playlists en un zip y cierra el destino. Devuelve cuántas se han exportado (se saltan las rotas). */
    static int exportar(File raiz, List<Playlist> cuales, OutputStream destino) throws IOException {
        int hechas = 0;
        try (ZipOutputStream zip = new ZipOutputStream(destino)) {
            for (Playlist p : cuales) {
                // Primero se lee todo: una playlist incompleta no deja entradas a medias en el zip.
                Map<String, byte[]> archivos = new LinkedHashMap<>();
                try {
                    File dir = new File(new File(raiz, TIPO), p.carpeta);
                    byte[] indice = leer(new File(dir, INDICE), TAM_INDICE);
                    archivos.put(p.carpeta + "/" + INDICE, indice);
                    for (String nivel : nombresNiveles(indice))
                        archivos.put(p.carpeta + "/" + nivel, leer(new File(dir, nivel), MAX_ARCHIVO));
                    File cab = cabecera(raiz, p.carpeta);
                    archivos.put(p.carpeta + ".header",
                            cab.isFile() ? leer(cab, TAM_CABECERA * 2) : crearCabecera(p.nombre, p.carpeta));
                } catch (IOException e) {
                    continue;
                }
                for (Map.Entry<String, byte[]> a : archivos.entrySet()) {
                    zip.putNextEntry(new ZipEntry(a.getKey()));
                    zip.write(a.getValue());
                    zip.closeEntry();
                }
                hechas++;
            }
        }
        return hechas;
    }

    /** Nombre seguro para el archivo exportado (letras, números, espacio, _ y -). */
    static String nombreArchivo(String nombre) {
        StringBuilder sb = new StringBuilder();
        nombre.codePoints().forEach(cp -> sb.appendCodePoint(
                Character.isLetterOrDigit(cp) || cp == ' ' || cp == '_' || cp == '-' ? cp : '_'));
        String s = sb.toString().trim();
        if (s.length() > 40) s = s.substring(0, 40).trim();
        return s.isEmpty() ? "playlist" : s;
    }

    // ---- Importar ----

    /** Instala las playlists válidas del zip sin sustituir ninguna existente (si el nombre ya existe, "Nombre 2"). */
    static Resultado importar(InputStream entrada, String nombreZip, File raiz) throws IOException {
        Map<String, byte[]> archivos = leerZip(entrada);
        Resultado r = new Resultado();
        List<String> dirs = new ArrayList<>();
        for (String ruta : archivos.keySet())
            if (base(ruta).equals(INDICE)) dirs.add(padre(ruta));
        Set<String> usados = nombresEnUso(raiz);
        for (String dir : dirs) {
            String nombre = nombreDeCabecera(buscarCabecera(archivos, dir));
            if (nombre == null)
                nombre = sinPrefijo(dir.isEmpty() ? sinExtension(base(nombreZip == null ? "Playlist" : nombreZip)) : base(dir));
            nombre = limpiar(nombre);
            if (!valida(archivos, dir)) {
                r.omitidas.add(nombre);
                continue;
            }
            String libre = nombreLibre(nombre, usados);
            try {
                instalar(raiz, archivos, dir, libre);
            } catch (IOException e) {
                r.omitidas.add(nombre);
                continue;
            }
            usados.add(libre.toLowerCase(Locale.ROOT));
            r.importadas.add(libre);
        }
        return r;
    }

    private static Map<String, byte[]> leerZip(InputStream entrada) throws IOException {
        Map<String, byte[]> archivos = new LinkedHashMap<>();
        ZipInputStream zip = new ZipInputStream(entrada);
        byte[] buf = new byte[16384];
        int entradas = 0;
        long total = 0;
        ZipEntry e;
        while ((e = zip.getNextEntry()) != null) {
            if (++entradas > MAX_ENTRADAS) throw new IOException("demasiadas entradas en el zip");
            String ruta = normalizar(e.getName());
            if (e.isDirectory() || ruta == null) continue;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int n;
            while ((n = zip.read(buf)) > 0 && b.size() <= MAX_ARCHIVO) b.write(buf, 0, n);
            if (b.size() > MAX_ARCHIVO) continue;   // demasiado grande para ser de una playlist (p. ej. la partida)
            total += b.size();
            if (total > MAX_TOTAL) throw new IOException("zip demasiado grande");
            archivos.put(ruta, b.toByteArray());
        }
        return archivos;
    }

    /** Ruta de una entrada del zip con "/", sin "./" ni "/" inicial; null si es peligrosa o basura del sistema. */
    static String normalizar(String nombre) {
        List<String> partes = new ArrayList<>();
        for (String p : nombre.replace('\\', '/').split("/")) {
            if (p.isEmpty() || p.equals(".")) continue;
            if (p.equals("..") || p.equals("__MACOSX") || p.indexOf('\0') >= 0) return null;
            partes.add(p);
        }
        if (partes.isEmpty()) return null;
        String ultimo = partes.get(partes.size() - 1);
        if (ultimo.equals(".DS_Store") || ultimo.startsWith("._")) return null;
        return String.join("/", partes);
    }

    /** El índice y todos sus niveles tienen el formato del juego. */
    static boolean valida(Map<String, byte[]> archivos, String dir) {
        byte[] indice = archivos.get(unir(dir, INDICE));
        if (indice == null || indice.length != TAM_INDICE) return false;
        int n = u32(indice, 0x10);
        if (n < 1 || n > MAX_NIVELES) return false;
        Set<String> vistos = new HashSet<>();
        for (int i = 0; i < n; i++) {
            String nombre = nombreNivel(indice, i);
            if (!nombreNivelValido(nombre) || !vistos.add(nombre.toLowerCase(Locale.ROOT))) return false;
            if (!nivelValido(archivos.get(unir(dir, nombre)))) return false;
        }
        return true;
    }

    static boolean nivelValido(byte[] d) {
        if (d == null || d.length < 16) return false;
        int ancho = d[1] & 0xFF, alto = d[2] & 0xFF;
        return ancho > 0 && alto > 0 && d.length == 16 + ancho * alto;
    }

    private static void instalar(File raiz, Map<String, byte[]> archivos, String dir, String nombre)
            throws IOException {
        String carpeta = PREFIJO + nombre;
        File destino = new File(new File(raiz, TIPO), carpeta);
        File cab = cabecera(raiz, carpeta);
        if (destino.exists() || cab.exists()) throw new IOException("ya existe " + carpeta);
        try {
            if (!destino.mkdirs()) throw new IOException("no se pudo crear " + destino);
            byte[] indice = archivos.get(unir(dir, INDICE)).clone();
            escribirU64(indice, 0x08, PERFIL);   // tu perfil: la playlist es editable como las tuyas
            escribir(new File(destino, INDICE), indice);
            for (String nivel : nombresNiveles(indice)) escribir(new File(destino, nivel), archivos.get(unir(dir, nivel)));
            File padreCab = cab.getParentFile();
            if (padreCab != null && !padreCab.isDirectory() && !padreCab.mkdirs())
                throw new IOException("no se pudo crear " + padreCab);
            byte[] nueva = crearCabecera(nombre, carpeta);
            byte[] plantilla = plantillaCabecera(raiz);   // dispositivo y tipo, tal como los escribe el juego
            if (plantilla != null) System.arraycopy(plantilla, 0, nueva, 0, 8);
            escribir(cab, nueva);   // la última: sin ella el juego no la lista con su nombre
        } catch (IOException e) {
            borrar(destino);
            cab.delete();
            throw e;
        }
    }

    // ---- Nombres ----

    /** Nombre visible válido como carpeta: sin caracteres prohibidos, hasta 20 letras y 38 bytes. */
    static String limpiar(String nombre) {
        StringBuilder sb = new StringBuilder();
        nombre.codePoints().forEach(cp -> sb.appendCodePoint(cp < 0x20 || cp == 0x7F || PROHIBIDOS.indexOf(cp) >= 0 ? '_' : cp));
        String s = recortar(sb.toString().trim(), 0);
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1).trim();
        return s.isEmpty() ? "Playlist" : s;
    }

    /** Recorta para que, con `reservar` letras/bytes más, quepa en MAX_LETRAS letras y MAX_BYTES_NOMBRE bytes. */
    private static String recortar(String s, int reservar) {
        int[] cps = s.codePoints().toArray();
        int n = Math.min(cps.length, Math.max(0, MAX_LETRAS - reservar));
        while (n > 0 && new String(cps, 0, n).getBytes(StandardCharsets.UTF_8).length > MAX_BYTES_NOMBRE - reservar) n--;
        return new String(cps, 0, n).trim();
    }

    private static String nombreLibre(String nombre, Set<String> usados) {
        if (!usados.contains(nombre.toLowerCase(Locale.ROOT))) return nombre;
        for (int i = 2; i < 1000; i++) {
            String sufijo = " " + i;
            String c = recortar(nombre, sufijo.length()) + sufijo;
            if (!usados.contains(c.toLowerCase(Locale.ROOT))) return c;
        }
        return recortar(nombre, 8) + " " + System.currentTimeMillis() % 100000;
    }

    /** Nombres ocupados (en minúsculas: el almacenamiento del teléfono no distingue mayúsculas). */
    private static Set<String> nombresEnUso(File raiz) {
        Set<String> usados = new HashSet<>();
        for (Playlist p : listar(raiz)) usados.add(p.nombre.toLowerCase(Locale.ROOT));
        String[] carpetas = new File(raiz, TIPO).list();
        if (carpetas != null) for (String c : carpetas) usados.add(sinPrefijo(c).toLowerCase(Locale.ROOT));
        String[] cabeceras = new File(raiz, "Headers/" + TIPO).list();
        if (cabeceras != null)
            for (String c : cabeceras) usados.add(sinPrefijo(sinExtension(c)).toLowerCase(Locale.ROOT));
        return usados;
    }

    static String nombreNivel(byte[] indice, int i) {
        int inicio = 0x14 + HUECO_NIVEL * i;
        StringBuilder sb = new StringBuilder();
        for (int p = inicio; p + 1 < Math.min(inicio + HUECO_NIVEL, indice.length); p += 2) {
            char c = (char) (((indice[p] & 0xFF) << 8) | (indice[p + 1] & 0xFF));
            if (c == 0) break;
            sb.append(c);
        }
        return sb.toString();
    }

    private static List<String> nombresNiveles(byte[] indice) throws IOException {
        if (indice.length < 0x14) throw new IOException("índice demasiado corto");
        int n = u32(indice, 0x10);
        if (n < 0 || n > MAX_NIVELES) throw new IOException("número de niveles no válido");
        List<String> nombres = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String nombre = nombreNivel(indice, i);
            if (!nombreNivelValido(nombre)) throw new IOException("nombre de nivel no válido");
            nombres.add(nombre);
        }
        return nombres;
    }

    static boolean nombreNivelValido(String s) {
        if (s.isEmpty() || s.equals(".") || s.equals("..") || s.equals(INDICE)) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F || PROHIBIDOS.indexOf(c) >= 0) return false;
        }
        return true;
    }

    // ---- Cabecera del runtime (XCONTENT_AGGREGATE_DATA, big-endian) ----

    static File cabecera(File raiz, String carpeta) {
        return new File(raiz, "Headers/" + TIPO + "/" + carpeta + ".header");
    }

    /** Como las que crea el juego: disco duro (1), tipo 1, nombre visible, carpeta, perfil 0 y juego. */
    static byte[] crearCabecera(String nombre, String carpeta) {
        byte[] c = new byte[TAM_CABECERA];
        escribirU32(c, 0x00, 1);
        escribirU32(c, 0x04, 1);
        byte[] visible = nombre.getBytes(StandardCharsets.UTF_16BE);
        System.arraycopy(visible, 0, c, 0x08, Math.min(visible.length, 254));
        byte[] archivo = carpeta.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(archivo, 0, c, 0x108, Math.min(archivo.length, 42));
        escribirU32(c, 0x140, JUEGO);
        return c;
    }

    /** Primeros 8 bytes (dispositivo y tipo) de una cabecera que ya haya escrito el juego; null si no hay ninguna. */
    private static byte[] plantillaCabecera(File raiz) {
        File[] cabeceras = new File(raiz, "Headers/" + TIPO).listFiles();
        if (cabeceras == null) return null;
        for (File f : cabeceras) {
            try {
                byte[] c = leer(f, TAM_CABECERA * 2);
                if (c.length >= TAM_CABECERA && u32(c, 0x140) == JUEGO) return Arrays.copyOf(c, 8);
            } catch (IOException e) {
                // Se prueba con la siguiente.
            }
        }
        return null;
    }

    static String nombreDeCabecera(byte[] c) {
        if (c == null || c.length < 0x108) return null;
        StringBuilder sb = new StringBuilder();
        for (int p = 0x08; p + 1 < 0x108; p += 2) {
            char ch = (char) (((c[p] & 0xFF) << 8) | (c[p + 1] & 0xFF));
            if (ch == 0) break;
            sb.append(ch);
        }
        String s = sb.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** Cabecera de la playlist del zip: junto a su carpeta o, si no, la del mismo nombre más cercana (copias de seguridad). */
    private static byte[] buscarCabecera(Map<String, byte[]> archivos, String dir) {
        if (dir.isEmpty()) return null;
        byte[] junto = archivos.get(unir(padre(dir), base(dir) + ".header"));
        if (junto != null) return junto;
        String buscado = base(dir) + ".header";
        byte[] mejor = null;
        int comun = -1;
        for (Map.Entry<String, byte[]> a : archivos.entrySet()) {
            if (!base(a.getKey()).equals(buscado)) continue;
            int k = prefijoComun(a.getKey(), dir);
            if (k > comun) {
                comun = k;
                mejor = a.getValue();
            }
        }
        return mejor;
    }

    // ---- Utilidades ----

    static String sinPrefijo(String s) {
        return s.startsWith(PREFIJO) && s.length() > PREFIJO.length() ? s.substring(PREFIJO.length()) : s;
    }

    private static String sinExtension(String s) {
        int i = s.lastIndexOf('.');
        return i > 0 ? s.substring(0, i) : s;
    }

    private static String base(String ruta) {
        int i = ruta.lastIndexOf('/');
        return i < 0 ? ruta : ruta.substring(i + 1);
    }

    private static String padre(String ruta) {
        int i = ruta.lastIndexOf('/');
        return i < 0 ? "" : ruta.substring(0, i);
    }

    private static String unir(String dir, String nombre) {
        return dir.isEmpty() ? nombre : dir + "/" + nombre;
    }

    private static int prefijoComun(String a, String b) {
        int n = Math.min(a.length(), b.length()), i = 0;
        while (i < n && a.charAt(i) == b.charAt(i)) i++;
        return i;
    }

    static int u32(byte[] d, int p) {
        return ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }

    private static void escribirU32(byte[] d, int p, int v) {
        for (int i = 0; i < 4; i++) d[p + i] = (byte) (v >>> (24 - 8 * i));
    }

    private static void escribirU64(byte[] d, int p, long v) {
        for (int i = 0; i < 8; i++) d[p + i] = (byte) (v >>> (56 - 8 * i));
    }

    private static byte[] leer(File f, int max) throws IOException {
        if (!f.isFile() || f.length() > max) throw new IOException("no se puede leer " + f);
        try (InputStream in = new FileInputStream(f)) {
            byte[] d = new byte[(int) f.length()];
            int leidos = 0, n;
            while (leidos < d.length && (n = in.read(d, leidos, d.length - leidos)) > 0) leidos += n;
            return leidos == d.length ? d : Arrays.copyOf(d, leidos);
        }
    }

    private static void escribir(File f, byte[] d) throws IOException {
        try (OutputStream out = new FileOutputStream(f)) {
            out.write(d);
        }
    }

    private static void borrar(File f) {
        File[] hijos = f.listFiles();
        if (hijos != null) for (File h : hijos) borrar(h);
        f.delete();
    }
}
