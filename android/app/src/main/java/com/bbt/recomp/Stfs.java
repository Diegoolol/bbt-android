package com.bbt.recomp;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lector de paquetes STFS de Xbox 360 (CON / LIVE / PIRS), Java puro: lista los archivos y los extrae.
 * Basado en StfsContainerDevice del SDK (ReXGlue / Xenia) y en https://free60project.github.io/wiki/STFS.html.
 * Solo lectura. Los paquetes SVOD (juegos grandes de disco) no se admiten.
 */
final class Stfs {
    static final int MAGIA_CON = 0x434F4E20, MAGIA_LIVE = 0x4C495645, MAGIA_PIRS = 0x50495253;
    private static final int BLOQUE = 0x1000;
    private static final int[] POR_NIVEL = {170, 28900, 4913000};
    private static final int FIN_CADENA = 0xFFFFFF;

    /** Un archivo o carpeta del paquete. */
    static final class Entrada {
        String ruta;            // con "/" (p. ej. "GameData/AnimFiles/x.baf")
        boolean carpeta;
        long tamano;
        int bloqueInicial, bloquesAsignados;
    }

    /** Progreso de la extracción (bytes escritos de un total). Devuelve false para cancelar. */
    interface Progreso {
        boolean avance(long hechos, long total, String archivo);
    }

    /** Filtro de archivos a extraer. */
    interface Filtro {
        boolean extraer(String ruta);
    }

    final int magia, tituloId, tipoVolumen;
    final List<Entrada> entradas = new ArrayList<>();
    private final FileChannel canal;
    private final long baseDatos;               // inicio del bloque 0: tamaño de la cabecera redondeado a 0x1000
    private final int tablasPorHash;            // 1 (solo lectura) o 2 (tabla primaria y secundaria)
    private final boolean soloLectura, raizSecundaria;
    private final long totalBloques;
    private final int[] paso = new int[2];
    private final Map<Long, ByteBuffer> tablas = new HashMap<>();

    /** Lee la cabecera y la tabla de archivos. Lanza IOException si no es un paquete STFS válido. */
    Stfs(FileChannel canal) throws IOException {
        this.canal = canal;
        ByteBuffer cab = leer(0, 0x3B0);
        magia = cab.getInt(0);
        if (magia != MAGIA_CON && magia != MAGIA_LIVE && magia != MAGIA_PIRS)
            throw new IOException("no es un paquete de Xbox 360 (CON/LIVE/PIRS)");
        int tamCabecera = cab.getInt(0x340);
        tituloId = cab.getInt(0x360);
        tipoVolumen = cab.getInt(0x3A9);
        if (tipoVolumen != 0) throw new IOException("paquete SVOD: no admitido");
        int flags = cab.get(0x37B) & 0xFF;
        soloLectura = (flags & 1) != 0;
        raizSecundaria = (flags & 2) != 0;
        int bloquesTabla = (cab.get(0x37C) & 0xFF) | ((cab.get(0x37D) & 0xFF) << 8);
        int bloqueTabla = u24le(cab, 0x37E);
        totalBloques = cab.getInt(0x395) & 0xFFFFFFFFL;
        baseDatos = ((tamCabecera + BLOQUE - 1L) / BLOQUE) * BLOQUE;
        tablasPorHash = soloLectura ? 1 : 2;
        paso[0] = POR_NIVEL[0] + tablasPorHash;
        paso[1] = POR_NIVEL[1] + (POR_NIVEL[0] + 1) * tablasPorHash;

        // Tabla de archivos: bloques de 64 entradas de 0x40 bytes, encadenados por las tablas hash.
        List<Entrada> todas = new ArrayList<>();
        int b = bloqueTabla;
        for (int n = 0; n < bloquesTabla && b != FIN_CADENA; n++) {
            ByteBuffer dir = leer(desplazamiento(b), BLOQUE);
            for (int m = 0; m < BLOQUE / 0x40; m++) {
                int o = m * 0x40;
                if (dir.get(o) == 0) break;
                int f = dir.get(o + 0x28) & 0xFF;
                Entrada e = new Entrada();
                String nombre = new String(dir.array(), o, f & 0x3F, StandardCharsets.ISO_8859_1);
                int padre = dir.getShort(o + 0x32) & 0xFFFF;
                if (padre != 0xFFFF && padre >= todas.size()) throw new IOException("tabla de archivos dañada");
                e.ruta = padre == 0xFFFF ? nombre : todas.get(padre).ruta + "/" + nombre;
                e.carpeta = (f & 0x80) != 0;
                e.bloquesAsignados = u24le(dir, o + 0x2C);
                e.bloqueInicial = u24le(dir, o + 0x2F);
                e.tamano = dir.getInt(o + 0x34) & 0xFFFFFFFFL;
                todas.add(e);
            }
            b = siguiente(b);
        }
        entradas.addAll(todas);
    }

