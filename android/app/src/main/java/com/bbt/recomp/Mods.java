package com.bbt.recomp;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Mods por capas (Java puro, sin Android). Cada mod es una carpeta en files/mods con mod.json (nombre, autor, version,
 * descripcion), portada.png opcional, la carpeta texturas opcional (PNG por hash) y archivos con la misma estructura
 * que el juego (GameData/...). El runtime lee files/mods_activos.txt (un mod por línea, el de más prioridad primero)
 * y aplica sus archivos y texturas sobre los del juego al iniciar. Aquí se guarda además files/mods/orden.txt con
 * todos los mods (activos o no) en el orden del lanzador: "1 carpeta" o "0 carpeta".
 */
final class Mods {
    static final String CARPETA = "mods", ORDEN = "orden.txt", ACTIVOS = "mods_activos.txt";

    static final class Mod {
        String carpeta, nombre, autor = "", version = "", descripcion = "";
        File dir, portada;
        boolean activo = true;
        int conflictos;   // archivos que también trae un mod activo con más prioridad (solo si este está activo)
    }

    /** Error de instalación; motivo: "sin_ficha" (no hay mod.json) o "zip" (zip no válido o vacío). */
    static final class ErrorMod extends IOException {
        final String motivo;
        ErrorMod(String motivo) { super(motivo); this.motivo = motivo; }
    }

    static File dirMods(File base) { return new File(base, CARPETA); }

    /** BBT_MODS_LANZADOR: mods que crea y mantiene el lanzador (pantalla ancha, mochila propia). En la lista de mods
     *  se ven en gris, sin apagar, borrar ni mover; se controlan desde sus ajustes. */
    static boolean delLanzador(Mod m) {
        return AnchoFondos.CARPETA.equals(m.carpeta) || "Mochila propia".equals(m.nombre);
    }

