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
            // El acelerómetro como joystick envía lecturas sin parar; el juego no lo usa.
            Os.setenv("SDL_ACCELEROMETER_AS_JOYSTICK", "0", true);
            // Audio con OpenSL ES: con AAudio y auriculares Bluetooth, todo el audio y los vídeos
            // iban lentos (búferes grandes e irregulares). Se puede cambiar con env.txt.
            Os.setenv("SDL_AUDIO_DRIVER", "opensles", true);
            // Pruebas: variables de entorno en files/env.txt (líneas VARIABLE=valor), antes de arrancar SDL.
            File env = new File(base, "env.txt");
            if (env.exists()) {
                try (BufferedReader r = new BufferedReader(new FileReader(env))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        int eq = line.indexOf('=');
                        if (eq > 0) {
                            Os.setenv(line.substring(0, eq).trim(), line.substring(eq + 1).trim(), true);
                            android.util.Log.i("BBT", "env: " + line.trim());
                        }
                    }
                } catch (IOException e) {
                    android.util.Log.e("BBT", "No se pudo leer env.txt", e);
                }
            }
        } catch (ErrnoException e) {
            android.util.Log.e("BBT", "No se pudieron fijar las variables de entorno", e);
        }
        super.onCreate(savedInstanceState);   // aquí SDL carga las librerías y luego arranca main
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyPowerSavings();

        if (mLayout != null) {
            touch = new TouchControlsView(this);
            mLayout.addView(touch);
            notices = new android.widget.FrameLayout(this);
            mLayout.addView(notices, new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        }
        inputManager = (InputManager) getSystemService(INPUT_SERVICE);
        if (inputManager != null) inputManager.registerInputDeviceListener(this, null);
        updateTouchVisibility();
        // Prueba: si existe files/test_logro, mostrar una tarjeta de ejemplo a los 6 s.
        File testLogro = new File(base, "test_logro");
        if (testLogro.exists()) {
            new android.os.Handler(getMainLooper()).postDelayed(
                    () -> showAchievement("Logro de prueba", 30), 6000);
        }
    }

    // ---- Ahorro de energía y calor ----
    // El juego funciona a 60 fps: la pantalla a 120 Hz solo gasta energía. Y la imagen de 720 p se
    // amplía mejor con el escalador por hardware de Android que con la GPU en cada fotograma.
    private static final boolean LIMIT_TO_60HZ = true;
    private static final int SURFACE_HEIGHT = 0;   // 0 = resolución nativa de la pantalla

    private void applyPowerSavings() {
        if (LIMIT_TO_60HZ) {
            android.view.Display display = getWindowManager().getDefaultDisplay();
            android.view.Display.Mode current = display.getMode();
            for (android.view.Display.Mode m : display.getSupportedModes()) {
                if (m.getPhysicalWidth() == current.getPhysicalWidth()
                        && m.getPhysicalHeight() == current.getPhysicalHeight()
                        && Math.abs(m.getRefreshRate() - 60f) < 1f) {
                    android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.preferredDisplayModeId = m.getModeId();
                    getWindow().setAttributes(lp);
                    android.util.Log.i("BBT", "Pantalla a 60 Hz (modo " + m.getModeId() + ")");
                    break;
                }
            }
        }
        if (SURFACE_HEIGHT > 0 && mSurface != null) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int big = Math.max(dm.widthPixels, dm.heightPixels);
            int small = Math.min(dm.widthPixels, dm.heightPixels);
            if (small > SURFACE_HEIGHT) {
                int w = Math.round(SURFACE_HEIGHT * (float) big / small) & ~1;
                mSurface.getHolder().setFixedSize(w, SURFACE_HEIGHT);
                android.util.Log.i("BBT", "Superficie a " + w + "x" + SURFACE_HEIGHT);
            }
        }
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

    // ---- Avisos de logros: tarjeta propia dibujada por Android (no afecta al rendimiento) ----
    private android.widget.FrameLayout notices;
    private final java.util.ArrayDeque<String[]> pendingAchievements = new java.util.ArrayDeque<>();
    private boolean achievementShowing = false;

    /** Llamado desde C++ (rex_app.cpp) al desbloquear un logro. */
    public void showAchievement(final String label, final int gamerscore) {
        runOnUiThread(() -> {
            pendingAchievements.add(new String[] { label, String.valueOf(gamerscore) });
            if (!achievementShowing) nextAchievement();
        });
    }

    private void nextAchievement() {
        final String[] a = pendingAchievements.poll();
        if (a == null || notices == null) { achievementShowing = false; return; }
        achievementShowing = true;
        final View card = buildAchievementCard(a[0], a[1]);
        notices.addView(card);
        final float dy = -24 * getResources().getDisplayMetrics().density;
        card.setAlpha(0f);
        card.setTranslationY(dy);
        card.animate().alpha(1f).translationY(0f).setDuration(300).withEndAction(() ->
                card.animate().alpha(0f).translationY(dy).setStartDelay(4000).setDuration(400)
                        .withEndAction(() -> { notices.removeView(card); nextAchievement(); }));
    }

    private View buildAchievementCard(String label, String gamerscore) {
        final float d = getResources().getDisplayMetrics().density;
        final android.graphics.Typeface bold = getResources().getFont(R.font.montserrat_bold);
        final android.graphics.Typeface medium = getResources().getFont(R.font.montserrat_medium);
        final int oscuro = 0xFF1E2127;

        // Píldora oscura con contorno fino.
        android.widget.LinearLayout card = new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.setPadding((int) (10 * d), (int) (8 * d), (int) (28 * d), (int) (8 * d));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xF01E2127);
        bg.setCornerRadius(999 * d);
        bg.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
        card.setBackground(bg);
        card.setElevation(6 * d);

        // Insignia hexagonal con el trofeo.
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(R.drawable.ic_achievement_badge);
        card.addView(icon, new android.widget.LinearLayout.LayoutParams((int) (46 * d), (int) (46 * d)));

        // Textos: título y, debajo, "G" + "puntos - nombre".
        android.widget.LinearLayout texts = new android.widget.LinearLayout(this);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText("¡Logro desbloqueado!");
        title.setTextColor(0xFFF6F6F6);
        title.setTextSize(14);
        title.setTypeface(bold);
        title.setSingleLine(true);   // si no, se parte en dos líneas
        // Ancho según su contenido: con el valor por defecto (MATCH_PARENT) el bloque tomaba el ancho
        // de la fila de abajo y recortaba el título.
        texts.addView(title, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.LinearLayout fila = new android.widget.LinearLayout(this);
        fila.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        fila.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView g = new android.widget.TextView(this);
        g.setText("G");
        g.setTextColor(oscuro);
        g.setTextSize(8.5f);
        g.setTypeface(bold);
        g.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable circulo = new android.graphics.drawable.GradientDrawable();
        circulo.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circulo.setColor(0xFFF6F6F6);
        g.setBackground(circulo);
        fila.addView(g, new android.widget.LinearLayout.LayoutParams((int) (14 * d), (int) (14 * d)));
        android.widget.TextView name = new android.widget.TextView(this);
        name.setText(gamerscore + " - " + label);
        name.setTextColor(0xFFE8E8E8);
        name.setTextSize(12);
        name.setTypeface(medium);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setMaxWidth((int) (300 * d));
        android.widget.LinearLayout.LayoutParams nameLp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.leftMargin = (int) (6 * d);
        fila.addView(name, nameLp);
        android.widget.LinearLayout.LayoutParams filaLp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        filaLp.topMargin = (int) (3 * d);
        texts.addView(fila, filaLp);

        android.widget.LinearLayout.LayoutParams textsLp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        textsLp.leftMargin = (int) (14 * d);
        card.addView(texts, textsLp);

        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL);
        lp.topMargin = (int) (80 * d);   // debajo del botón de pausa
        card.setLayoutParams(lp);
        return card;
    }

    /** Idioma del teléfono traducido a los códigos de idioma de la Xbox 360 (XGetLanguage).
     *  Si el juego no tiene ese idioma, usa inglés por su cuenta. */
    private static int xboxLanguage() {
        java.util.Locale loc = java.util.Locale.getDefault();
        switch (loc.getLanguage()) {
            case "ja": return 2;
            case "de": return 3;
            case "fr": return 4;
            case "es": return 5;
            case "it": return 6;
            case "ko": return 7;
            case "zh": {
                String country = loc.getCountry(), script = loc.getScript();
                boolean traditional = "Hant".equals(script) || "TW".equals(country)
                        || "HK".equals(country) || "MO".equals(country);
                return traditional ? 8 : 10;
            }
            case "pt": return 9;
            case "pl": return 11;
            case "ru": return 12;
            default: return 1;   // inglés
        }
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
        args.add("--user_language=" + xboxLanguage());   // idioma del teléfono
        args.add("--vulkan_require_vertex_pipeline_stores_and_atomics=false");
        args.add("--vulkan_require_geometry_shader=false");
        args.add("--vulkan_require_fill_mode_non_solid=false");
        args.add("--log_async=true");   // el registro no frena al juego
        args.add("--vulkan_async_skip_incomplete_frames=false");   // parpadeo breve en vez de tirón
        args.add("--vulkan_allow_present_mode_mailbox=false");   // FIFO: presentar al ritmo de la pantalla
        args.add("--vulkan_allow_present_mode_immediate=false");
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
