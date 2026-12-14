package com.bbt.recomp;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Lector de archivos GPD (formato XDBF) de un perfil de Xbox 360, Java puro. El perfil (paquete STFS de la carpeta
 * FFFE07D1/00010000) guarda un <título>.gpd por juego con sus ajustes (p. ej. el progreso que el juego guarda en
 * XPROFILE_TITLE_SPECIFIC1-3: 0x63E83FFF, 0x63E83FFE, 0x63E83FFD) y sus logros.
 * Formato: https://free60project.github.io/wiki/XDBF.html (todo en big-endian).
 */
final class Gpd {
    static final int MAGIA = 0x58444246;   // "XDBF"
    static final int ESPACIO_LOGROS = 1, ESPACIO_AJUSTES = 3;

    static final class Entrada {
        int espacio;
        long id;
        int offset, largo;
    }

    static final class Logro {
        int id, puntos, flags;
        long fecha;          // FILETIME
        String nombre;
        boolean conseguido() { return (flags & 0x30000) != 0; }
    }

    final List<Entrada> entradas = new ArrayList<>();
    private final ByteBuffer d;
    private final int baseDatos;

    Gpd(byte[] datos) throws IOException {
        d = ByteBuffer.wrap(datos);
        if (datos.length < 0x18 || d.getInt(0) != MAGIA) throw new IOException("no es un GPD (XDBF)");
        int maxEntradas = d.getInt(8), nEntradas = d.getInt(12), maxLibres = d.getInt(16);
        baseDatos = 0x18 + maxEntradas * 18 + maxLibres * 8;
        if (nEntradas > maxEntradas || baseDatos > datos.length) throw new IOException("GPD dañado");
        for (int i = 0; i < nEntradas; i++) {
            int o = 0x18 + i * 18;
            Entrada e = new Entrada();
            e.espacio = d.getShort(o) & 0xFFFF;
            e.id = d.getLong(o + 2);
            e.offset = d.getInt(o + 10);
            e.largo = d.getInt(o + 14);
            if (baseDatos + (long) e.offset + e.largo > datos.length) throw new IOException("GPD dañado (entrada " + i + ")");
            entradas.add(e);
        }
    }

    /** Datos binarios de un ajuste (tipo 6), o null si no está. */
    byte[] ajusteBinario(int idAjuste) {
        for (Entrada e : entradas) {
            if (e.espacio != ESPACIO_AJUSTES || (int) e.id != idAjuste) continue;
            int o = baseDatos + e.offset;
            if (e.largo < 0x18 || (d.get(o + 8) & 0xFF) != 6) return null;
            int n = d.getInt(o + 0x10);
            if (n < 0 || 0x18 + n > e.largo) return null;
            byte[] b = new byte[n];
            System.arraycopy(d.array(), o + 0x18, b, 0, n);
            return b;
        }
        return null;
    }

    List<Logro> logros() {
        List<Logro> l = new ArrayList<>();
        for (Entrada e : entradas) {
            if (e.espacio != ESPACIO_LOGROS || e.id == 0x100000000L || e.largo < 0x1C) continue;   // 0x100000000: sincronización
            int o = baseDatos + e.offset, tam = d.getInt(o);
            if (tam != 0x1C) continue;
            Logro g = new Logro();
            g.id = d.getInt(o + 4);
            g.puntos = d.getInt(o + 12);
            g.flags = d.getInt(o + 16);
            g.fecha = d.getLong(o + 20);
            int fin = o + 0x1C;
            StringBuilder sb = new StringBuilder();
            while (fin + 1 < o + e.largo && d.getShort(fin) != 0) { sb.append(d.getChar(fin)); fin += 2; }
            g.nombre = sb.toString();
            l.add(g);
        }
        return l;
    }
}
