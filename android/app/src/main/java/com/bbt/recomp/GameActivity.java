package com.bbt.recomp;

import android.content.pm.ActivityInfo;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.system.ErrnoException;
import android.system.Os;
import android.view.InputDevice;
import android.view.View;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import org.libsdl.app.SDLActivity;

/** Pantalla del juego: SDL carga libSDL3.so y libmain.so (BattleBlock Theater recompilado).
 *  Muestra los controles táctiles y los oculta mientras haya un mando conectado. */
public class GameActivity extends SDLActivity implements InputManager.InputDeviceListener {
    private TouchControlsView touch;
    private InputManager inputManager;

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
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);

        if (mLayout != null) {
            touch = new TouchControlsView(this);
            mLayout.addView(touch);
        }
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        if (inputManager != null) inputManager.registerInputDeviceListener(this, null);
        updateTouchVisibility();
    }

    @Override
    protected void onDestroy() {
        if (inputManager != null) inputManager.unregisterInputDeviceListener(this);
        super.onDestroy();
    }

    // ---- Mandos: ocultar los controles táctiles mientras haya uno conectado ----
    private static boolean isGamepad(InputDevice d) {
        if (d == null || d.isVirtual()) return false;
        int s = d.getSources();
        return (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    private void updateTouchVisibility() {
        if (touch == null) return;
        boolean hasPad = false;
        for (int id : InputDevice.getDeviceIds()) {
            if (isGamepad(InputDevice.getDevice(id))) { hasPad = true; break; }
        }
        touch.setPadMode(hasPad);
        android.util.Log.i("BBT", "Mando conectado: " + hasPad);
    }

    @Override public void onInputDeviceAdded(int deviceId) { updateTouchVisibility(); }
    @Override public void onInputDeviceRemoved(int deviceId) { updateTouchVisibility(); }
    @Override public void onInputDeviceChanged(int deviceId) { updateTouchVisibility(); }

    // Al usar el mando, los controles táctiles se ocultan de inmediato.
    private static boolean fromGamepad(int source) {
        return (source & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                || (source & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (touch != null && fromGamepad(event.getSource())) touch.hideNow();
        return super.dispatchKeyEvent(event);
    }

    // Sticks y gatillos: solo cuentan como uso del mando si se mueven más de un 30% (evita el drift).
    private static boolean isSignificant(android.view.MotionEvent e) {
        final int[] axes = {
            android.view.MotionEvent.AXIS_X, android.view.MotionEvent.AXIS_Y,
            android.view.MotionEvent.AXIS_Z, android.view.MotionEvent.AXIS_RZ,
            android.view.MotionEvent.AXIS_HAT_X, android.view.MotionEvent.AXIS_HAT_Y,
            android.view.MotionEvent.AXIS_LTRIGGER, android.view.MotionEvent.AXIS_RTRIGGER,
            android.view.MotionEvent.AXIS_BRAKE, android.view.MotionEvent.AXIS_GAS };
        for (int axis : axes) {
            if (Math.abs(e.getAxisValue(axis)) > 0.3f) return true;
        }
        return false;
    }

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent event) {
        if (touch != null && fromGamepad(event.getSource()) && isSignificant(event)) touch.hideNow();
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    @Override
    protected String[] getArguments() {
        ArrayList<String> args = new ArrayList<>();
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
                try (BufferedReader r = new BufferedReader(new FileReader(extra))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = line.trim();
                        if (line.startsWith("--")) args.add(line);
                    }
                } catch (IOException e) {
                    android.util.Log.e("BBT", "No se pudo leer args.txt", e);
                }
            }
        }
        android.util.Log.i("BBT", "Argumentos: " + args);
        return args.toArray(new String[0]);
    }
}
