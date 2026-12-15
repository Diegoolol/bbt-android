package com.bbt.recomp;

import android.content.SharedPreferences;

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
        // Si la carpeta Android/data/<paquete>/files falta (borrada con un gestor de archivos) Android no deja
        // crearla y el juego se cerraba al arrancar: se intenta crear y, si no se puede, se usa la interna.
        if (base != null && !base.isDirectory()) base.mkdirs();
        if (base == null || !base.isDirectory() || !base.canWrite()) {
            android.util.Log.w("BBT", "Carpeta externa no disponible (" + base + (base == null ? "" :
                    ", existe " + base.exists() + ", carpeta " + base.isDirectory() + ", escribible " + base.canWrite())
                    + "): se usa la interna");
            base = getFilesDir();
        }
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
            idiomaElegido = getSharedPreferences("bbt", MODE_PRIVATE).getInt("idioma", 0);
            String bbtNombre = getSharedPreferences("bbt", MODE_PRIVATE).getString("nombre", "");
            Os.setenv("BBT_USER_NAME", bbtNombre.isEmpty() ? "Curved" : bbtNombre, true);
            // Multijugador LAN (activado por defecto; o el archivo files/simular_live): sesión de Xbox Live simulada,
            // con partidas por la Wi-Fi y el Teatro de la comunidad.
            boolean bbtLive = true;   // BBT_LAN_FIJA: siempre (antes, interruptor "red_lan" del lanzador)
            Os.setenv("BBT_SIMULAR_LIVE", bbtLive ? "1" : "0", true);
            // XUID que ve el juego: siempre uno propio del dispositivo (cada jugador distinto en LAN), derivado de su ANDROID_ID;
            // files/xuid.txt lo fuerza (pruebas). El progreso va cifrado con el XUID: el
            // juego anota con cuál lo guardó en xuid_progreso/<perfil>.txt y, si no coincide, se migra (el anterior para cargar,
            // el nuevo desde unos segundos después; queda convertido la próxima vez que el juego guarde).
            String bbtXuid = null, bbtXuidAnterior = null;
            try {
                final String kXuidBase = "B13EBABEBABEBABE";
                String deseado = null;
                File bbtFx = new File(base, "xuid.txt");
                if (bbtFx.isFile()) try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(bbtFx))) {
                    String l = r.readLine(); if (l != null && l.trim().matches("[0-9A-Fa-f]{1,16}")) deseado = l.trim();
                }
                if (deseado == null) {
                    String id = android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
                    byte[] h = java.security.MessageDigest.getInstance("SHA-256")
                            .digest((id == null ? "bbt" : id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    long v = 0x0009000000000000L;
                    for (int k = 0; k < 6; k++) v |= (h[k] & 0xFFL) << (8 * (5 - k));
                    deseado = String.format(java.util.Locale.ROOT, "%016X", v);
                }
                if (deseado == null) deseado = kXuidBase;
                // Nombre del perfil como lo escribe el juego (bytes no alfanuméricos -> _)
                StringBuilder bbtPerfil = new StringBuilder();
                String bbtNom = Os.getenv("BBT_USER_NAME");
                for (byte bb : (bbtNom == null ? "User" : bbtNom).getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
                    char ch = (char) (bb & 0xFF);
                    bbtPerfil.append((ch < 128 && Character.isLetterOrDigit(ch)) ? ch : '_');
                }
                String actual = kXuidBase;
                File bbtFp = new File(new File(home, "xuid_progreso"), bbtPerfil + ".txt");
                if (bbtFp.isFile()) try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(bbtFp))) {
                    String l = r.readLine(); if (l != null && l.trim().matches("[0-9A-Fa-f]{16}")) actual = l.trim();
                }
                if (!deseado.equalsIgnoreCase(kXuidBase) || !actual.equalsIgnoreCase(kXuidBase)) {
                    bbtXuid = deseado;
                    // Solo hay que migrar si ya existe progreso (si no, el juego nunca lo carga y no pasaría al XUID nuevo)
                if (!actual.equalsIgnoreCase(deseado) && new File(home, "data/bbt/58410A30/profile/"
                        + (bbtNom == null ? "User" : bbtNom) + "/63E83FFF").isFile()) bbtXuidAnterior = actual;
                }
            } catch (Exception e) { bbtXuid = null; bbtXuidAnterior = null; }
            if (bbtXuid != null) Os.setenv("BBT_XUID", bbtXuid, true);
            if (bbtXuidAnterior != null) Os.setenv("BBT_XUID_ANTERIOR", bbtXuidAnterior, true);
            // Multijugador en red local (sesiones de Xbox Live por la Wi-Fi): con el Teatro de comunidad.
            // env.txt se lee después y puede cambiarlo (BBT_RED_PRUEBA=0 / BBT_RED_LOG=1).
            Os.setenv("BBT_RED_PRUEBA", "1".equals(Os.getenv("BBT_SIMULAR_LIVE")) ? "1" : "0", true);
            String bbtVersion = "";
            try {
                bbtVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            } catch (Exception ignorada) {
            }
            {
                // Mensaje de noticias: por defecto + un consejo al azar (+ la noticia del repositorio si
                // se pudo descargar en esta sesión), en el idioma del juego.
                android.content.res.Configuration bbtConf =
                        new android.content.res.Configuration(getResources().getConfiguration());
                bbtConf.setLocale(java.util.Locale.forLanguageTag(MainActivity.etiquetaIdioma(this)));
                android.content.Context bbtCtx = createConfigurationContext(bbtConf);
                StringBuilder bbtMensaje = new StringBuilder(bbtCtx.getString(R.string.noticias_defecto, bbtVersion));
                String[] bbtConsejos = bbtCtx.getResources().getStringArray(R.array.consejos);
                if (bbtConsejos.length > 0)
                    bbtMensaje.append(" - ").append(bbtConsejos[new java.util.Random().nextInt(bbtConsejos.length)]);
                // El juego va en otro proceso: la noticia descargada llega con el Intent.
                String bbtRed = getIntent() != null ? getIntent().getStringExtra("noticia") : null;
                if (bbtRed == null) bbtRed = MainActivity.noticiaRed;
                if (bbtRed != null && !bbtRed.isEmpty()) bbtMensaje.append(" - ").append(bbtRed);
                Os.setenv("BBT_NEWS_TEXT", bbtMensaje.toString(), true);
                Os.setenv("BBT_LAN_GAME_TEXT", bbtCtx.getString(R.string.lz_lan_game), true);   // "Xbox LIVE Game" del menú -> LAN
                Os.setenv("BBT_TEXTO_SALIR", bbtCtx.getString(R.string.lz_juego_salir), true);         // "Exit Game"
                Os.setenv("BBT_TEXTO_SALIENDO", bbtCtx.getString(R.string.lz_juego_saliendo), true);   // "Exiting to the Xbox Dashboard"
                Os.setenv("BBT_CABEZA_TITULO", bbtCtx.getString(R.string.lz_cabeza_titulo), true);
                Os.setenv("BBT_CABEZA_NAVIDAD", bbtCtx.getString(R.string.lz_cabeza_navidad), true);
                Os.setenv("BBT_CABEZA_SEMANA", bbtCtx.getString(R.string.lz_cabeza_semana), true);
                Os.setenv("BBT_CABEZA_SANVALENTIN", bbtCtx.getString(R.string.lz_cabeza_sanvalentin), true);
                Os.setenv("BBT_CABEZA_PASCUA", bbtCtx.getString(R.string.lz_cabeza_pascua), true);
                Os.setenv("BBT_CABEZA_HALLOWEEN", bbtCtx.getString(R.string.lz_cabeza_halloween), true);
                Os.setenv("BBT_CABEZA_GRACIAS", bbtCtx.getString(R.string.lz_cabeza_gracias), true);
                // Jugar por internet: IP de la VPN (Tailscale/ZeroTier) y las IP de anfitriones a las que preguntar directo.
                android.content.SharedPreferences bbtPrefsVpn = bbtCtx.getSharedPreferences("bbt", android.content.Context.MODE_PRIVATE);
                boolean bbtVpn = bbtPrefsVpn.getBoolean("lan_vpn", false);
                Os.setenv("BBT_LAN_VPN", bbtVpn ? "1" : "0", true);
                Os.setenv("BBT_LAN_IPS", bbtVpn ? bbtPrefsVpn.getString("lan_ips", "") : "", true);
            }
            SharedPreferences bbtPrefs = getSharedPreferences("bbt", MODE_PRIVATE);
            Os.setenv("BBT_VIBRATION", bbtPrefs.getBoolean("vibracion", true) ? "1" : "0", true);
            Os.setenv("BBT_VIBRATION_LEVEL", String.valueOf(bbtPrefs.getInt("vibracion_nivel", 100)), true);
            Os.setenv("BBT_MP_TACTIL_MANDO", bbtPrefs.getBoolean("mp_tactil_mando", false) ? "1" : "0", true);
            Os.setenv("BBT_VIB_TOQUE", bbtPrefs.getBoolean("vibracion_toque", true) ? "1" : "0", true);
            Os.setenv("BBT_VIB_NIVEL", String.valueOf(bbtPrefs.getInt("vibracion_toque_nivel", 100)), true);
            Os.setenv("SDL_ACCELEROMETER_AS_JOYSTICK", "0", true);
            // Audio con OpenSL ES: con AAudio y auriculares Bluetooth, todo el audio y los vídeos
            // iban lentos (búferes grandes e irregulares). Se puede cambiar con env.txt.
            Os.setenv("SDL_AUDIO_DRIVER", "opensles", true);
            // Pruebas: variables de entorno en files/env.txt (líneas VARIABLE=valor), antes de arrancar SDL.
            // También desde la carpeta del juego (/sdcard/BBT): en algunos teléfonos la carpeta externa de la app
            // no se puede usar. Se lee primero esa y después la de la app, que manda si las dos existen.
            File bbtJuego = MainActivity.gameDir(this);
            File[] bbtEnvs = {new File(bbtJuego != null ? bbtJuego : base, "env.txt"), new File(base, "env.txt")};
            for (File env : bbtEnvs) {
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
            }
        } catch (ErrnoException e) {
            android.util.Log.e("BBT", "No se pudieron fijar las variables de entorno", e);
        }
        // Pantalla ancha (experimental): genera (si hace falta) y activa el mod de fondos; con otros modos lo desactiva.
        try {
            android.util.Log.i("BBT", "Pantalla ancha (fondos): " + AnchoFondos.preparar(base,
                    MainActivity.gameDir(this), MainActivity.modoPantalla(getSharedPreferences("bbt", MODE_PRIVATE))));
        } catch (Exception | OutOfMemoryError e) {
            android.util.Log.e("BBT", "No se pudo preparar el mod de fondos", e);
        }
        // Barras del sistema ocultas desde el principio (antes de que SDL lo haga, ya con el juego cargado).
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null) {
                getWindow().getInsetsController().hide(android.view.WindowInsets.Type.systemBars());
                getWindow().getInsetsController().setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
            }
        } catch (RuntimeException ignorada) { }
        instalarCacheShaders();
        super.onCreate(savedInstanceState);   // aquí SDL carga las librerías y luego arranca main
        // SDLActivity.onCreate pide una ventana sin pantalla completa (setWindowStyle(false)) y eso vuelve a mostrar las
        // barras hasta que el juego crea su ventana. Este aviso va detrás del de SDL en la cola: se aplica antes del primer cuadro.
        new android.os.Handler(getMainLooper()).post(this::ocultarBarras);
        // BBT: giro de pantalla instantáneo (sin animación): durante la animación de rotación del
        // sistema la pantalla no atiende toques, y al abrir desde una pantalla de inicio vertical se notaba.
        android.view.WindowManager.LayoutParams bbtVentana = getWindow().getAttributes();
        bbtVentana.rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT;
        getWindow().setAttributes(bbtVentana);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        applyPowerSavings();

        if (mLayout != null) {
            touch = new TouchControlsView(this);
            instalarContadorFps();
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

    /** Barras del sistema ocultas, igual que el modo pantalla completa de SDL. */
    private void ocultarBarras() {
        try {
            android.view.Window w = getWindow();
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            if (android.os.Build.VERSION.SDK_INT >= 30 && w.getInsetsController() != null) {
                w.getInsetsController().hide(android.view.WindowInsets.Type.systemBars());
                w.getInsetsController().setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
            mFullscreenModeActive = true;   // así SDL también las vuelve a esconder si aparecen
        } catch (RuntimeException ignorada) { }
    }

    @Override
    public void onWindowFocusChanged(boolean foco) {
        super.onWindowFocusChanged(foco);
        if (foco) ocultarBarras();
    }

    /** Llamado desde C++ cuando el juego pide salir (botón Salir del menú principal): vuelve al lanzador. */
    public void volverAlLanzador() {
        runOnUiThread(() -> {
            // El lanzador se cierra al abrir el juego: hay que abrirlo de nuevo (en su proceso) antes de salir.
            android.content.Intent lanzador = new android.content.Intent(this, MainActivity.class);
            lanzador.putExtra("desde_juego", true);
            lanzador.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(lanzador);
            overridePendingTransition(0, 0);
            finish();
            // El juego corre en su propio proceso (":juego"): se cierra entero y la próxima partida arranca limpia.
            new android.os.Handler(getMainLooper()).postDelayed(() -> System.exit(0), 300);
        });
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
        if (achievementList != null) {
            int tecla = event.getKeyCode();
            if (tecla == android.view.KeyEvent.KEYCODE_BACK || tecla == android.view.KeyEvent.KEYCODE_BUTTON_B
                    || tecla == android.view.KeyEvent.KEYCODE_ESCAPE) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP) closeAchievementList();
                return true;
            }
        }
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
    private final java.util.ArrayDeque<Object[]> pendingAchievements = new java.util.ArrayDeque<>();   // BBT_ICONO_LOGRO
    private boolean achievementShowing = false;

    /** Llamado desde C++ (rex_app.cpp) al desbloquear un logro. */
    public void showAchievement(final String label, final int gamerscore) {
        showAchievementIcon(label, gamerscore, null);
    }

    /** Igual, con la imagen del logro (PNG de la base XDBF del juego); null = trofeo. */
    public void showAchievementIcon(final String label, final int gamerscore, final byte[] png) {
        runOnUiThread(() -> {
            pendingAchievements.add(new Object[] { label, String.valueOf(gamerscore), png });
            if (!achievementShowing) nextAchievement();
        });
    }

    private void nextAchievement() {
        final Object[] a = pendingAchievements.poll();
        if (a == null || notices == null) { achievementShowing = false; return; }
        achievementShowing = true;
        final View card = buildAchievementCard((String) a[0], (String) a[1], (byte[]) a[2]);
        notices.addView(card);
        final float dy = -24 * getResources().getDisplayMetrics().density;
        card.setAlpha(0f);
        card.setTranslationY(dy);
        card.animate().alpha(1f).translationY(0f).setDuration(300).withEndAction(() ->
                card.animate().alpha(0f).translationY(dy).setStartDelay(4000).setDuration(400)
                        .withEndAction(() -> { notices.removeView(card); nextAchievement(); }));
    }

    // ---- Pantalla de logros (la abre el juego al elegir "Logros" en su menú) ----
    private View achievementList;

    public void showAchievementList(final String json) {
        runOnUiThread(() -> {
            if (achievementList != null || mLayout == null) return;
            try {
                achievementList = buildAchievementList(new org.json.JSONArray(json));
            } catch (org.json.JSONException e) {
                android.util.Log.e("BBT", "Lista de logros no válida", e);
                return;
            }
            mLayout.addView(achievementList, new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            achievementList.setAlpha(0f);
            achievementList.animate().alpha(1f).setDuration(150).start();
        });
    }

    private void closeAchievementList() {
        final View v = achievementList;
        if (v == null) return;
        achievementList = null;
        v.animate().alpha(0f).setDuration(120).withEndAction(() -> {
            if (v.getParent() instanceof android.view.ViewGroup)
                ((android.view.ViewGroup) v.getParent()).removeView(v);
        }).start();
    }

    private android.widget.TextView gCircle(float d, android.graphics.Typeface bold, boolean on) {
        android.widget.TextView g = new android.widget.TextView(this);
        g.setText("G");
        g.setTextColor(0xFF1E2127);
        g.setTextSize(8.5f);
        g.setTypeface(bold);
        g.setGravity(android.view.Gravity.CENTER);
        android.graphics.drawable.GradientDrawable c = new android.graphics.drawable.GradientDrawable();
        c.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        c.setColor(on ? 0xFFF6F6F6 : 0xFF6E727A);
        g.setBackground(c);
        g.setLayoutParams(new android.widget.LinearLayout.LayoutParams((int) (14 * d), (int) (14 * d)));
        return g;
    }

    private View buildAchievementList(org.json.JSONArray lista) throws org.json.JSONException {
        final float d = getResources().getDisplayMetrics().density;
        final android.graphics.Typeface bold = getResources().getFont(R.font.montserrat_bold);
        final android.graphics.Typeface medium = getResources().getFont(R.font.montserrat_medium);
        final int WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
        final int MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT;

        // Fondo oscurecido: tocar fuera del panel cierra la pantalla.
        android.widget.FrameLayout raiz = new android.widget.FrameLayout(this);
        raiz.setBackgroundColor(0xB3000000);
        raiz.setClickable(true);
        raiz.setOnClickListener(v -> closeAchievementList());

        // Panel con el estilo de la tarjeta de logros.
        android.widget.LinearLayout panel = new android.widget.LinearLayout(this);
        panel.setOrientation(android.widget.LinearLayout.VERTICAL);
        panel.setClickable(true);
        panel.setPadding((int) (18 * d), (int) (14 * d), (int) (18 * d), (int) (14 * d));
        android.graphics.drawable.GradientDrawable fondo = new android.graphics.drawable.GradientDrawable();
        fondo.setColor(0xF51E2127);
        fondo.setCornerRadius(22 * d);
        fondo.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
        panel.setBackground(fondo);
        int ancho = (int) Math.min(560 * d, getResources().getDisplayMetrics().widthPixels * 0.9f);
        android.widget.FrameLayout.LayoutParams plp =
                new android.widget.FrameLayout.LayoutParams(ancho, MATCH, android.view.Gravity.CENTER);
        plp.topMargin = plp.bottomMargin = (int) (16 * d);

        // Cabecera: título y botón de cerrar.
        android.widget.LinearLayout cab = new android.widget.LinearLayout(this);
        cab.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView titulo = new android.widget.TextView(this);
        titulo.setText(R.string.logros_titulo);
        titulo.setTextColor(0xFFF6F6F6);
        titulo.setTextSize(18);
        titulo.setTypeface(bold);
        cab.addView(titulo, new android.widget.LinearLayout.LayoutParams(0, WRAP, 1f));
        android.widget.TextView cerrar = new android.widget.TextView(this);
        cerrar.setText("✕");
        cerrar.setTextColor(0xFFB0B4BA);
        cerrar.setTextSize(18);
        cerrar.setPadding((int) (10 * d), (int) (4 * d), (int) (4 * d), (int) (4 * d));
        cerrar.setOnClickListener(v -> closeAchievementList());
        cab.addView(cerrar);
        panel.addView(cab);

        // Resumen: logros y puntos conseguidos, con barra de progreso.
        int total = lista.length(), hechos = 0, gTotal = 0, gHechos = 0;
        for (int i = 0; i < total; i++) {
            org.json.JSONObject a = lista.getJSONObject(i);
            gTotal += a.optInt("g");
            if (a.optInt("u") == 1) { hechos++; gHechos += a.optInt("g"); }
        }
        android.widget.LinearLayout resumen = new android.widget.LinearLayout(this);
        resumen.setGravity(android.view.Gravity.CENTER_VERTICAL);
        android.widget.TextView cuenta = new android.widget.TextView(this);
        cuenta.setText(hechos + " / " + total + "     ");
        cuenta.setTextColor(0xFFE8E8E8);
        cuenta.setTextSize(13);
        cuenta.setTypeface(medium);
        resumen.addView(cuenta);
        resumen.addView(gCircle(d, bold, true));
        android.widget.TextView puntos = new android.widget.TextView(this);
        puntos.setText("  " + gHechos + " / " + gTotal);
        puntos.setTextColor(0xFFE8E8E8);
        puntos.setTextSize(13);
        puntos.setTypeface(medium);
        resumen.addView(puntos);
        android.widget.LinearLayout.LayoutParams rlp = new android.widget.LinearLayout.LayoutParams(WRAP, WRAP);
        rlp.topMargin = (int) (6 * d);
        panel.addView(resumen, rlp);
        android.widget.ProgressBar barra =
                new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(Math.max(1, total));
        barra.setProgress(hechos);
        barra.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFF2C531));
        barra.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF2A2E35));
        android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(MATCH, (int) (6 * d));
        blp.topMargin = (int) (8 * d);
        blp.bottomMargin = (int) (12 * d);
        panel.addView(barra, blp);

        // Lista: primero los desbloqueados, luego los bloqueados.
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        android.widget.LinearLayout filas = new android.widget.LinearLayout(this);
        filas.setOrientation(android.widget.LinearLayout.VERTICAL);
        for (int pasada = 1; pasada >= 0; pasada--) {
            for (int i = 0; i < total; i++) {
                org.json.JSONObject a = lista.getJSONObject(i);
                if (a.optInt("u") == pasada) filas.addView(buildAchievementRow(a, bold, medium, d));
            }
        }
        scroll.addView(filas);
        panel.addView(scroll, new android.widget.LinearLayout.LayoutParams(MATCH, 0, 1f));

        raiz.addView(panel, plp);
        return raiz;
    }

    private View buildAchievementRow(org.json.JSONObject a, android.graphics.Typeface bold,
                                     android.graphics.Typeface medium, float d) {
        final boolean hecho = a.optInt("u") == 1;
        final int WRAP = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
        android.widget.LinearLayout fila = new android.widget.LinearLayout(this);
        fila.setGravity(android.view.Gravity.CENTER_VERTICAL);
        fila.setPadding((int) (10 * d), (int) (8 * d), (int) (12 * d), (int) (8 * d));
        android.graphics.drawable.GradientDrawable fondo = new android.graphics.drawable.GradientDrawable();
        fondo.setColor(0xEB1E2127);
        fondo.setCornerRadius(8 * d);
        fondo.setStroke((int) Math.max(1, 1.5f * d), hecho ? 0x73F2C531 : 0xFF60666E);
        fila.setBackground(fondo);

        android.widget.ImageView insignia = new android.widget.ImageView(this);
        android.graphics.Bitmap imagen = null;
        String b64 = a.optString("i");
        if (!b64.isEmpty()) {
            try {
                byte[] png = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
                imagen = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
            } catch (IllegalArgumentException e) {
                imagen = null;
            }
        }
        if (imagen != null) {
            insignia.setImageBitmap(imagen);
            insignia.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            final float radio = 5 * d;
            insignia.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radio);
                }
            });
            insignia.setClipToOutline(true);
        } else {
            insignia.setImageResource(R.drawable.ic_achievement_badge);
        }
        if (!hecho) {
            android.graphics.ColorMatrix gris = new android.graphics.ColorMatrix();
            gris.setSaturation(0);
            insignia.setColorFilter(new android.graphics.ColorMatrixColorFilter(gris));
            insignia.setAlpha(0.45f);
        }
        if (imagen != null) {   // BBT_MARCO_LISTA: contorno dorado si está conseguido, gris si no (como el aviso)
            android.widget.FrameLayout marco = new android.widget.FrameLayout(this);
            android.graphics.drawable.GradientDrawable borde = new android.graphics.drawable.GradientDrawable();
            borde.setCornerRadius(7 * d);
            borde.setColor(hecho ? 0xFFF2C531 : 0xFF5A5E66);
            marco.setBackground(borde);
            int b = (int) Math.max(1, 2 * d);
            marco.setPadding(b, b, b, b);
            marco.addView(insignia, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            fila.addView(marco, new android.widget.LinearLayout.LayoutParams((int) (42 * d), (int) (42 * d)));
        } else {
            fila.addView(insignia, new android.widget.LinearLayout.LayoutParams((int) (42 * d), (int) (42 * d)));
        }

        android.widget.LinearLayout textos = new android.widget.LinearLayout(this);
        textos.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView nombre = new android.widget.TextView(this);
        nombre.setText(a.optString("n"));
        nombre.setTextColor(hecho ? 0xFFF6F6F6 : 0xFF9A9EA6);
        nombre.setTextSize(14);
        nombre.setTypeface(bold);
        textos.addView(nombre);
        android.widget.LinearLayout gfila = new android.widget.LinearLayout(this);
        gfila.setGravity(android.view.Gravity.CENTER_VERTICAL);
        gfila.addView(gCircle(d, bold, hecho));
        android.widget.TextView g = new android.widget.TextView(this);
        g.setText("  " + a.optInt("g"));
        g.setTextColor(hecho ? 0xFFE8E8E8 : 0xFF7E828A);
        g.setTextSize(12);
        g.setTypeface(medium);
        gfila.addView(g);
        android.widget.LinearLayout.LayoutParams glp = new android.widget.LinearLayout.LayoutParams(WRAP, WRAP);
        glp.topMargin = (int) (2 * d);
        textos.addView(gfila, glp);
        String desc = a.optString("d");
        if (!desc.isEmpty()) {
            android.widget.TextView descripcion = new android.widget.TextView(this);
            descripcion.setText(desc);
            descripcion.setTextColor(hecho ? 0xFFC8CCD2 : 0xFF7E828A);
            descripcion.setTextSize(12);
            descripcion.setTypeface(medium);
            android.widget.LinearLayout.LayoutParams dlp = new android.widget.LinearLayout.LayoutParams(WRAP, WRAP);
            dlp.topMargin = (int) (3 * d);
            textos.addView(descripcion, dlp);
        }
        android.widget.LinearLayout.LayoutParams tlp = new android.widget.LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = (int) (12 * d);
        fila.addView(textos, tlp);

        android.widget.LinearLayout.LayoutParams flp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, WRAP);
        flp.bottomMargin = (int) (8 * d);
        fila.setLayoutParams(flp);
        return fila;
    }

    // ---- Teclado del sistema (XamShowKeyboardUI): diálogo nativo con el teclado del teléfono ----
    private volatile String tecladoResultado = null;

    public void showKeyboard(final String titulo, final String desc, final String propuesto, final int max) {
        tecladoResultado = null;
        runOnUiThread(() -> {
            final float d = getResources().getDisplayMetrics().density;
            final android.graphics.Typeface bold = getResources().getFont(R.font.montserrat_bold);
            final android.graphics.Typeface medium = getResources().getFont(R.font.montserrat_medium);
            final android.app.Dialog dialogo = new android.app.Dialog(this);
            dialogo.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

            // Panel con el estilo de la tarjeta de logros.
            android.widget.LinearLayout panel = new android.widget.LinearLayout(this);
            panel.setOrientation(android.widget.LinearLayout.VERTICAL);
            panel.setPadding((int) (22 * d), (int) (18 * d), (int) (22 * d), (int) (18 * d));
            android.graphics.drawable.GradientDrawable fondo = new android.graphics.drawable.GradientDrawable();
            fondo.setColor(0xF51E2127);
            fondo.setCornerRadius(22 * d);
            fondo.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
            panel.setBackground(fondo);

            if (!titulo.isEmpty()) {
                android.widget.TextView t = new android.widget.TextView(this);
                t.setText(titulo);
                t.setTypeface(bold);
                t.setTextSize(18);
                t.setTextColor(0xFFF2C531);
                panel.addView(t);
            }
            if (!desc.isEmpty()) {
                android.widget.TextView t = new android.widget.TextView(this);
                t.setText(desc);
                t.setTypeface(medium);
                t.setTextSize(13);
                t.setTextColor(0xFFB0B4BA);
                android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.topMargin = (int) (6 * d);
                panel.addView(t, lp);
            }

            final android.widget.EditText campo = new android.widget.EditText(this);
            campo.setText(propuesto);
            campo.setSingleLine(true);
            campo.setSelectAllOnFocus(true);
            campo.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            if (max > 0)
                campo.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(max)});
            campo.setTypeface(medium);
            campo.setTextColor(0xFFF6F6F6);
            campo.setHintTextColor(0xFF6E727A);
            android.graphics.drawable.GradientDrawable fondoCampo = new android.graphics.drawable.GradientDrawable();
            fondoCampo.setColor(0xFF14161A);
            fondoCampo.setCornerRadius(14 * d);
            fondoCampo.setStroke((int) Math.max(1, 1.5f * d), 0xFFF2C531);
            campo.setBackground(fondoCampo);
            campo.setPadding((int) (14 * d), (int) (10 * d), (int) (14 * d), (int) (10 * d));
            android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = (int) (14 * d);
            panel.addView(campo, clp);

            final Runnable aceptar = () -> {
                tecladoResultado = "1" + campo.getText();
                dialogo.dismiss();
            };
            campo.setOnEditorActionListener((v, accion, evento) -> {
                aceptar.run();
                return true;
            });

            android.widget.LinearLayout botones = new android.widget.LinearLayout(this);
            botones.setGravity(android.view.Gravity.END);
            botones.addView(botonPildora(getString(android.R.string.cancel), false, d, bold, v -> {
                tecladoResultado = "0";
                dialogo.dismiss();
            }));
            botones.addView(botonPildora(getString(android.R.string.ok), true, d, bold, v -> aceptar.run()));
            android.widget.LinearLayout.LayoutParams blp = new android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = (int) (16 * d);
            panel.addView(botones, blp);

            dialogo.setContentView(panel);
            dialogo.setOnCancelListener(di -> {
                if (tecladoResultado == null) tecladoResultado = "0";
            });
            android.view.Window w = dialogo.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                w.setLayout((int) Math.min(460 * d, getResources().getDisplayMetrics().widthPixels * 0.9f),
                        android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
            }
            dialogo.setOnShowListener(di -> campo.requestFocus());
            dialogo.show();
        });
    }

    private android.widget.TextView botonPildora(String texto, boolean principal, float d,
                                                 android.graphics.Typeface bold, View.OnClickListener accion) {
        android.widget.TextView b = new android.widget.TextView(this);
        b.setText(texto);
        b.setTypeface(bold);
        b.setTextSize(15);
        b.setGravity(android.view.Gravity.CENTER);
        b.setPadding((int) (22 * d), 0, (int) (22 * d), 0);
        android.graphics.drawable.GradientDrawable f = new android.graphics.drawable.GradientDrawable();
        f.setCornerRadius(999 * d);
        if (principal) {
            f.setColor(0xFFF2C531);
            b.setTextColor(0xFF1A1405);
        } else {
            f.setColor(0xFF1E2127);
            f.setStroke((int) Math.max(1, 1.5f * d), 0xFF60666E);
            b.setTextColor(0xFFF6F6F6);
        }
        b.setBackground(f);
        b.setOnClickListener(accion);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, (int) (44 * d));
        lp.leftMargin = (int) (10 * d);
        b.setLayoutParams(lp);
        return b;
    }

    /** Respuesta del diálogo: "1texto" si se aceptó, "0" si se canceló, null si sigue abierto. */
    public String pollKeyboard() {
        String r = tecladoResultado;
        if (r != null) tecladoResultado = null;
        return r;
    }

    // ---- Vibración del juego sin mando: el motor del teléfono (amplitud 0-255; 0 = parar) ----
    private android.os.Vibrator vibrador;

    public void vibrar(int amplitud) {
        if (vibrador == null) {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm =
                        (android.os.VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
                vibrador = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrador = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
            }
        }
        if (vibrador == null || !vibrador.hasVibrator()) return;
        if (amplitud <= 0) {
            vibrador.cancel();
            return;
        }
        int a = vibrador.hasAmplitudeControl() ? Math.min(255, Math.max(1, amplitud))
                : android.os.VibrationEffect.DEFAULT_AMPLITUDE;
        vibrador.vibrate(android.os.VibrationEffect.createOneShot(1000, a));
    }

    /** Instala la caché de shaders incluida en el APK (assets/shader_cache) en la del juego, si la del
     *  teléfono no existe o es más pequeña. Así no hay tirones la primera vez en una instalación nueva. */
    private void instalarCacheShaders() {
        java.io.File destino = new java.io.File(getExternalFilesDir(null), "data/bbt/cache/shaders/shareable");
        String[] archivos;
        try {
            archivos = getAssets().list("shader_cache");
        } catch (java.io.IOException e) {
            return;
        }
        if (archivos == null || archivos.length == 0) return;
        destino.mkdirs();
        for (String nombre : archivos) {
            if (nombre.equals("driver")) continue;   // subcarpeta (caché del renderizador nativo)
            java.io.File f = new java.io.File(destino, nombre);
            long tamApk = -1;
            try (android.content.res.AssetFileDescriptor afd = getAssets().openFd("shader_cache/" + nombre)) {
                tamApk = afd.getLength();
            } catch (java.io.IOException comprimido) {
                // Sin tamaño (archivo comprimido): solo se copia si no existe.
            }
            if (f.exists() && (tamApk < 0 || f.length() >= tamApk)) continue;
            try (java.io.InputStream in = getAssets().open("shader_cache/" + nombre);
                 java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                android.util.Log.i("BBT", "Caché de shaders instalada: " + nombre);
            } catch (java.io.IOException e) {
                android.util.Log.w("BBT", "No se pudo instalar la caché " + nombre, e);
            }
        }
        // Caché de pipelines del renderizador nativo (su nombre incluye la GPU y el controlador: en otro
        // teléfono no se usa). Misma regla: solo si en el teléfono no existe o es más pequeña.
        try {
            String[] driver = getAssets().list("shader_cache/driver");
            java.io.File dDriver = new java.io.File(getExternalFilesDir(null), "data/bbt/cache/shaders/driver");
            if (driver != null && driver.length > 0) {
                dDriver.mkdirs();
                for (String nombre : driver) {
                    java.io.File f = new java.io.File(dDriver, nombre);
                    long tamApk = -1;
                    try (android.content.res.AssetFileDescriptor afd = getAssets().openFd("shader_cache/driver/" + nombre)) {
                        tamApk = afd.getLength();
                    } catch (java.io.IOException comprimido) {
                    }
                    if (f.exists() && (tamApk < 0 || f.length() >= tamApk)) continue;
                    try (java.io.InputStream in = getAssets().open("shader_cache/driver/" + nombre);
                         java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        android.util.Log.i("BBT", "Caché del renderizador nativo instalada: " + nombre);
                    }
                }
            }
        } catch (java.io.IOException e) {
            android.util.Log.w("BBT", "No se pudo instalar la caché del renderizador nativo", e);
        }
    }

    // ---- Contador de fps (Ajustes > Pantalla): fuera de la capa táctil, visible también con mando ----
    private android.widget.TextView contadorFps;

    private void instalarContadorFps() {
        if (!getSharedPreferences("bbt", MODE_PRIVATE).getBoolean("mostrar_fps", false)) return;
        final float d = getResources().getDisplayMetrics().density;
        contadorFps = new android.widget.TextView(this);
        contadorFps.setTextColor(0xFFF6F6F6);
        contadorFps.setTextSize(12);
        contadorFps.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        contadorFps.setPadding((int) (8 * d), (int) (3 * d), (int) (8 * d), (int) (3 * d));
        android.graphics.drawable.GradientDrawable fondo = new android.graphics.drawable.GradientDrawable();
        fondo.setColor(0xB31E2127);
        fondo.setCornerRadius(999 * d);
        contadorFps.setBackground(fondo);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP | android.view.Gravity.START);
        lp.leftMargin = lp.topMargin = (int) (12 * d);
        addContentView(contadorFps, lp);
        contadorFps.post(new Runnable() {
            @Override public void run() {
                int x10 = 0;
                try { x10 = TouchControlsView.nativeGetFps(); } catch (UnsatisfiedLinkError e) { }
                contadorFps.setText(Math.round(x10 / 10f) + " fps");
                contadorFps.postDelayed(this, 500);
            }
        });
    }

    // ---- Vibración por evento del juego (detectado por su sonido): ver BbtVibrarSonido ----
    // 1 morir, 2 golpe recibido, 3 explosión, 4 aterrizar, 5 recoger, 6 explotar con Y, 7 terminar el nivel,
    // 8 barras, 9 impulso, 10 aleteo, 11 punto de control, 12 roca, 13 teletransporte,
    // 14 redoble de la explosión con Y, 15 salto.
    // Destino: 1 teléfono, 2 mandos conectados, 3 los dos.
    public void vibrarEvento(int tipo, float volumen, int destino) {
        android.content.SharedPreferences p = getSharedPreferences("bbt", MODE_PRIVATE);
        if (!p.getBoolean("vibracion_toque", true)) return;
        final float nivel = p.getInt("vibracion_toque_nivel", 100) / 100f * Math.max(0.3f, Math.min(1f, volumen));
        android.os.VibrationEffect efecto;
        switch (tipo) {
            case 1:  efecto = onda(new long[] {90}, new int[] {220}, nivel); break;
            case 2:  efecto = onda(new long[] {50}, new int[] {150}, nivel); break;
            case 3:  efecto = onda(new long[] {60, 60, 80}, new int[] {170, 100, 40}, nivel); break;
            case 4:  efecto = onda(new long[] {15}, new int[] {45}, nivel); break;
            case 5:  efecto = onda(new long[] {18, 50, 18}, new int[] {80, 0, 80}, nivel); break;
            case 6:  efecto = onda(new long[] {70, 60, 60}, new int[] {230, 140, 60}, nivel); break;
            case 7:  efecto = onda(new long[] {40, 70, 40, 70, 40, 70, 140}, new int[] {90, 0, 130, 0, 170, 0, 210}, nivel); break;
            case 8:  efecto = onda(new long[] {20}, new int[] {55}, nivel); break;
            case 9:  efecto = onda(new long[] {30, 40, 70}, new int[] {80, 150, 200}, nivel); break;
            case 10: efecto = onda(new long[] {15}, new int[] {50}, nivel); break;
            case 11: efecto = onda(new long[] {25, 60, 25}, new int[] {100, 0, 140}, nivel); break;
            case 12: efecto = onda(new long[] {80}, new int[] {200}, nivel); break;
            case 13: efecto = onda(new long[] {35, 35, 35, 35}, new int[] {60, 130, 60, 130}, nivel); break;
            case 14:  // redoble: empieza la explosión con Y
                if ((destino & 1) != 0 && touch != null) touch.empezarExplosion();
                if ((destino & 2) != 0) {
                    try {
                        vibrarMandos(onda(new long[] {300, 300, 300, 300}, new int[] {30, 55, 80, 105}, nivel));
                    } catch (RuntimeException ignorada) {
                    }
                }
                return;
            case 15:  // salto real: un clic
                efecto = android.os.Build.VERSION.SDK_INT >= 29
                        ? android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_CLICK)
                        : onda(new long[] {14}, new int[] {110}, nivel);
                break;
            default: return;
        }
        try {
            if ((destino & 1) != 0) {
                android.os.Vibrator v;
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    android.os.VibratorManager vm = (android.os.VibratorManager) getSystemService(VIBRATOR_MANAGER_SERVICE);
                    v = vm != null ? vm.getDefaultVibrator() : null;
                } else {
                    v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
                }
                if (v != null && v.hasVibrator()) v.vibrate(efecto);
            }
            if ((destino & 2) != 0) vibrarMandos(efecto);
        } catch (RuntimeException ignorada) {
            // Sin vibración en este dispositivo.
        }
    }

    /** Vibración en cada mando conectado, a través del sistema (su propio vibrador). */
    private void vibrarMandos(android.os.VibrationEffect efecto) {
        for (int id : android.view.InputDevice.getDeviceIds()) {
            android.view.InputDevice d = android.view.InputDevice.getDevice(id);
            if (d == null || (d.getSources() & android.view.InputDevice.SOURCE_GAMEPAD) != android.view.InputDevice.SOURCE_GAMEPAD)
                continue;
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm = d.getVibratorManager();
                if (vm.getVibratorIds().length > 0)
                    vm.vibrate(android.os.CombinedVibration.createParallel(efecto));
            } else {
                android.os.Vibrator v = d.getVibrator();
                if (v != null && v.hasVibrator()) v.vibrate(efecto);
            }
        }
    }

    private static android.os.VibrationEffect onda(long[] tiempos, int[] fuerzas, float nivel) {
        int[] a = new int[fuerzas.length];
        for (int i = 0; i < a.length; i++) a[i] = fuerzas[i] == 0 ? 0 : amp(fuerzas[i], nivel);
        return android.os.VibrationEffect.createWaveform(tiempos, a, -1);
    }

    private static int amp(int base, float nivel) {
        return Math.max(1, Math.min(255, Math.round(base * nivel)));
    }

    private View buildAchievementCard(String label, String gamerscore, byte[] png) {
        final float d = getResources().getDisplayMetrics().density;
        final android.graphics.Typeface bold = getResources().getFont(R.font.montserrat_bold);
        final android.graphics.Typeface medium = getResources().getFont(R.font.montserrat_medium);
        final int oscuro = 0xFF1E2127;

        // Píldora oscura con contorno fino.
        android.widget.LinearLayout card = new android.widget.LinearLayout(this);
        card.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        card.setGravity(android.view.Gravity.CENTER_VERTICAL);
        card.setPadding((int) (18 * d), (int) (10 * d), (int) (28 * d), (int) (10 * d));   // BBT_ICONOS_LISTA: más margen
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setColor(0xEB1E2127);
        bg.setCornerRadius(999 * d);
        bg.setStroke((int) Math.max(1, 1.5f * d), 0x73F2C531);   // dorado tenue, como los logros desbloqueados
        card.setBackground(bg);
        card.setElevation(6 * d);

        // Imagen del logro (esquinas redondeadas y borde dorado); si no hay, la insignia con el trofeo.
        android.graphics.Bitmap bmp = png != null ? android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length) : null;
        if (bmp != null) {
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageBitmap(bmp);
            icon.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            final float radio = 5 * d;   // BBT_MARCOS_RECTOS
            icon.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View v, android.graphics.Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radio);
                }
            });
            icon.setClipToOutline(true);
            android.widget.FrameLayout marco = new android.widget.FrameLayout(this);
            android.graphics.drawable.GradientDrawable borde = new android.graphics.drawable.GradientDrawable();
            borde.setCornerRadius(radio + 2 * d);
            borde.setColor(0xFFF2C531);
            marco.setBackground(borde);
            int b = (int) Math.max(1, 2 * d);
            marco.setPadding(b, b, b, b);
            marco.addView(icon, new android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            card.addView(marco, new android.widget.LinearLayout.LayoutParams((int) (42 * d), (int) (42 * d)));
        } else {
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageResource(R.drawable.ic_achievement_badge);
            card.addView(icon, new android.widget.LinearLayout.LayoutParams((int) (46 * d), (int) (46 * d)));
        }

        // Textos: título y, debajo, "G" + "puntos - nombre".
        android.widget.LinearLayout texts = new android.widget.LinearLayout(this);
        texts.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.TextView title = new android.widget.TextView(this);
        title.setText(R.string.logro_desbloqueado);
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
        lp.topMargin = (int) (24 * d);
        card.setLayoutParams(lp);
        return card;
    }

    /** Idioma del teléfono traducido a los códigos de idioma de la Xbox 360 (XGetLanguage).
     *  Si el juego no tiene ese idioma, usa inglés por su cuenta. */
    // Idioma elegido en los ajustes (0 = automático, según el idioma del teléfono).
    static int idiomaElegido = 0;

    private static int xboxLanguage() {
        if (idiomaElegido > 0) return idiomaElegido;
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
        args.add("--game_data_root=" + MainActivity.gameDir(this).getAbsolutePath());
        // Renderizador nativo (Ajustes > Pantalla), a 60 fps. args.txt se lee después y puede cambiarlo.
        // Siempre el nativo; si existe renderizador_emulado.txt en la carpeta de la app, el emulado (salida de emergencia).
        if (!new java.io.File(getExternalFilesDir(null), "renderizador_emulado.txt").exists()) {
            args.add("--nx_renderer=native");
            args.add("--nx_min_frame_vblanks=1");
        }
        args.add("--kernel.license_mask=1");
        args.add("--bbt_skip_live_warning=true");   // siempre: el aviso de Xbox Live ya no es opcional
        final int modoImagen = MainActivity.modoPantalla(getSharedPreferences("bbt", MODE_PRIVATE));
        // Pantalla ancha (experimental): los ganchos del juego se activan si existe este archivo.
        try {
            java.io.File marca = new java.io.File(getExternalFilesDir(null), "bbt_pantalla_ancha.txt");
            if (modoImagen == 2) new java.io.FileOutputStream(marca).close();
            else marca.delete();
        } catch (Exception ignorada) { }
        if (modoImagen != 0) {
            // Prueba de pantalla ancha: el modo de vídeo que ve el juego, con 720 de alto y la proporción de esta pantalla.
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            getWindowManager().getDefaultDisplay().getRealMetrics(dm);
            int largo = Math.max(dm.widthPixels, dm.heightPixels), corto = Math.max(1, Math.min(dm.widthPixels, dm.heightPixels));
            int ancho = Math.round(720f * largo / corto / 8f) * 8;
            if (ancho > 1280) {
                args.add("--video_mode_width=" + ancho);
                android.util.Log.i("BBT", "pantalla ancha: modo de vídeo " + ancho + "x720");
            }
        }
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
        // BBT: si una opción aparece varias veces (por los ajustes y por args.txt), queda solo la última. El
        // analizador del runtime rechaza las repetidas y, entonces, no aplica ninguna.
        java.util.LinkedHashMap<String, String> unicos = new java.util.LinkedHashMap<>();
        for (String a : args) {
            String clave = a.contains("=") ? a.substring(0, a.indexOf('=')) : a;
            unicos.remove(clave);
            unicos.put(clave, a);
        }
        args.clear();
        args.addAll(unicos.values());
        android.util.Log.i("BBT", "Argumentos: " + args);
        return args.toArray(new String[0]);
    }
}
