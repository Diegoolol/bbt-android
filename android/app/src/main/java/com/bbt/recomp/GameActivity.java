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
        } catch (ErrnoException e) {
            android.util.Log.e("BBT", "No se pudieron fijar las variables de entorno", e);
        }
        super.onCreate(savedInstanceState);   // aquí SDL carga las librerías y luego arranca main
    }

    @Override
    protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    @Override
    protected String[] getArguments() {
        return new String[] {
            "--game_data_root=" + MainActivity.gameDir().getAbsolutePath(),
            "--kernel.license_mask=1",
            "--vulkan_require_vertex_pipeline_stores_and_atomics=false",
            "--vulkan_require_geometry_shader=false",
            "--vulkan_require_fill_mode_non_solid=false",
        };
    }
}
