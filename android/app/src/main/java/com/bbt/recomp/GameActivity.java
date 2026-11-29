package com.bbt.recomp;

import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;
import java.io.File;
import org.libsdl.app.SDLActivity;

/** Pantalla del juego: SDL carga libSDL3.so y libmain.so (BattleBlock Theater recompilado). */
public class GameActivity extends SDLActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // El runtime usa las rutas de Linux (~/.local, XDG_*). En Android no hay HOME válido:
        // usamos la carpeta externa de la app, legible por adb (Android/data/com.bbt.recomp/files).
        File base = getExternalFilesDir(null);
        if (base == null) base = getFilesDir();
        String home = base.getAbsolutePath();
        try {
            Os.setenv("HOME", home, true);
            Os.setenv("XDG_DATA_HOME", home + "/data", true);
            Os.setenv("XDG_CONFIG_HOME", home + "/config", true);
            Os.setenv("XDG_CACHE_HOME", home + "/cache", true);
            Os.setenv("TMPDIR", getCacheDir().getAbsolutePath(), true);
            // Solo horizontal: SDL lee esta pista desde el entorno.
            Os.setenv("SDL_ORIENTATIONS", "LandscapeLeft LandscapeRight", true);
        } catch (ErrnoException e) {
            android.util.Log.e("BBT", "No se pudieron fijar las variables de entorno", e);
        }
        super.onCreate(savedInstanceState);   // aquí SDL carga las librerías y luego arranca main
        if (mLayout != null) mLayout.addView(new TouchControlsView(this));
        setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    @Override
    protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    @Override
    protected String[] getArguments() {
        java.util.ArrayList<String> args = new java.util.ArrayList<>();
        args.add("--game_data_root=" + MainActivity.gameDir().getAbsolutePath());
        args.add("--kernel.license_mask=1");
        args.add("--license_mask=1");   // nombre en el SDK de nfsmw-android
        args.add("--vulkan_require_vertex_pipeline_stores_and_atomics=false");
        args.add("--vulkan_require_geometry_shader=false");
        args.add("--vulkan_require_fill_mode_non_solid=false");
        // Pruebas: cada línea que empiece con "--" en Android/data/com.bbt.recomp/files/args.txt
        File base = getExternalFilesDir(null);
        if (base != null) {
            File extra = new File(base, "args.txt");
            if (extra.exists()) {
                try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(extra))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = line.trim();
                        if (line.startsWith("--")) args.add(line);
                    }
                } catch (java.io.IOException e) {
                    android.util.Log.e("BBT", "No se pudo leer args.txt", e);
                }
            }
        }
        android.util.Log.i("BBT", "Argumentos: " + args);
        return args.toArray(new String[0]);
    }
}