    /** Los mods instalados en el orden guardado; los nuevos (sin entrada en orden.txt) van primero y activos. */
    static List<Mod> listar(File base) {
        File raiz = dirMods(base);
        Map<String, Mod> porCarpeta = new HashMap<>();
        File[] dirs = raiz.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (!d.isDirectory() || d.getName().startsWith(".")) continue;
                Mod m = leerFicha(d);
                porCarpeta.put(d.getName(), m);
            }
        }
        List<Mod> ordenados = new ArrayList<>();
        Set<String> vistos = new HashSet<>();
        for (String linea : leerLineas(new File(raiz, ORDEN))) {
            if (linea.length() < 3 || linea.charAt(1) != ' ') continue;
            String carpeta = linea.substring(2);
            Mod m = porCarpeta.get(carpeta);
            if (m == null || !vistos.add(carpeta)) continue;
            m.activo = linea.charAt(0) == '1';
            ordenados.add(m);
        }
        List<Mod> nuevos = new ArrayList<>();
        for (Map.Entry<String, Mod> e : porCarpeta.entrySet())
            if (!vistos.contains(e.getKey())) nuevos.add(e.getValue());
        nuevos.sort((a, b) -> a.carpeta.compareToIgnoreCase(b.carpeta));
        nuevos.addAll(ordenados);
        calcularConflictos(nuevos);
        return nuevos;
    }

    static Mod leerFicha(File dir) {
        Mod m = new Mod();
        m.dir = dir;
        m.carpeta = dir.getName();
        m.nombre = dir.getName();
        File ficha = buscar(dir, "mod.json");
        if (ficha != null) {
            String json = leerTexto(ficha);
            String v;
            if ((v = campo(json, "nombre")) != null && !v.trim().isEmpty()) m.nombre = v.trim();
            if ((v = campo(json, "autor")) != null) m.autor = v.trim();
            if ((v = campo(json, "version")) != null) m.version = v.trim();
            if ((v = campo(json, "descripcion")) != null) m.descripcion = v.trim();
        }
        m.portada = buscar(dir, "portada.png");
        return m;
    }

    /** Guarda el orden (todos) y la lista que lee el runtime (solo los activos), y recalcula los conflictos. */
    static void guardar(File base, List<Mod> lista) throws IOException {
        File raiz = dirMods(base);
        raiz.mkdirs();
        StringBuilder orden = new StringBuilder(), activos = new StringBuilder();
        for (Mod m : lista) {
            orden.append(m.activo ? '1' : '0').append(' ').append(m.carpeta).append('\n');
            if (m.activo) activos.append(m.carpeta).append('\n');
        }
        escribir(new File(raiz, ORDEN), orden.toString());
        File f = new File(base, ACTIVOS);
        if (activos.length() == 0) f.delete();
        else escribir(f, activos.toString());
        calcularConflictos(lista);
    }

    /** Para cada mod activo, cuántos de sus archivos (y texturas) trae ya un mod activo con más prioridad. */
    static void calcularConflictos(List<Mod> lista) {
        Set<String> ocupados = new HashSet<>();
        for (Mod m : lista) {
            m.conflictos = 0;
            if (!m.activo) continue;
            Set<String> propios = new HashSet<>();
            archivosDe(m.dir, "", true, propios);
            for (String a : propios) if (ocupados.contains(a)) m.conflictos++;
            ocupados.addAll(propios);
        }
    }

    private static void archivosDe(File dir, String prefijo, boolean raiz, Set<String> salida) {
        File[] hijos = dir.listFiles();
        if (hijos == null) return;
        for (File h : hijos) {
            String n = h.getName();
            if (n.startsWith(".")) continue;
            String bajo = n.toLowerCase(Locale.ROOT);
            if (raiz && (bajo.equals("mod.json") || bajo.equals("portada.png") || bajo.equals("parches.json") || bajo.equals("scripts") || bajo.equals(ORDEN))) continue;
            if (raiz && bajo.equals("texturas") && h.isDirectory()) {
                File[] pngs = h.listFiles();
                if (pngs != null)
                    for (File p : pngs)
                        if (p.getName().length() >= 16 && p.getName().toLowerCase(Locale.ROOT).endsWith(".png"))
                            salida.add("#textura:" + p.getName().substring(0, 16).toLowerCase(Locale.ROOT));
                continue;
            }
            if (h.isDirectory()) archivosDe(h, prefijo + bajo + "/", false, salida);
            else salida.add(prefijo + bajo);
        }
    }

    /**
     * Instala un mod desde un zip. mod.json puede estar en la raíz del zip o dentro de una única carpeta. Si ya hay un
     * mod en la misma carpeta, se sustituye (una versión nueva del mismo mod). Devuelve la carpeta instalada.
     */
    static String instalar(InputStream entrada, String nombreZip, File base) throws IOException {
        File raiz = dirMods(base);
        raiz.mkdirs();
        File tmp = new File(raiz, ".instalando");
        borrarTodo(tmp);
        if (!tmp.mkdirs()) throw new IOException("no se pudo crear " + tmp);
        try {
            int archivos = 0;
            ZipInputStream zip = new ZipInputStream(entrada);
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = zip.getNextEntry()) != null) {
                String ruta = normalizar(e.getName());
                if (ruta == null) continue;   // vacía, absoluta rara o con ".."
                File destino = new File(tmp, ruta);
                if (e.isDirectory()) {
                    destino.mkdirs();
                    continue;
                }
                File padre = destino.getParentFile();
                if (padre != null) padre.mkdirs();
                try (OutputStream out = new FileOutputStream(destino)) {
                    int n;
                    while ((n = zip.read(buf)) > 0) out.write(buf, 0, n);
                }
                archivos++;
            }
            if (archivos == 0) throw new ErrorMod("zip");
            File modRaiz = tmp;
            if (buscar(tmp, "mod.json") == null) {
                File[] hijos = tmp.listFiles();
                File unico = null;
                int dirs = 0, otros = 0;
                if (hijos != null)
                    for (File h : hijos) {
                        if (h.getName().startsWith(".") || h.getName().equals("__MACOSX")) continue;
                        if (h.isDirectory()) { dirs++; unico = h; } else otros++;
                    }
                if (dirs != 1 || otros != 0 || buscar(unico, "mod.json") == null) throw new ErrorMod("sin_ficha");
                modRaiz = unico;
            }
            Mod ficha = leerFicha(modRaiz);
            String carpeta = limpiar(ficha.nombre.equals(modRaiz.getName()) ? sinExtension(nombreZip) : ficha.nombre);
            if (carpeta.isEmpty()) carpeta = "mod";
            File finalDir = new File(raiz, carpeta);
            borrarTodo(finalDir);
            if (!modRaiz.renameTo(finalDir)) throw new IOException("no se pudo mover el mod a " + finalDir);
            // Que quede activo y el primero de la lista.
            List<Mod> lista = listar(base);
            Mod nuevo = null;
            for (Mod m : lista) if (m.carpeta.equals(carpeta)) nuevo = m;
            if (nuevo != null) {
                lista.remove(nuevo);
                nuevo.activo = true;
                lista.add(0, nuevo);
                guardar(base, lista);
            }
            return carpeta;
        } finally {
            borrarTodo(tmp);
        }
    }

    static void borrar(File base, String carpeta) throws IOException {
        borrarTodo(new File(dirMods(base), carpeta));
        List<Mod> lista = listar(base);
        guardar(base, lista);
    }

    // ---- utilidades ----

    /** Ruta de una entrada del zip con "/" y sin ".." ni partes vacías; null si no sirve. */
    static String normalizar(String nombre) {
        String r = nombre.replace('\\', '/');
        StringBuilder sb = new StringBuilder();
        for (String parte : r.split("/")) {
            if (parte.isEmpty() || parte.equals(".")) continue;
            if (parte.equals("..") || parte.contains(":")) return null;
            if (sb.length() > 0) sb.append('/');
            sb.append(parte);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** Nombre de carpeta seguro: letras, números, - y _, en minúsculas, máximo 40. */
    static String limpiar(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_') sb.append(c);
            else if ((c == ' ' || c == '.') && sb.length() > 0 && sb.charAt(sb.length() - 1) != '_') sb.append('_');
            if (sb.length() >= 40) break;
        }
        while (sb.length() > 0 && sb.charAt(sb.length() - 1) == '_') sb.setLength(sb.length() - 1);
        return sb.toString();
    }

    private static String sinExtension(String n) {
        if (n == null) return "";
        int i = n.lastIndexOf('/');
        if (i >= 0) n = n.substring(i + 1);
        i = n.lastIndexOf('.');
        return i > 0 ? n.substring(0, i) : n;
    }

    /** Un hijo de dir con ese nombre, sin distinguir mayúsculas. */
    static File buscar(File dir, String nombre) {
        if (dir == null) return null;
        File[] hijos = dir.listFiles();
        if (hijos != null) for (File h : hijos) if (h.isFile() && h.getName().equalsIgnoreCase(nombre)) return h;
        return null;
    }

    private static final Pattern CAMPO = Pattern.compile("\"([A-Za-z_]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");

    /** Valor de texto de una clave de un JSON plano (sin objetos anidados): basta para mod.json. */
    static String campo(String json, String clave) {
        Matcher m = CAMPO.matcher(json);
        while (m.find()) if (m.group(1).equals(clave)) return desescapar(m.group(2));
        return null;
    }

    private static String desescapar(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) { sb.append(c); continue; }
            char d = s.charAt(++i);
            switch (d) {
                case 'n': sb.append('\n'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (i + 4 < s.length()) {
                        try { sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; }
                        catch (NumberFormatException ex) { sb.append('u'); }
                    }
                    break;
                default: sb.append(d);
            }
        }
        return sb.toString();
    }

    private static List<String> leerLineas(File f) {
        List<String> l = new ArrayList<>();
        if (!f.isFile()) return l;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) l.add(s.trim());
        } catch (IOException ignorada) {
        }
        return l;
    }

    private static String leerTexto(File f) {
        StringBuilder sb = new StringBuilder();
        for (String s : leerLineas(f)) sb.append(s).append('\n');
        String t = sb.toString();
        return t.startsWith("\uFEFF") ? t.substring(1) : t;
    }

    private static void escribir(File f, String texto) throws IOException {
        File tmp = new File(f.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(texto);
        }
        if (!tmp.renameTo(f)) {
            f.delete();
            if (!tmp.renameTo(f)) throw new IOException("no se pudo escribir " + f);
        }
    }

    static void borrarTodo(File f) {
        if (f == null || !f.exists()) return;
        File[] hijos = f.isDirectory() ? f.listFiles() : null;
        if (hijos != null) for (File h : hijos) borrarTodo(h);
        f.delete();
    }
}