    /** Tamaño total de los archivos que pasan el filtro. */
    long tamano(Filtro filtro) {
        long t = 0;
        for (Entrada e : entradas) if (!e.carpeta && filtro.extraer(e.ruta)) t += e.tamano;
        return t;
    }

    /** Extrae a "destino" los archivos que pasan el filtro. Devuelve false si se canceló. */
    boolean extraer(File destino, Filtro filtro, Progreso progreso) throws IOException {
        final long total = tamano(filtro);
        long hechos = 0;
        ByteBuffer buf = ByteBuffer.allocate(1 << 20);
        for (Entrada e : entradas) {
            if (e.carpeta || !filtro.extraer(e.ruta)) continue;
            File f = new File(destino, e.ruta);
            File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("no se pudo crear " + dir);
            if (progreso != null && !progreso.avance(hechos, total, e.ruta)) return false;
            try (FileOutputStream out = new FileOutputStream(f); FileChannel w = out.getChannel()) {
                long quedan = e.tamano;
                int b = e.bloqueInicial;
                long tramoInicio = -1;
                int tramoLargo = 0;
                int bloques = 0;
                while (quedan > 0) {
                    if (b == FIN_CADENA) throw new IOException("cadena de bloques incompleta en " + e.ruta);
                    long off = desplazamiento(b);
                    int n = (int) Math.min(BLOQUE, quedan);
                    // Junta bloques contiguos en el archivo para leer de una vez (hasta 1 MB).
                    if (tramoInicio >= 0 && off == tramoInicio + tramoLargo && tramoLargo + n <= buf.capacity()) {
                        tramoLargo += n;
                    } else {
                        if (tramoInicio >= 0) copiar(w, buf, tramoInicio, tramoLargo);
                        tramoInicio = off;
                        tramoLargo = n;
                    }
                    quedan -= n;
                    hechos += n;
                    bloques++;
                    if (quedan > 0) b = siguiente(b);
                    if ((bloques & 255) == 0 && progreso != null && !progreso.avance(hechos, total, e.ruta)) return false;
                }
                if (tramoInicio >= 0) copiar(w, buf, tramoInicio, tramoLargo);
            }
            if (f.length() != e.tamano) throw new IOException("tamaño incorrecto al extraer " + e.ruta);
        }
        if (progreso != null) progreso.avance(total, total, "");
        return true;
    }

    /** Lee un archivo del paquete entero en memoria (para archivos pequeños, p. ej. comprobar default.xex). */
    byte[] leerArchivo(String ruta) throws IOException {
        for (Entrada e : entradas) {
            if (e.carpeta || !e.ruta.equalsIgnoreCase(ruta)) continue;
            if (e.tamano > (256L << 20)) throw new IOException("archivo demasiado grande");
            byte[] datos = new byte[(int) e.tamano];
            int hecho = 0, b = e.bloqueInicial;
            while (hecho < datos.length) {
                if (b == FIN_CADENA) throw new IOException("cadena de bloques incompleta en " + ruta);
                int n = Math.min(BLOQUE, datos.length - hecho);
                ByteBuffer bb = leer(desplazamiento(b), n);
                System.arraycopy(bb.array(), 0, datos, hecho, n);
                hecho += n;
                if (hecho < datos.length) b = siguiente(b);
            }
            return datos;
        }
        return null;
    }

