package com.bbt.recomp;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Informe para reportar problemas: un zip con datos del teléfono, los ajustes del lanzador, los mods activos, los
 * últimos logs del juego y los motivos de cierre que guarda Android (con sus informes técnicos), en Descargas/BBT.
 * El lanzador y el juego van en el mismo proceso: si el juego se cierra de golpe, al volver a abrir la app Android
 * (11+) dice por qué terminó el proceso anterior, y con eso se crea el informe solo.
 */
final class Informe {
    private static final String CLAVE = "informe_ultimo_cierre";
    private static final long MAX_LOG = 16L << 20;

    private Informe() {}

    /** Si el proceso anterior terminó por un fallo desde la última comprobación, su descripción; si no, null. */
    static String cierreNuevo(Context c, SharedPreferences prefs) {
        if (Build.VERSION.SDK_INT < 30) return null;
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ApplicationExitInfo> lista = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 10);
            long ultimo = prefs.getLong(CLAVE, -1), max = Math.max(ultimo, 0), cuando = 0;
            String r = null;
            for (ApplicationExitInfo e : lista) {
                max = Math.max(max, e.getTimestamp());
                if (ultimo < 0 || e.getTimestamp() <= ultimo || !esFallo(e)) continue;   // la 1.ª vez solo se anota
                if (e.getTimestamp() > cuando) { cuando = e.getTimestamp(); r = motivo(e.getReason()) + ", " + fecha(cuando); }
            }
            prefs.edit().putLong(CLAVE, max).apply();
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** Crea el informe y devuelve dónde quedó (ruta legible). cierre: el cierre detectado, o null. */
    static String crear(Context c, SharedPreferences prefs, String cierre) throws IOException {
        String nombre = "informe_bbt_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".zip";
        ByteArrayOutputStream mem = new ByteArrayOutputStream(1 << 20);
        try (ZipOutputStream z = new ZipOutputStream(mem)) {
            texto(z, "info.txt", info(c, prefs, cierre));
            File base = c.getExternalFilesDir(null);
            File[] logs = base == null ? null : new File(base, "data/bbt/logs").listFiles((d, n) -> n.endsWith(".log"));
            if (logs != null) {
                Arrays.sort(logs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (int i = 0; i < Math.min(3, logs.length); i++) archivo(z, "logs/" + logs[i].getName(), logs[i]);
            }
            if (Build.VERSION.SDK_INT >= 30) cierres(c, z);
        }
        return guardar(c, nombre, mem.toByteArray());
    }

    private static boolean esFallo(ApplicationExitInfo e) {
        int r = e.getReason();
        return r == ApplicationExitInfo.REASON_CRASH || r == ApplicationExitInfo.REASON_CRASH_NATIVE
                || r == ApplicationExitInfo.REASON_ANR
                || (r == ApplicationExitInfo.REASON_LOW_MEMORY
                    && e.getImportance() <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND);
    }

    private static String motivo(int r) {
        switch (r) {
            case 1: return "salida normal";
            case 2: return "terminado por una señal";
            case 3: return "sin memoria";
            case 4: return "error de Java";
            case 5: return "cierre del código nativo";
            case 6: return "dejó de responder (ANR)";
            case 7: return "fallo al iniciar";
            case 10: return "cerrado por el usuario";
            case 11: return "se paró el usuario";
            case 13: return "otro motivo";
            default: return "motivo " + r;
        }
    }

    private static String fecha(long ms) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date(ms));
    }

    private static String info(Context c, SharedPreferences prefs, String cierre) {
        StringBuilder s = new StringBuilder();
        s.append("Informe de BattleBlock Theater (port de Android)\n");
        s.append("Creado: ").append(fecha(System.currentTimeMillis())).append('\n');
        if (cierre != null) s.append("Cierre inesperado detectado: ").append(cierre).append('\n');
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            long cod = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            s.append("App: ").append(pi.versionName).append(" (").append(cod).append(")\n");
        } catch (Exception ignorada) {
        }
        s.append("\n== Teléfono\n");
        s.append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n");
        s.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        s.append("ABI: ").append(Arrays.toString(Build.SUPPORTED_ABIS)).append('\n');
        s.append("Hardware: ").append(Build.HARDWARE);
        if (Build.VERSION.SDK_INT >= 31) s.append(", SoC ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL);
        s.append('\n');
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            s.append("Memoria: ").append(mi.totalMem >> 20).append(" MB en total, ").append(mi.availMem >> 20)
                    .append(" MB libres ahora\n");
        } catch (Exception ignorada) {
        }
        s.append("\n== Juego\n");
        try {
            File juego = MainActivity.gameDir(c);
            s.append("Carpeta: ").append(juego).append(" (default.xex: ")
                    .append(new File(juego, "default.xex").exists() ? "sí" : "NO").append(")\n");
        } catch (Exception e) {
            s.append("Carpeta: ? (").append(e).append(")\n");
        }
        File base = c.getExternalFilesDir(null);
        s.append("Mods activos:\n").append(leer(base == null ? null : new File(base, "mods_activos.txt"), "  (ninguno)\n"));
        s.append("Mochila: ").append(leer(base == null ? null : new File(base, "bbt_mochila.txt"), "(sin elegir)\n"));
        s.append("\n== Ajustes del lanzador\n");
        for (Map.Entry<String, ?> e : new TreeMap<>(prefs.getAll()).entrySet())
            s.append(e.getKey()).append(" = ").append(e.getValue()).append('\n');
        return s.toString();
    }

    private static void cierres(Context c, ZipOutputStream z) throws IOException {
        StringBuilder s = new StringBuilder("Últimos motivos de cierre del proceso (Android)\n\n");
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            List<ApplicationExitInfo> lista = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 10);
            int n = 0;
            for (ApplicationExitInfo e : lista) {
                n++;
                s.append(n).append(". ").append(fecha(e.getTimestamp())).append(" - ").append(motivo(e.getReason()))
                        .append(" (motivo ").append(e.getReason()).append(", estado ").append(e.getStatus())
                        .append(", importancia ").append(e.getImportance()).append(", memoria ")
                        .append(e.getPss() >> 10).append(" MB)\n");
                if (e.getDescription() != null) s.append("   ").append(e.getDescription()).append('\n');
                try (InputStream traza = e.getTraceInputStream()) {
                    if (traza != null) {
                        boolean nativo = e.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE;
                        String nombre = "cierre_" + n + (nativo ? "_tombstone.pb" : "_traza.txt");
                        z.putNextEntry(new ZipEntry(nombre));
                        copiar(traza, z, Long.MAX_VALUE);
                        z.closeEntry();
                        s.append("   informe técnico: ").append(nombre).append('\n');
                    }
                } catch (Exception ignorada) {
                }
            }
            if (n == 0) s.append("(Android no tiene ninguno guardado)\n");
        } catch (Exception e) {
            s.append("No se pudieron leer: ").append(e).append('\n');
        }
        texto(z, "cierres.txt", s.toString());
    }

    private static String guardar(Context c, String nombre, byte[] datos) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/BBT");
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("no se pudo crear el archivo en Descargas");
            try (OutputStream o = c.getContentResolver().openOutputStream(uri)) {
                if (o == null) throw new IOException("no se pudo escribir en Descargas");
                o.write(datos);
            }
            return "Download/BBT/" + nombre;
        }
        File dir = new File(c.getExternalFilesDir(null), "informes");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no se pudo crear " + dir);
        File f = new File(dir, nombre);
        try (OutputStream o = new java.io.FileOutputStream(f)) {
            o.write(datos);
        }
        return f.getAbsolutePath();
    }

    private static void texto(ZipOutputStream z, String nombre, String t) throws IOException {
        z.putNextEntry(new ZipEntry(nombre));
        z.write(t.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    /** Un archivo al zip; si pasa de MAX_LOG, solo su final. */
    private static void archivo(ZipOutputStream z, String nombre, File f) throws IOException {
        long tam = f.length();
        z.putNextEntry(new ZipEntry(nombre));
        if (tam > MAX_LOG) {
            z.write(("[... recortado: solo los últimos " + (MAX_LOG >> 20) + " MB de " + (tam >> 20) + " MB ...]\n")
                    .getBytes(StandardCharsets.UTF_8));
            try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
                r.seek(tam - MAX_LOG);
                copiar(new FileInputStream(r.getFD()), z, MAX_LOG);
            }
        } else {
            try (InputStream in = new FileInputStream(f)) {
                copiar(in, z, Long.MAX_VALUE);
            }
        }
        z.closeEntry();
    }

    private static void copiar(InputStream in, OutputStream out, long max) throws IOException {
        byte[] buf = new byte[1 << 16];
        long total = 0;
        int n;
        while (total < max && (n = in.read(buf, 0, (int) Math.min(buf.length, max - total))) > 0) {
            out.write(buf, 0, n);
            total += n;
        }
    }

    private static String leer(File f, String siNo) {
        if (f == null || !f.isFile()) return siNo;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            copiar(in, b, 64 * 1024);
            String t = b.toString("UTF-8");
            return t.isEmpty() ? siNo : (t.endsWith("\n") ? t : t + "\n");
        } catch (IOException e) {
            return siNo;
        }
    }
}
