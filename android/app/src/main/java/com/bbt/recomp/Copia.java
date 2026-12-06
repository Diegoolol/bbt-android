package com.bbt.recomp;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Comprobación de la copia del juego (Java puro). assets/juego_manifiesto.txt tiene una línea por archivo de una
 * copia correcta: "tamaño ruta" (default.xex y todo GameData; los PNG de la raíz son del panel de la Xbox y el juego
 * no los usa). Se recorre la carpeta del juego una vez (un stat por archivo, sin leer nada) y se compara sin
 * distinguir mayúsculas. Los archivos que sobran no importan.
 */
final class Copia {
    static final String ASSET = "juego_manifiesto.txt";

    static final class Resultado {
        int total;
        boolean error;   // no se pudo leer la lista de referencia
        final List<String> faltan = new ArrayList<>(), distintos = new ArrayList<>();

        static Resultado sinLista() {
            Resultado r = new Resultado();
            r.error = true;
            return r;
        }
    }

    static Resultado comprobar(InputStream manifiesto, File juego) throws IOException {
        final Map<String, Long> reales = new HashMap<>();
        final Path raiz = juego.toPath();
        if (Files.isDirectory(raiz)) {
            Files.walkFileTree(raiz, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path p, BasicFileAttributes a) {
                    if (a.isRegularFile())
                        reales.put(raiz.relativize(p).toString().replace('\\', '/').toLowerCase(Locale.ROOT), a.size());
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path p, IOException e) {
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        Resultado r = new Resultado();
        BufferedReader br = new BufferedReader(new InputStreamReader(manifiesto, StandardCharsets.UTF_8));
        String l;
        while ((l = br.readLine()) != null) {
            int sp = l.indexOf(' ');
            if (sp <= 0) continue;
            long tam;
            try {
                tam = Long.parseLong(l.substring(0, sp));
            } catch (NumberFormatException e) {
                continue;
            }
            String ruta = l.substring(sp + 1).trim();
            if (ruta.isEmpty()) continue;
            r.total++;
            Long real = reales.get(ruta.toLowerCase(Locale.ROOT));
            if (real == null) r.faltan.add(ruta);
            else if (real != tam) r.distintos.add(ruta);
        }
        if (r.total == 0) r.error = true;
        return r;
    }
}