    // ---------------------------------------------------------------- bloques y tablas hash

    private void copiar(FileChannel w, ByteBuffer buf, long off, int largo) throws IOException {
        buf.clear();
        buf.limit(largo);
        leerEn(off, buf);
        buf.flip();
        while (buf.hasRemaining()) w.write(buf);
    }

    /** Posición en el archivo del bloque de datos "bloque" (se saltan las tablas hash intercaladas). */
    private long desplazamiento(long bloque) {
        long base = POR_NIVEL[0], b = bloque;
        for (int i = 0; i < 3; i++) {
            b += ((bloque + base) / base) * tablasPorHash;
            if (bloque < base) break;
            base *= POR_NIVEL[0];
        }
        return baseDatos + (b << 12);
    }

    private long bloqueHash(int bloque, int nivel) {
        if (nivel == 0) {
            if (bloque < POR_NIVEL[0]) return 0;
            long b = (long) (bloque / POR_NIVEL[0]) * paso[0];
            b += (long) ((bloque / POR_NIVEL[1]) + 1) * tablasPorHash;
            if (bloque < POR_NIVEL[1]) return b;
            return b + tablasPorHash;
        }
        if (nivel == 1) {
            if (bloque < POR_NIVEL[1]) return paso[0];
            return (long) (bloque / POR_NIVEL[1]) * paso[1] + tablasPorHash;
        }
        return paso[1];
    }

    private long offsetHash(int bloque, int nivel) {
        return baseDatos + (bloqueHash(bloque, nivel) << 12);
    }

    private ByteBuffer tabla(long off) throws IOException {
        ByteBuffer t = tablas.get(off);
        if (t == null) {
            t = leer(off, BLOQUE);
            tablas.put(off, t);
        }
        return t;
    }

    /** Siguiente bloque de la cadena, según la entrada de su tabla hash de nivel 0. */
    private int siguiente(int bloque) throws IOException {
        long secundaria = raizSecundaria ? BLOQUE : 0;
        long off0 = offsetHash(bloque, 0);
        if (soloLectura) {
            secundaria = 0;
        } else if (totalBloques > POR_NIVEL[0]) {
            // Cada nivel dice si la tabla activa del nivel de debajo es la primaria o la secundaria.
            if (totalBloques > POR_NIVEL[1]) {
                ByteBuffer t2 = tabla(offsetHash(bloque, 2) + secundaria);
                int r = (bloque / POR_NIVEL[1]) % POR_NIVEL[0];
                secundaria = (t2.getInt(r * 0x18 + 0x14) & 0x40000000) != 0 ? BLOQUE : 0;
            }
            ByteBuffer t1 = tabla(offsetHash(bloque, 1) + secundaria);
            int r = (bloque / POR_NIVEL[0]) % POR_NIVEL[0];
            secundaria = (t1.getInt(r * 0x18 + 0x14) & 0x40000000) != 0 ? BLOQUE : 0;
        }
        ByteBuffer t0 = tabla(off0 + secundaria);
        return t0.getInt((bloque % POR_NIVEL[0]) * 0x18 + 0x14) & 0xFFFFFF;
    }

    // ---------------------------------------------------------------- lectura

    private ByteBuffer leer(long off, int largo) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(largo);
        leerEn(off, b);
        b.flip();
        return b;   // big-endian (orden por defecto)
    }

    private void leerEn(long off, ByteBuffer b) throws IOException {
        while (b.hasRemaining()) {
            int n = canal.read(b, off);
            if (n < 0) throw new IOException("el paquete está incompleto (fin del archivo en 0x" + Long.toHexString(off) + ")");
            off += n;
        }
    }

    private static int u24le(ByteBuffer b, int o) {
        return (b.get(o) & 0xFF) | ((b.get(o + 1) & 0xFF) << 8) | ((b.get(o + 2) & 0xFF) << 16);
    }
}
