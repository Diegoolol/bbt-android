package com.bbt.recomp;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;

/** Lanzador: comprueba el permiso y los archivos del juego, y ofrece Jugar y Ajustes. */
public class MainActivity extends Activity {
    static final String PREFS = "bbt";
    // Acceso directo "Ajustes" (mantener pulsado el icono de la app).
    static final String ACCION_AJUSTES = "com.bbt.recomp.AJUSTES";
    // Posición = código de idioma de la Xbox 360 (0 = automático, según el idioma del teléfono).
    static final String[] IDIOMAS = {"Automático (idioma del teléfono)", "English", "日本語", "Deutsch",
            "Français", "Español", "Italiano", "한국어", "繁體中文", "Português", "简体中文", "Polski", "Русский"};
    static final int TOTAL_LOGROS = 30;
    // VERDE es el color de acento (ahora dorado); ORO_CLARO y ORO_OSCURO, para sus degradados.
    static final int VERDE = 0xFFF2C531, OSCURO = 0xFF14161A, PANEL = 0xF01E2127, BORDE = 0xFF60666E;
    static final int ORO_CLARO = 0xFFFFE27A, ORO_OSCURO = 0xFFD49A12, TEXTO_SOBRE_ORO = 0xFF1A1405;

    // Noticia del repositorio (noticias/<idioma>.txt), descargada al abrir el lanzador. Solo vale
    // la de esta sesión: sin red, el juego muestra solo el mensaje por defecto y un consejo.
    static final String NOTICIAS_URL = "https://raw.githubusercontent.com/Diegoolol/bbt-android/main/noticias/";
    static volatile String noticiaRed = null;
    private static boolean descargaIniciada = false;
    static volatile boolean noticiaTerminada = false;   // la descarga ha terminado (bien o mal)

    private float d;
    private android.content.Context loc;   // recursos en el idioma del juego

    private void actualizarIdioma() {
        android.content.res.Configuration conf = new android.content.res.Configuration(getResources().getConfiguration());
        conf.setLocale(java.util.Locale.forLanguageTag(etiquetaIdioma(this)));
        loc = createConfigurationContext(conf);
    }

    private String t(int id, Object... args) {
        return args.length == 0 ? loc.getString(id) : loc.getString(id, args);
    }

    /** Lista de idiomas para elegir, con "Automático" traducido. */
    private String[] idiomasLocales() {
        String[] l = IDIOMAS.clone();
        l[0] = t(R.string.lz_idioma_auto_largo);
        return l;
    }
    private Typeface bold, medium;

    /** BBT_IMPORTAR_JUEGO: copia importada desde el paquete original (Ajustes > Datos), en la carpeta de la app. */
    static File juegoImportado(android.content.Context c) {
        File base = c.getExternalFilesDir(null);
        return base == null ? null : new File(base, "juego");
    }

    static boolean usaJuegoImportado(android.content.Context c) {
        File j = juegoImportado(c);
        return j != null && new File(j, "default.xex").exists();
    }

    /** Carpeta del juego: la importada; si no, la elegida en Ajustes > Datos o, por defecto, Almacenamiento interno/BBT. */
    static File gameDir(android.content.Context c) {
        if (usaJuegoImportado(c)) return juegoImportado(c);
        String r = c.getSharedPreferences(PREFS, MODE_PRIVATE).getString("ruta_juego", "");
        return r.isEmpty() ? new File(Environment.getExternalStorageDirectory(), "BBT") : new File(r);
    }

    @Override
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        // BBT: giro de pantalla instantáneo (sin animación): durante la animación de rotación del
        // sistema la pantalla no atiende toques, y al abrir desde una pantalla de inicio vertical se notaba.
        android.view.WindowManager.LayoutParams bbtVentana = getWindow().getAttributes();
        bbtVentana.rotationAnimation = android.view.WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT;
        getWindow().setAttributes(bbtVentana);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!informeRevisado) {   // una vez por arranque: ¿el proceso anterior terminó por un fallo?
            informeRevisado = true;
            new Thread(() -> {
                String cierre = Informe.cierreNuevo(this, getSharedPreferences(PREFS, MODE_PRIVATE));
                if (cierre != null) runOnUiThread(() -> crearInforme(cierre));
            }).start();
        }
        pantallaCompleta();
        if (!Environment.isExternalStorageManager()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        d = getResources().getDisplayMetrics().density;
        bold = getResources().getFont(R.font.montserrat_bold);
        medium = getResources().getFont(R.font.montserrat_medium);
        actualizarIdioma();
        if (!new File(gameDir(this), "default.xex").exists()) {
            LinearLayout col = pantalla();
            col.addView(texto(t(R.string.lz_juego_falta_titulo), bold, 20, VERDE));
            TextView explicacion = texto(t(R.string.lz_juego_falta, gameDir(this).toString()), medium, 14, 0xFFE8E8E8);
            explicacion.setGravity(Gravity.CENTER);
            explicacion.setPadding(0, (int) (12 * d), 0, (int) (20 * d));
            col.addView(explicacion);
            col.addView(botonDorado(t(R.string.lz_juego_importar), v -> elegirPaqueteJuego()));
            setContentView(col);
            return;
        }
        if (volverACabezas) {
            volverACabezas = false;
            mostrarCabezas();
            return;
        }
        if (volverAAjustes) {
            volverAAjustes = false;
            mostrarAjustes();
            return;
        }
        // BBT_NOMBRE_PRIMERO: la primera vez, solo el fondo y el diálogo del nombre; el lanzador aparece después, ya con
        // el nombre elegido (no con el de por defecto). También se comprueba al pulsar Jugar.
        if (!nombreListo()) {
            setContentView(fondoLanzador());
            getWindow().getDecorView().post(() -> pedirNombre(() -> {
                if (ACCION_AJUSTES.equals(getIntent().getAction())) mostrarAjustes(); else mostrarInicio();
            }));
            return;
        }
        if (ACCION_AJUSTES.equals(getIntent().getAction())) {
            mostrarAjustes();
        } else {
            mostrarInicio();
        }
    }

    // ---- Pantalla de carga: un fondo negro que tapa el lanzador mientras se monta (al principio no responde) ----
    private View capaCarga;
    private boolean capaJugarListo = false;

    @Override
    protected void onPostCreate(android.os.Bundle estado) {
        super.onPostCreate(estado);
        if (capaCarga != null) return;
        try {
            final View capa = new View(this);
            capa.setBackgroundColor(0xFF000000);
            capa.setClickable(true);   // mientras está, no deja tocar lo de debajo
            ((ViewGroup) getWindow().getDecorView()).addView(capa, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            capaCarga = capa;
            final long inicio = android.os.SystemClock.uptimeMillis();
            final Runnable quitar = () -> {
                if (capaCarga != capa) return;
                capaCarga = null;
                capa.animate().alpha(0f).setDuration(220).withEndAction(() -> {
                    if (capa.getParent() instanceof ViewGroup) ((ViewGroup) capa.getParent()).removeView(capa);
                }).start();
            };
            // Cuando el hilo de la interfaz se queda sin trabajo, el lanzador ya responde: se quita (al menos 0,3 s; como mucho 6 s).
            // Además, espera a que el botón Jugar esté listo (noticia y copia), como mucho 4 s.
            final Runnable[] cuandoListo = new Runnable[1];
            cuandoListo[0] = () -> {
                if (capaJugarListo || android.os.SystemClock.uptimeMillis() - inicio > 4000) quitar.run();
                else capa.postDelayed(cuandoListo[0], 100);
            };
            capa.post(() -> android.os.Looper.myQueue().addIdleHandler(() -> {
                capa.postDelayed(cuandoListo[0], Math.max(0, 300 - (android.os.SystemClock.uptimeMillis() - inicio)));
                return false;
            }));
            capa.postDelayed(quitar, 6000);
        } catch (RuntimeException e) {
            android.util.Log.w("BBT", "Pantalla de carga no disponible", e);
        }
    }

    /** Muestra una pantalla del lanzador: la anterior se disuelve encima de la nueva, así lo que no cambia se queda quieto. */
    private void mostrarConFundido(View v) {
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(OSCURO));
        android.view.ViewGroup cont = findViewById(android.R.id.content);
        android.graphics.Bitmap foto = null;
        View vieja = (cont != null && cont.getChildCount() > 0) ? cont.getChildAt(0) : null;
        if (vieja != null && vieja.getWidth() > 0 && vieja.getHeight() > 0) {
            try {
                foto = android.graphics.Bitmap.createBitmap(vieja.getWidth(), vieja.getHeight(), android.graphics.Bitmap.Config.ARGB_8888);
                vieja.draw(new android.graphics.Canvas(foto));
            } catch (Throwable e) { foto = null; }
        }
        v.setAlpha(1f);
        v.setTranslationY(0f);
        setContentView(v);
        if (foto == null || cont == null) return;
        final android.view.ViewGroup c = cont;
        final ImageView capa = new ImageView(this);
        capa.setScaleType(ImageView.ScaleType.MATRIX);   // la foto en su sitio exacto, sin escalar
        capa.setImageBitmap(foto);
        c.addView(capa, new FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        capa.animate().alpha(0f).setDuration(220)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.2f))
                .withEndAction(new Runnable() { @Override public void run() { c.removeView(capa); } }).start();
    }

    private void pantallaCompleta() {
        if (Build.VERSION.SDK_INT >= 30 && getWindow().getInsetsController() != null) {
            getWindow().getInsetsController().hide(WindowInsets.Type.systemBars());
            getWindow().getInsetsController().setSystemBarsBehavior(
                    android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private void iniciarJuego() {
        // El nombre se elige una sola vez (lo usan el progreso y las partidas LAN).
        if (!nombreListo()) { runOnUiThread(() -> pedirNombre(this::iniciarJuego)); return; }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong("ultima_partida", System.currentTimeMillis()).apply();   // BBT_LANZADOR_V2
        startActivity(new Intent(this, GameActivity.class).putExtra("noticia", noticiaRed));
        overridePendingTransition(0, 0);   // sin animación
        // El lanzador sigue visible hasta que el juego abre su ventana (sin ventana de arranque): se cierra después.
        new android.os.Handler(getMainLooper()).postDelayed(this::finish, 2000);
    }

    // ---- Piezas de la interfaz, con el estilo de la tarjeta y la pantalla de logros ----
    private LinearLayout pantalla() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);
        col.setPadding((int) (32 * d), (int) (24 * d), (int) (32 * d), (int) (24 * d));
        col.setBackgroundColor(OSCURO);
        return col;
    }

    private TextView texto(String t, Typeface tf, float sp, int color) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTypeface(tf);
        v.setTextSize(sp);
        v.setTextColor(color);
        return v;
    }

    /** Luz suave en forma de elipse: se desvanece por completo antes de su borde (no se ve cortada). */
    private android.graphics.drawable.Drawable luzElipseFondo(final int color, final int alfa) {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint pl = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.DITHER_FLAG);
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float w = b.width(), h = b.height();
                if (w <= 0 || h <= 0) return;
                int rgb = color & 0x00FFFFFF;
                pl.setShader(new android.graphics.RadialGradient(0, 0, 1,
                        new int[] {(alfa << 24) | rgb, ((alfa * 2 / 5) << 24) | rgb, ((alfa / 8) << 24) | rgb, rgb},
                        new float[] {0f, 0.45f, 0.75f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                c.save();
                c.translate(b.exactCenterX(), b.exactCenterY());
                c.scale(w / 2, h / 2);
                c.drawCircle(0, 0, 1, pl);
                c.restore();
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    /** Resplandor que sigue el borde redondeado de una tarjeta (los "focos" encendidos), dentro del margen dado. */
    private android.graphics.drawable.Drawable luzBorde(final int color, final int alfa, final int margen) {
        return new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint pl = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.DITHER_FLAG);
            private final android.graphics.RectF r = new android.graphics.RectF();
            @Override public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                pl.setStyle(android.graphics.Paint.Style.STROKE);
                pl.setStrokeWidth(4 * d);
                pl.setColor((alfa << 24) | (color & 0x00FFFFFF));
                pl.setMaskFilter(new android.graphics.BlurMaskFilter(10 * d, android.graphics.BlurMaskFilter.Blur.NORMAL));
                r.set(b.left + margen, b.top + margen, b.right - margen, b.bottom - margen);
                c.drawRoundRect(r, 14 * d, 14 * d, pl);
            }
            @Override public void setAlpha(int a) {}
            @Override public void setColorFilter(android.graphics.ColorFilter f) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    private View luzElipse(int color, int alfa) {
        View v = new View(this);
        v.setBackground(luzElipseFondo(color, alfa));
        return v;
    }

    /** Fondo del botón Jugar: degradado dorado con un borde claro. */
    private GradientDrawable fondoJugar() {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[] {ORO_CLARO, VERDE, ORO_OSCURO});
        g.setCornerRadius(16 * d);
        g.setStroke((int) (2 * d), 0x59FFFFFF);
        return g;
    }

    private GradientDrawable fondoRedondeado(int color, float radioDp, int borde) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radioDp * d);
        if (borde != 0) g.setStroke((int) Math.max(1, 1.5f * d), borde);
        return g;
    }

    private TextView etiquetaPildora(String t) {
        TextView v = texto(t, medium, 11, 0xFFC8CCD2);
        v.setBackground(fondoRedondeado(0xEB1E2127, 999, BORDE));
        v.setPadding((int) (10 * d), (int) (4 * d), (int) (10 * d), (int) (4 * d));
        return v;
    }

    private TextView botonSimple(String t, boolean principal, View.OnClickListener accion) {
        TextView b = texto(t, bold, 16, principal ? OSCURO : 0xFFF6F6F6);
        b.setGravity(Gravity.CENTER);
        b.setBackground(fondoRedondeado(principal ? VERDE : 0xFF1E2127, 999, principal ? 0 : BORDE));
        b.setOnClickListener(accion);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (240 * d), (int) (50 * d));
        lp.topMargin = (int) (12 * d);
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        b.setLayoutParams(lp);
        return b;
    }

    private TextView etiqueta(String t) {
        TextView v = texto(t, bold, 14, 0xFFB0B4BA);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (18 * d);
        v.setLayoutParams(lp);
        return v;
    }

    // ---- Datos para el lanzador ----
    private String nombreJugador() {
        String n = getSharedPreferences(PREFS, MODE_PRIVATE).getString("nombre", "");
        return n.isEmpty() ? "Curved" : n;
    }

    /** Logros desbloqueados del jugador, contados en su archivo de logros. */
    private int logrosDesbloqueados() {
        File f = new File(getExternalFilesDir(null), "data/bbt/achievements/" + nombreJugador() + "/58410A30.toml");
        int n = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String linea;
            while ((linea = r.readLine()) != null) if (linea.contains("filetime")) n++;
        } catch (IOException e) {
            return 0;
        }
        return Math.min(n, TOTAL_LOGROS);
    }

    /** "Fabricante Modelo · Procesador", con nombre comercial para los procesadores más comunes. */
    private String dispositivo() {
        String fab = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER;
        String modelo = Build.MODEL == null ? "" : Build.MODEL;
        String nombre = modelo.toLowerCase().startsWith(fab.toLowerCase()) ? modelo
                : (fab.isEmpty() ? "" : Character.toUpperCase(fab.charAt(0)) + fab.substring(1) + " ") + modelo;
        String soc = Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "";
        String comercial;
        switch (soc == null ? "" : soc.toUpperCase()) {
            case "GS101": comercial = "Tensor"; break;
            case "GS201": comercial = "Tensor G2"; break;
            case "GS301": case "ZUMA": comercial = "Tensor G3"; break;
            case "ZUMAPRO": comercial = "Tensor G4"; break;
            case "SM8450": comercial = "Snapdragon 8 Gen 1"; break;
            case "SM8475": comercial = "Snapdragon 8+ Gen 1"; break;
            case "SM8550": comercial = "Snapdragon 8 Gen 2"; break;
            case "SM8650": comercial = "Snapdragon 8 Gen 3"; break;
            case "SM8750": comercial = "Snapdragon 8 Elite"; break;
            case "SM7325": comercial = "Snapdragon 778G"; break;
            case "SM7450": comercial = "Snapdragon 7 Gen 1"; break;
            case "SDM670": comercial = "Snapdragon 670"; break;
            case "SM6150": comercial = "Snapdragon 675"; break;
            default: comercial = soc == null ? "" : soc;
        }
        return comercial.isEmpty() ? nombre : nombre + " · " + comercial;
    }

    private String version() {
        try {
            return "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    /** Fondo común del lanzador y los ajustes: imagen del APK personal (si existe) y capa oscura. */
    private FrameLayout fondoLanzador() {
        final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
        FrameLayout raiz = new FrameLayout(this);
        // Degradado oscuro (igual en los dos APK); sin imagen de fondo.
        GradientDrawable fondoG = new GradientDrawable();
        fondoG.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        fondoG.setColors(new int[] {0xFF1B1D22, 0xFF111215, 0xFF0C0D0F});
        fondoG.setGradientCenter(0.2f, 1f);
        android.util.DisplayMetrics dmF = getResources().getDisplayMetrics();
        fondoG.setGradientRadius(Math.max(dmF.widthPixels, dmF.heightPixels) * 0.9f);
        raiz.setBackground(fondoG);
        // APK personal: su imagen de fondo con una capa oscura (el público no la trae).
        try (InputStream in = getAssets().open("fondo/fondo.jpg")) {
            ImageView imagenFondo = new ImageView(this);
            imagenFondo.setScaleType(ImageView.ScaleType.CENTER_CROP);
            imagenFondo.setImageBitmap(BitmapFactory.decodeStream(in));
            raiz.addView(imagenFondo, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View capa = new View(this);
            capa.setBackgroundColor(0x59000000);
            raiz.addView(capa, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (IOException sinImagen) {
            // APK público: solo el degradado.
        }
        return raiz;
    }

    /** Idioma del juego como etiqueta (el elegido en los ajustes o, si es automático, el del teléfono). */
    static String etiquetaIdioma(android.content.Context ctx) {
        final String[] etiquetas = {null, "en", "ja", "de", "fr", "es", "it", "ko", "zh-TW", "pt", "zh-CN", "pl", "ru"};
        int idi = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getInt("idioma", 0);
        if (idi > 0 && idi < etiquetas.length) return etiquetas[idi];
        java.util.Locale l = java.util.Locale.getDefault();
        if ("zh".equals(l.getLanguage())) {
            String pais = l.getCountry();
            return ("TW".equals(pais) || "HK".equals(pais) || "MO".equals(pais)) ? "zh-TW" : "zh-CN";
        }
        return l.getLanguage();
    }

    private void descargarNoticia() {
        if (descargaIniciada) return;
        descargaIniciada = true;
        final String idioma = etiquetaIdioma(this);
        new Thread(() -> {
            String t = leerUrl(NOTICIAS_URL + idioma + ".txt");
            if (t == null && !"en".equals(idioma)) t = leerUrl(NOTICIAS_URL + "en.txt");
            if (t != null) {
                t = t.replace('\n', ' ').replace('\r', ' ').trim();
                if (t.length() > 140) t = t.substring(0, 140);
                if (!t.isEmpty()) noticiaRed = t;
            }
            noticiaTerminada = true;
        }, "BBT noticias").start();
    }

    private static String leerUrl(String url) {
        try {
            java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
            c.setConnectTimeout(3000);
            c.setReadTimeout(3000);
            c.setUseCaches(false);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0 && b.size() < 8192) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ---- Lanzador ----
    private void mostrarInicio() {
        descargarNoticia();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        final int alto = Math.min(dm.widthPixels, dm.heightPixels);
        final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT, MATCH = ViewGroup.LayoutParams.MATCH_PARENT;

        FrameLayout raiz = fondoLanzador();

        // Título: sombrero y nombre del lanzador.
        LinearLayout titulo = new LinearLayout(this);
        titulo.setGravity(Gravity.CENTER_VERTICAL);
        ImageView sombrero = new ImageView(this);
        sombrero.setImageResource(R.drawable.ic_sombrero);
        titulo.addView(sombrero, new LinearLayout.LayoutParams((int) (40 * d), (int) (37 * d)));
        LinearLayout textosTitulo = new LinearLayout(this);
        textosTitulo.setOrientation(LinearLayout.VERTICAL);
        textosTitulo.addView(texto("BattleBlock Theater", bold, 22, 0xFFF6F6F6));
        textosTitulo.addView(texto(t(R.string.lz_subtitulo), bold, 12, VERDE));
        LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        ttlp.leftMargin = (int) (10 * d);
        titulo.addView(textosTitulo, ttlp);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.START);
        tlp.leftMargin = (int) (ancho * 0.04f);
        tlp.topMargin = (int) (alto * 0.06f);
        raiz.addView(titulo, tlp);

        // Arriba a la derecha: el dispositivo (solo información) y el botón Mods.
        LinearLayout arriba = new LinearLayout(this);
        arriba.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout disp = new LinearLayout(this);
        disp.setGravity(Gravity.CENTER_VERTICAL);
        ImageView chip = new ImageView(this);
        chip.setImageResource(R.drawable.ic_chip);
        disp.addView(chip, new LinearLayout.LayoutParams((int) (14 * d), (int) (14 * d)));
        LinearLayout.LayoutParams tdlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tdlp.leftMargin = (int) (6 * d);
        disp.addView(texto(dispositivo(), medium, 11, 0xFF8C9299), tdlp);
        arriba.addView(disp);
        LinearLayout mods = new LinearLayout(this);
        mods.setGravity(Gravity.CENTER);
        mods.setBackground(fondoRedondeado(VERDE, 12, 0));
        mods.setPadding((int) (14 * d), 0, (int) (16 * d), 0);
        ImageView icMods = new ImageView(this);
        icMods.setImageResource(R.drawable.ic_mods);
        mods.addView(icMods, new LinearLayout.LayoutParams((int) (16 * d), (int) (16 * d)));
        LinearLayout.LayoutParams tmlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tmlp.leftMargin = (int) (6 * d);
        mods.addView(texto(t(R.string.lz_mods), bold, 13, TEXTO_SOBRE_ORO), tmlp);
        mods.setFocusable(true);
        mods.setClickable(true);
        mods.setOnClickListener(v -> mostrarMods());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(WRAP, (int) (36 * d));
        mlp.leftMargin = (int) (16 * d);
        arriba.addView(mods, mlp);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.END);
        clp.rightMargin = (int) (ancho * 0.04f);
        clp.topMargin = (int) (alto * 0.06f);
        raiz.addView(arriba, clp);

        // BBT_LANZADOR_V2: portada a la izquierda (banner de fondo con degradado, "Listo para iniciar" y Jugar),
        // a la derecha logros, noticias y "tu teatro"; abajo aviso legal, versión, Ajustes y Salir.
        final int margenX = (int) (ancho * 0.04f);
        final int arribaY = (int) (alto * 0.19f);
        final int abajoY = (int) (alto * 0.14f);
        final int hueco = (int) (12 * d);
        final int anchoPortada = (int) ((ancho - 2 * margenX - hueco) * 0.615f);
        final int anchoColumna = ancho - 2 * margenX - hueco - anchoPortada;
        final int altoZona = alto - arribaY - abajoY;

        // ---- Portada ----
        FrameLayout portada = new FrameLayout(this);
        portada.setBackground(fondoRedondeado(0xFF1E2127, 18, VERDE));
        portada.setClipToOutline(true);
        android.graphics.Bitmap imgPortada = imagenPortada();
        final View[] pieRef = new View[1];   // el bloque del texto y Jugar, para saber dónde empieza el degradado
        if (imgPortada != null) {
            portada.setBackground(fondoRedondeado(0xFF101115, 18, VERDE));
            portada.addView(vistaPortada(imgPortada, pieRef), new FrameLayout.LayoutParams(MATCH, MATCH));
        } else {   // APK público: el sombrero en grande sobre el fondo oscuro
            ImageView somb = new ImageView(this);
            somb.setImageResource(R.drawable.ic_sombrero);
            somb.setAlpha(0.22f);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams((int) (120 * d), (int) (110 * d), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            slp.topMargin = (int) (altoZona * 0.12f);
            portada.addView(somb, slp);
        }
        if (imgPortada == null) {   // APK público: degradado suave sobre el fondo de la tarjeta
            View degradado = new View(this);
            degradado.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[] {0xF40D0E11, 0xC80D0E11, 0x000D0E11}));
            portada.addView(degradado, new FrameLayout.LayoutParams(MATCH, (int) (altoZona * 0.6f), Gravity.BOTTOM));
        }

        LinearLayout piePortada = new LinearLayout(this);
        pieRef[0] = piePortada;
        piePortada.setOrientation(LinearLayout.VERTICAL);
        int pp = (int) (18 * d);
        piePortada.setPadding(pp, 0, pp, pp);
        piePortada.addView(texto(t(R.string.lz_listo_iniciar), bold, 24, 0xFFF6F6F6));
        long ultima = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("ultima_partida", 0);
        // BBT_NOMBRE_OCULTO: sin nombre elegido no se muestra el de por defecto
        String quien = nombreListo() ? nombreJugador() : "";
        String cuando = ultima > 0 ? t(R.string.lz_ultima_partida, fechaCorta(ultima)) : "";
        String sub = "● " + quien + (!quien.isEmpty() && !cuando.isEmpty() ? " · " : "") + cuando;
        android.text.SpannableString subS = new android.text.SpannableString(sub);
        subS.setSpan(new android.text.style.ForegroundColorSpan(0xFF5CC26B), 0, 1, 0);
        TextView subT = texto("", medium, 12, 0xFFC9CCD1);
        subT.setText(subS);
        LinearLayout.LayoutParams sublp = new LinearLayout.LayoutParams(WRAP, WRAP);
        sublp.topMargin = (int) (2 * d);
        sublp.bottomMargin = (int) (12 * d);
        piePortada.addView(subT, sublp);

        LinearLayout jugar = new LinearLayout(this);
        jugar.setGravity(Gravity.CENTER);
        jugar.setBackground(fondoJugar());
        ImageView play = new ImageView(this);
        play.setImageResource(R.drawable.ic_play_relleno);
        jugar.addView(play, new LinearLayout.LayoutParams((int) (24 * d), (int) (24 * d)));
        TextView tj = texto(t(R.string.lz_jugar), bold, 22, OSCURO);
        LinearLayout.LayoutParams tjlp = new LinearLayout.LayoutParams(WRAP, WRAP);
        tjlp.leftMargin = (int) (8 * d);
        jugar.addView(tj, tjlp);
        jugar.setFocusable(true);
        jugar.setClickable(true);
        jugar.setOnClickListener(v -> pulsarJugar());
        ruedaJugar = new android.widget.ProgressBar(this);
        ruedaJugar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFB0B4BA));
        jugar.addView(ruedaJugar, 0, new LinearLayout.LayoutParams((int) (22 * d), (int) (22 * d)));
        botonJugar = jugar;
        iconoJugar = play;
        textoJugar = tj;
        inicioCarga = android.os.SystemClock.uptimeMillis();
        comprobarCopiaEnSegundoPlano();
        vigilarCarga.run();
        final android.animation.ObjectAnimator moverIcono = android.animation.ObjectAnimator.ofFloat(
                iconoJugar, "translationX", 0f, 5 * d, 0f, 0f, 0f, 0f);
        moverIcono.setDuration(2000);
        moverIcono.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        moverIcono.setInterpolator(new android.view.animation.LinearInterpolator());
        iconoJugar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { moverIcono.start(); }
            @Override public void onViewDetachedFromWindow(View v) { moverIcono.cancel(); v.setTranslationX(0f); }
        });
        piePortada.addView(jugar, new LinearLayout.LayoutParams(MATCH, (int) (60 * d)));
        portada.addView(piePortada, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));
        FrameLayout.LayoutParams polp = new FrameLayout.LayoutParams(anchoPortada, altoZona, Gravity.TOP | Gravity.START);
        polp.leftMargin = margenX;
        polp.topMargin = arribaY;
        raiz.addView(portada, polp);

        // ---- Columna derecha ----
        LinearLayout columna = new LinearLayout(this);
        columna.setOrientation(LinearLayout.VERTICAL);
        columna.setGravity(Gravity.CENTER_VERTICAL);   // centradas respecto a la portada

        // BBT_LANZADOR_V2E: tarjeta de logros compacta (deja sitio a "Tu teatro")
        long ultimoLogro = ultimoLogroMs();
        LinearLayout tLogros = tarjetaInfo(t(R.string.lz_logros),
                ultimoLogro > 0 ? t(R.string.lz_ultimo_logro, fechaCorta(ultimoLogro)) : null);
        int nLogros = logrosDesbloqueados();
        LinearLayout fila = new LinearLayout(this);
        fila.setGravity(Gravity.CENTER_VERTICAL);
        fila.addView(texto(String.valueOf(nLogros), bold, 18, 0xFFF6F6F6));
        fila.addView(texto(" / " + TOTAL_LOGROS, medium, 12, 0xFF8C9299));
        LinearLayout barra = new LinearLayout(this);
        barra.setBackground(fondoRedondeado(0xFF33363D, 3, 0));
        View lleno = new View(this);
        lleno.setBackground(fondoRedondeado(VERDE, 3, 0));
        barra.addView(lleno, new LinearLayout.LayoutParams(0, MATCH, Math.max(nLogros, 0)));
        barra.addView(new View(this), new LinearLayout.LayoutParams(0, MATCH, Math.max(TOTAL_LOGROS - nLogros, 0)));
        LinearLayout.LayoutParams balp = new LinearLayout.LayoutParams(0, (int) (5 * d), 1f);
        balp.leftMargin = (int) (12 * d);
        fila.addView(barra, balp);
        tLogros.addView(fila);
        columna.addView(tLogros, new LinearLayout.LayoutParams(MATCH, WRAP));

        final LinearLayout tNoticia = tarjetaInfo(t(R.string.lz_noticias), null);
        final TextView txNoticia = texto("", medium, 13, 0xFFF6F6F6);
        tNoticia.addView(txNoticia);
        tNoticia.setVisibility(View.GONE);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        nlp.topMargin = hueco;
        columna.addView(tNoticia, nlp);
        final Runnable[] verNoticia = new Runnable[1];
        verNoticia[0] = () -> {
            if (noticiaRed != null) {
                txNoticia.setText(noticiaRed);
                tNoticia.setVisibility(View.VISIBLE);
            } else if (!noticiaTerminada) {
                columna.postDelayed(verNoticia[0], 300);
            }
        };
        verNoticia[0].run();

        LinearLayout tTeatro = tarjetaInfo(t(R.string.lz_tu_teatro), null);
        boolean hayJuego = new File(gameDir(this), "default.xex").exists();
        tTeatro.addView(filaInfo(t(R.string.lz_copia_juego),
                t(!hayJuego ? R.string.lz_teatro_falta : usaJuegoImportado(this) ? R.string.lz_teatro_importada : R.string.lz_teatro_carpeta),
                hayJuego ? 0xFF5CC26B : 0xFFE8B04A));
        tTeatro.addView(filaInfo(t(R.string.lz_mods_activos), String.valueOf(modsActivos()), 0xFFF6F6F6));
        tTeatro.addView(filaInfo(t(R.string.lz_temporada), temporadaActual(), 0xFFF6F6F6));
        LinearLayout.LayoutParams tlpT = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlpT.topMargin = hueco;
        columna.addView(tTeatro, tlpT);

        FrameLayout.LayoutParams colp = new FrameLayout.LayoutParams(anchoColumna, altoZona, Gravity.TOP | Gravity.START);
        colp.leftMargin = margenX + anchoPortada + hueco;
        colp.topMargin = arribaY;
        raiz.addView(columna, colp);

        // ---- Pie: aviso legal y versión; Ajustes y Salir ----
        LinearLayout pie = new LinearLayout(this);
        pie.setGravity(Gravity.CENTER_VERTICAL);
        TextView legal = texto(t(R.string.lz_legal) + "  " + version(), medium, 11, 0xFF8C9299);
        pie.addView(legal, new LinearLayout.LayoutParams(0, WRAP, 1f));
        LinearLayout ajustes = new LinearLayout(this);
        ajustes.setGravity(Gravity.CENTER);
        ajustes.setBackground(fondoRedondeado(PANEL, 12, 0xFF3A3F47));   // como las tarjetas
        ajustes.setPadding((int) (14 * d), 0, (int) (14 * d), 0);
        ImageView engranaje = new ImageView(this);
        engranaje.setImageResource(R.drawable.ic_ajustes);
        ajustes.addView(engranaje, new LinearLayout.LayoutParams((int) (16 * d), (int) (16 * d)));
        TextView ta = texto(t(R.string.ajustes), bold, 13, 0xFFF6F6F6);
        LinearLayout.LayoutParams talp = new LinearLayout.LayoutParams(WRAP, WRAP);
        talp.leftMargin = (int) (6 * d);
        ajustes.addView(ta, talp);
        ajustes.setFocusable(true);
        ajustes.setClickable(true);
        ajustes.setOnClickListener(v -> mostrarAjustes());
        pie.addView(ajustes, new LinearLayout.LayoutParams(WRAP, (int) (36 * d)));
        TextView salir = texto("✕  " + t(R.string.lz_salir), bold, 13, 0xFFB0B4BA);
        salir.setGravity(Gravity.CENTER);
        salir.setPadding((int) (14 * d), 0, (int) (6 * d), 0);
        salir.setFocusable(true);
        salir.setClickable(true);
        salir.setOnClickListener(v -> finishAndRemoveTask());
        pie.addView(salir, new LinearLayout.LayoutParams(WRAP, (int) (36 * d)));
        FrameLayout.LayoutParams pilp = new FrameLayout.LayoutParams(ancho - 2 * margenX, WRAP, Gravity.BOTTOM | Gravity.START);
        pilp.leftMargin = margenX;
        pilp.bottomMargin = (int) (alto * 0.035f);
        raiz.addView(pie, pilp);

        mostrarConFundido(raiz);
        jugar.requestFocus();
        if (!actualizacionBuscada) {   // BBT_ACTUALIZAR: una vez por sesión, sin molestar si falla
            actualizacionBuscada = true;
            raiz.postDelayed(() -> buscarActualizacion(false), 2500);
        }
    }

    // ---- BBT_LANZADOR_V2: piezas y datos de la pantalla de inicio ----
    /** Imagen de la portada del APK personal (assets/fondo/portada.jpg o .png; si no, fondo.jpg). El público no trae ninguna. */
    private android.graphics.Bitmap imagenPortada() {
        for (String n : new String[] {"fondo/portada.jpg", "fondo/portada.png", "fondo/fondo.jpg"}) {
            try (InputStream in = getAssets().open(n)) {
                android.graphics.Bitmap b = BitmapFactory.decodeStream(in);
                if (b != null) return b;
            } catch (IOException ignorada) {
                // probar la siguiente
            }
        }
        return null;
    }

    /** BBT_LANZADOR_V2C/E: la imagen ocupa todo el ancho de la tarjeta con su proporción, arriba. El degradado termina
     *  justo en "Listo para iniciar" y debajo, detrás del texto y de Jugar, el fondo es sólido. */
    private View vistaPortada(final android.graphics.Bitmap bmp, final View[] pie) {
        return new View(this) {
            private final android.graphics.Paint pp = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint pg = new android.graphics.Paint();
            private final android.graphics.Matrix m = new android.graphics.Matrix();
            @Override protected void onDraw(android.graphics.Canvas c) {
                float w = getWidth(), h = getHeight(), bw = bmp.getWidth(), bh = bmp.getHeight();
                float s = w / bw, ih = bh * s;
                m.setScale(s, s);
                c.drawBitmap(bmp, m, pp);
                // BBT_LANZADOR_V2F: el degradado acaba en un color opaco igual al fondo de debajo (sin línea) y sigue una
                // curva suave; empieza bastante antes de "Listo para iniciar", así que el texto ya queda sobre él.
                final int oscuro = 0xFF101115, rgb = oscuro & 0x00FFFFFF;
                float texto = (pie[0] != null && pie[0].getHeight() > 0) ? h - pie[0].getHeight() : h * 0.5f;
                float fin = Math.min(Math.min(h, ih), texto + 40 * d);
                float ini = Math.max(0, fin - DEGRADADO_DP * d);
                final int[] alfas = {0x00, 0x14, 0x40, 0x80, 0xBF, 0xEB, 0xFF};
                int[] colores = new int[alfas.length];
                float[] pos = new float[alfas.length];
                for (int k = 0; k < alfas.length; k++) {
                    colores[k] = (alfas[k] << 24) | rgb;
                    pos[k] = k / (float) (alfas.length - 1);
                }
                pg.setShader(new android.graphics.LinearGradient(0, ini, 0, fin, colores, pos, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, ini, w, fin, pg);
                pg.setShader(null);
                pg.setColor(oscuro);
                c.drawRect(0, fin, w, h, pg);
            }
        };
    }

    /** Alto del degradado de la portada (dp): más, más suave; menos, más marcado. */
    private static final float DEGRADADO_DP = 130f;

    /** Tarjeta de la columna derecha: título dorado (y un texto a la derecha, opcional). */
    private LinearLayout tarjetaInfo(String titulo, String derecha) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setBackground(fondoRedondeado(PANEL, 14, 0xFF3A3F47));
        int p = (int) (12 * d);
        t.setPadding(p, (int) (10 * d), p, p);
        LinearLayout cab = new LinearLayout(this);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        TextView et = texto(titulo.toUpperCase(loc.getResources().getConfiguration().getLocales().get(0)), bold, 10, VERDE);
        et.setLetterSpacing(0.15f);
        cab.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (derecha != null) cab.addView(texto(derecha, medium, 12, 0xFFC9CCD1));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = (int) (6 * d);
        t.addView(cab, clp);
        return t;
    }

    private LinearLayout filaInfo(String etiqueta, String valor, int color) {
        LinearLayout f = new LinearLayout(this);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setPadding(0, (int) (3 * d), 0, (int) (3 * d));
        f.addView(texto(etiqueta, medium, 12, 0xFFB0B4BA), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        f.addView(texto(valor, bold, 12, color));
        return f;
    }

    private String fechaCorta(long ms) {
        java.util.Locale l = loc.getResources().getConfiguration().getLocales().get(0);
        String patron = android.text.format.DateFormat.getBestDateTimePattern(l, "dMMMyyyy");
        return new java.text.SimpleDateFormat(patron, l).format(new java.util.Date(ms));
    }

    /** Fecha del logro más reciente del archivo de logros (filetime de Windows: 100 ns desde 1601). */
    private long ultimoLogroMs() {
        File f = new File(getExternalFilesDir(null), "data/bbt/achievements/" + nombreJugador() + "/58410A30.toml");
        long max = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String linea;
            while ((linea = r.readLine()) != null) {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("filetime\\s*=\\s*(\\d+)").matcher(linea);
                if (m.find()) max = Math.max(max, Long.parseLong(m.group(1)));
            }
        } catch (IOException | NumberFormatException e) {
            return 0;
        }
        return max > 0 ? max / 10000L - 11644473600000L : 0;
    }

    /** Mods activos que puso el jugador (sin contar los del lanzador). */
    private int modsActivos() {
        int n = 0;
        try {
            for (Mods.Mod m : Mods.listar(getExternalFilesDir(null))) if (m.activo && !Mods.delLanzador(m)) n++;
        } catch (Exception e) {
            return 0;
        }
        return n;
    }

    /** Cabezas especiales de ahora mismo, con las mismas fechas que bbt_cabezas_especiales (bbt_hooks.cpp). */
    private String temporadaActual() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        int anio = c.get(java.util.Calendar.YEAR), mes = c.get(java.util.Calendar.MONTH) + 1, dia = c.get(java.util.Calendar.DAY_OF_MONTH);
        int x = mes * 100 + dia;
        if (x >= 1210 || x <= 106) return hasta(R.string.lz_temp_navidad, mes == 12 ? anio + 1 : anio, 1, 6);
        if (x >= 210 && x <= 218) return hasta(R.string.lz_temp_sanvalentin, anio, 2, 18);
        if (x >= 1015 && x <= 1105) return hasta(R.string.lz_temp_halloween, anio, 11, 5);
        {   // Pascua: de Ramos al domingo de Pascua (algoritmo anónimo gregoriano)
            int a = anio % 19, b = anio / 100, cc = anio % 100, dd = b / 4, e = b % 4, f = (b + 8) / 25, g = (b - f + 1) / 3;
            int h = (19 * a + b - dd - g + 15) % 30, i = cc / 4, k = cc % 4, l = (32 + 2 * e + 2 * i - h - k) % 7;
            int m = (a + 11 * h + 22 * l) / 451, pm = (h + l - 7 * m + 114) / 31, pd = ((h + l - 7 * m + 114) % 31) + 1;
            java.util.Calendar pascua = java.util.Calendar.getInstance();
            pascua.clear();
            pascua.set(anio, pm - 1, pd);
            int hoy = c.get(java.util.Calendar.DAY_OF_YEAR), dom = pascua.get(java.util.Calendar.DAY_OF_YEAR);
            if (hoy >= dom - 7 && hoy <= dom) return hasta(R.string.lz_temp_pascua, anio, pm, pd);
        }
        if (mes == 11) {   // Acción de Gracias: de lunes a domingo de la semana del 4.º jueves de noviembre
            java.util.Calendar nov = java.util.Calendar.getInstance();
            nov.clear();
            nov.set(anio, 10, 1);
            int primerJueves = 1 + ((java.util.Calendar.THURSDAY - nov.get(java.util.Calendar.DAY_OF_WEEK) + 7) % 7);
            int jueves = primerJueves + 21;
            if (dia >= jueves - 3 && dia <= jueves + 3) return hasta(R.string.lz_temp_gracias, anio, 11, jueves + 3);
        }
        return t(R.string.lz_temp_semanal);
    }

    private String hasta(int nombre, int anio, int mes, int dia) {
        java.util.Locale l = loc.getResources().getConfiguration().getLocales().get(0);
        java.util.Calendar f = java.util.Calendar.getInstance();
        f.clear();
        f.set(anio, mes - 1, dia);
        String patron = android.text.format.DateFormat.getBestDateTimePattern(l, "dMMM");
        return t(R.string.lz_temp_hasta, t(nombre), new java.text.SimpleDateFormat(patron, l).format(f.getTime()));
    }

    // ---- BBT_ACTUALIZAR: actualizaciones desde los releases de GitHub ----
    // Consulta el último release (api.github.com) y compara su etiqueta (vX.Y.Z) con la versión instalada. El APK público
    // lo descarga y lo instala con PackageInstaller (el sistema pide confirmación). El APK personal (lleva assets/fondo)
    // solo avisa: instalar el público encima le quitaría el fondo, el banner y los iconos propios.
    static final String API_RELEASE = "https://api.github.com/repos/Diegoolol/bbt-android/releases/latest";
    private static boolean actualizacionBuscada = false;
    private static final String ACCION_INSTALADA = "com.bbt.recomp.ACTUALIZACION_INSTALADA";

    private boolean esApkPersonal() {
        try {
            String[] f = getAssets().list("fondo");
            return f != null && f.length > 0;
        } catch (IOException e) {
            return false;
        }
    }

    /** -1, 0 o 1 comparando "1.10.2" con "1.9.1" número a número. */
    static int compararVersiones(String a, String b) {
        String[] x = a.replaceAll("[^0-9.]", "").split("\\."), y = b.replaceAll("[^0-9.]", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    private void buscarActualizacion(final boolean manual) {
        final android.app.AlertDialog carga = manual ? dialogoCarga(t(R.string.lz_act_buscando)) : null;
        new Thread(() -> {
            String tag = null, apk = null, pagina = REPO + "/releases", notas = "";   // BBT_NOTAS_RELEASE
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(API_RELEASE).openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "bbt-android");
                if (c.getResponseCode() == 200) {
                    try (InputStream in = c.getInputStream()) {
                        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                        org.json.JSONObject r = new org.json.JSONObject(b.toString("UTF-8"));
                        tag = r.optString("tag_name", null);
                        pagina = r.optString("html_url", pagina);
                        notas = r.optString("body", "");
                        org.json.JSONArray assets = r.optJSONArray("assets");
                        for (int i = 0; assets != null && i < assets.length(); i++) {
                            org.json.JSONObject a = assets.getJSONObject(i);
                            if (a.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                                apk = a.optString("browser_download_url", null);
                                break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                tag = null;
            }
            final String fTag = tag, fApk = apk, fPagina = pagina, fNotas = notas;
            runOnUiThread(() -> {
                if (carga != null) carga.dismiss();
                if (isFinishing()) return;
                String actual = version().replaceFirst("^v", "");
                if (fTag == null) { if (manual) aviso(t(R.string.lz_act_error_buscar)); return; }
                if (compararVersiones(fTag, actual) <= 0) { if (manual) aviso(t(R.string.lz_act_al_dia)); return; }
                SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
                if (!manual && fTag.equals(p.getString("actualizacion_omitida", ""))) return;   // ya dijo "más tarde"
                mostrarActualizacion(fTag, actual, fApk, fPagina, fNotas);
            });
        }, "BBT actualizaciones").start();
    }

    /** Notas del release (markdown de GitHub) en texto simple: viñetas, sin enlaces ni símbolos, 12 líneas como mucho. */
    static String limpiarNotas(String md) {
        if (md == null) return "";
        StringBuilder sb = new StringBuilder();
        int lineas = 0;
        for (String l : md.replace("\r", "").split("\n")) {
            l = l.trim();
            if (l.isEmpty() || l.startsWith("<!--") || l.matches("^[-*_]{3,}$")) continue;
            if (l.startsWith("**Full Changelog**")) continue;
            l = l.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")          // imágenes
                 .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")       // enlaces: solo el texto
                 .replaceAll("^#+\\s*", "")
                 .replaceAll("^[-+*]\\s+", "• ")
                 .replaceAll("^\\d+[.)]\\s+", "• ")
                 .replaceAll("[*_`]", "")
                 .trim();
            if (l.isEmpty()) continue;
            if (++lineas > 12) { sb.append("…"); break; }
            sb.append(l).append('\n');
        }
        return sb.toString().trim();
    }

    private void mostrarActualizacion(String tag, String actual, String apk, String pagina, String notasMd) {
        final boolean personal = esApkPersonal();
        final String notas = limpiarNotas(notasMd);
        Dialogo dl = new Dialogo()
                .setTitle(t(R.string.lz_act_titulo))
                .setMessage(t(R.string.lz_act_mensaje, tag, "v" + actual)
                        + (notas.isEmpty() ? "" : "\n\n" + t(R.string.lz_act_novedades) + "\n" + notas)
                        + (personal ? "\n\n" + t(R.string.lz_act_personal) : ""))
                .setNegativeButton(t(R.string.lz_act_despues), (di, w) ->
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("actualizacion_omitida", tag).apply());
        if (personal || apk == null)
            dl.setPositiveButton(t(R.string.lz_act_ver), (di, w) -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(pagina))));
        else
            dl.setPositiveButton(t(R.string.lz_act_instalar), (di, w) -> descargarEInstalar(apk));
        dl.show();
    }

    private void descargarEInstalar(final String url) {
        if (!getPackageManager().canRequestPackageInstalls()) {   // permiso "instalar apps desconocidas" para BBT
            aviso(t(R.string.lz_act_permiso));
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
            return;
        }
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_act_descargando));
        new Thread(() -> {
            File destino = new File(getExternalCacheDir(), "bbt_actualizacion.apk");
            boolean ok = false;
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                c.setInstanceFollowRedirects(true);   // GitHub redirige a su almacenamiento
                c.setConnectTimeout(10000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", "bbt-android");
                try (InputStream in = c.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(destino)) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                ok = destino.length() > 1024 * 1024;
            } catch (Exception e) {
                ok = false;
            }
            final boolean fOk = ok;
            runOnUiThread(() -> {
                carga.dismiss();
                if (!fOk) { aviso(t(R.string.lz_act_error)); return; }
                instalarApk(destino);
            });
        }, "BBT descarga").start();
    }

    private void instalarApk(File apk) {
        try {
            android.content.pm.PackageInstaller pi = getPackageManager().getPackageInstaller();
            android.content.pm.PackageInstaller.SessionParams sp =
                    new android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            int id = pi.createSession(sp);
            try (android.content.pm.PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = new java.io.FileInputStream(apk); java.io.OutputStream out = s.openWrite("bbt", 0, apk.length())) {
                    byte[] buf = new byte[1 << 16];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    s.fsync(out);
                }
                // El sistema avisa del resultado aquí; si necesita la confirmación del usuario, la abrimos.
                android.content.BroadcastReceiver r = new android.content.BroadcastReceiver() {
                    @Override public void onReceive(android.content.Context ctx, Intent it) {
                        int estado = it.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999);
                        if (estado == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                            Intent confirmar = Build.VERSION.SDK_INT >= 33
                                    ? it.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                                    : it.getParcelableExtra(Intent.EXTRA_INTENT);
                            if (confirmar != null) {
                                confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                startActivity(confirmar);
                            }
                        } else if (estado != android.content.pm.PackageInstaller.STATUS_SUCCESS) {
                            aviso(t(R.string.lz_act_error));
                        }
                    }
                };
                android.content.IntentFilter filtro = new android.content.IntentFilter(ACCION_INSTALADA);
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, filtro, android.content.Context.RECEIVER_NOT_EXPORTED);
                else registerReceiver(r, filtro);
                Intent aviso = new Intent(ACCION_INSTALADA).setPackage(getPackageName());
                android.app.PendingIntent pend = android.app.PendingIntent.getBroadcast(this, id, aviso,
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_MUTABLE);
                s.commit(pend.getIntentSender());
            }
        } catch (Exception e) {
            aviso(t(R.string.lz_act_error));
        }
    }

    // ---- Ajustes por secciones: se guardan al momento ----
    static final String REPO = "https://github.com/Diegoolol/bbt-android";
    private static final String[] SECCIONES = {"Jugador", "Juego", "Controles", "Pantalla", "Datos", "Acerca de"};
    private static final int[] SECCIONES_ID = {R.string.lz_sec_jugador, R.string.lz_sec_juego,
            R.string.lz_sec_controles, R.string.lz_sec_pantalla, R.string.lz_sec_datos, R.string.lz_sec_acerca};
    private int seccionActual = 0;
    private LinearLayout listaSecciones, panelAjustes;
    private SharedPreferences prefs;

    private void mostrarAjustes() {
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        final int alto = Math.min(dm.widthPixels, dm.heightPixels);
        final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
        FrameLayout raiz = fondoLanzador();

        // Barra superior: volver, título y aviso.
        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        TextView volver = texto("←", bold, 16, 0xFFF6F6F6);
        volver.setGravity(Gravity.CENTER);
        volver.setBackground(fondoRedondeado(0x00000000, 999, BORDE));
        volver.setFocusable(true);
        volver.setOnClickListener(v -> mostrarInicio());
        barra.addView(volver, new LinearLayout.LayoutParams((int) (34 * d), (int) (34 * d)));
        TextView titulo = texto(t(R.string.ajustes), bold, 20, 0xFFF6F6F6);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = (int) (12 * d);
        barra.addView(titulo, tlp);
        barra.addView(texto(t(R.string.lz_guardado), medium, 11, 0xFFB0B4BA));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams((int) (ancho * 0.94f), WRAP, Gravity.TOP | Gravity.START);
        blp.leftMargin = (int) (ancho * 0.03f);
        blp.topMargin = (int) (alto * 0.05f);
        raiz.addView(barra, blp);

        // Secciones a la izquierda.
        listaSecciones = new LinearLayout(this);
        listaSecciones.setOrientation(LinearLayout.VERTICAL);
        listaSecciones.setBackground(fondoRedondeado(PANEL, 18, BORDE));
        int p8 = (int) (8 * d);
        listaSecciones.setPadding(p8, p8, p8, p8);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams((int) (ancho * 0.26f), (int) (alto * 0.76f),
                Gravity.TOP | Gravity.START);
        slp.leftMargin = (int) (ancho * 0.03f);
        slp.topMargin = (int) (alto * 0.19f);
        raiz.addView(listaSecciones, slp);

        // Opciones a la derecha.
        panelAjustes = new LinearLayout(this);
        panelAjustes.setOrientation(LinearLayout.VERTICAL);
        panelAjustes.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (10 * d));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(fondoRedondeado(PANEL, 18, BORDE));
        scroll.addView(panelAjustes);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams((int) (ancho * 0.66f), (int) (alto * 0.76f),
                Gravity.TOP | Gravity.START);
        plp.leftMargin = (int) (ancho * 0.31f);
        plp.topMargin = (int) (alto * 0.19f);
        raiz.addView(scroll, plp);

        dibujarSecciones();
        dibujarPanel();
        mostrarConFundido(raiz);
    }

    private void dibujarSecciones() {
        listaSecciones.removeAllViews();
        for (int i = 0; i < SECCIONES.length; i++) {
            final int k = i;
            final boolean actual = i == seccionActual;
            TextView sec = texto(t(SECCIONES_ID[i]), actual ? bold : medium, 14, actual ? OSCURO : 0xFFB0B4BA);
            sec.setGravity(Gravity.CENTER_VERTICAL);
            sec.setPadding((int) (14 * d), 0, (int) (14 * d), 0);
            if (actual) sec.setBackground(fondoRedondeado(VERDE, 12, 0));
            sec.setFocusable(true);
            sec.setOnClickListener(v -> {
                seccionActual = k;
                // Al cambiar de categoría, el panel entra con un fundido y un pequeño desplazamiento.
                panelAjustes.setAlpha(0f);
                panelAjustes.setTranslationX(24 * d);
                panelAjustes.animate().alpha(1f).translationX(0f).setDuration(180)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
                dibujarSecciones();
                dibujarPanel();
            });
            listaSecciones.addView(sec, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (42 * d)));
        }
    }

    /** Muestra u oculta una fila de los ajustes creciendo/encogiendo su altura con un fundido. */
    private void desplegar(final View v, final boolean mostrar) {
        final ViewGroup.LayoutParams lp = v.getLayoutParams();
        int desde, hasta;
        if (mostrar) {
            View padre = (View) v.getParent();
            int ancho = padre.getWidth() - padre.getPaddingLeft() - padre.getPaddingRight();
            v.measure(View.MeasureSpec.makeMeasureSpec(ancho, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            desde = 0;
            hasta = v.getMeasuredHeight();
            lp.height = 0;
            v.setAlpha(0f);
            v.setVisibility(View.VISIBLE);
        } else {
            if (v.getVisibility() != View.VISIBLE) return;
            desde = v.getHeight();
            hasta = 0;
        }
        v.requestLayout();
        android.animation.ValueAnimator a = android.animation.ValueAnimator.ofInt(desde, hasta);
        a.setDuration(240);
        a.setInterpolator(new android.view.animation.DecelerateInterpolator(1.4f));
        a.addUpdateListener(an -> {
            lp.height = (int) an.getAnimatedValue();
            v.setAlpha(mostrar ? an.getAnimatedFraction() : 1f - an.getAnimatedFraction());
            v.requestLayout();
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator x) {
                if (!mostrar) v.setVisibility(View.GONE);
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                v.setAlpha(1f);
                v.requestLayout();
            }
        });
        a.start();
    }

    private String textoIps() {
        String s = prefs.getString("lan_ips", "");
        return s.isEmpty() ? t(R.string.lz_lan_ips_vacia) : s;
    }

    /** IP de los anfitriones para unirse por internet (separadas por comas); vacío = solo la red local. */
    private void editarIps() {
        final android.widget.EditText campo = new android.widget.EditText(this);
        campo.setSingleLine(true);
        campo.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        campo.setHint("100.64.0.1");
        campo.setText(prefs.getString("lan_ips", ""));
        FrameLayout marcoIp = new FrameLayout(this);
        marcoIp.setPadding(0, (int) (8 * d), 0, 0);
        marcoIp.addView(campo);
        new Dialogo()
                .setTitle(t(R.string.lz_lan_ips))
                .setMessage(t(R.string.lz_lan_ips_sub))
                .setView(marcoIp)
                .setPositiveButton(android.R.string.ok, (di, b) -> {
                    StringBuilder sb = new StringBuilder();
                    for (String u : campo.getText().toString().trim().split("[,;\\s]+")) {
                        if (u.isEmpty()) continue;
                        if (!u.matches("((25[0-5]|2[0-4]\\d|1?\\d?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1?\\d?\\d)")) {
                            aviso(t(R.string.lz_lan_ips_invalida, u));
                            return;
                        }
                        if (sb.length() > 0) sb.append(',');
                        sb.append(u);
                    }
                    prefs.edit().putString("lan_ips", sb.toString()).apply();
                    dibujarPanel();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void dibujarPanel() {
        panelAjustes.removeAllViews();
        panelAjustes.addView(texto(t(SECCIONES_ID[seccionActual]), bold, 13, VERDE));
        switch (seccionActual) {
            case 0:   // Jugador
                panelAjustes.addView(fila(t(R.string.lz_nombre), t(R.string.lz_nombre_sub),
                        pildora(nombreJugador(), v -> editarNombre())));
                panelAjustes.addView(fila(t(R.string.lz_logros), t(R.string.lz_logros_sub, logrosDesbloqueados(), TOTAL_LOGROS), null));
                panelAjustes.addView(fila(t(R.string.lz_cabezas), t(R.string.lz_cabezas_sub),
                        pildora("›", v -> mostrarCabezas())));
                for (int j = 1; j <= 1; j++) {
                    final int jug = j;
                    panelAjustes.addView(fila(t(R.string.lz_mochila_elegir), t(R.string.lz_mochila_sub),
                            pildora(t(MOCHILA_NOMBRES[indiceMochila(jug)]), v -> elegirMochila(jug))));
                }
                panelAjustes.addView(fila(t(R.string.lz_mochila_crear), t(R.string.lz_mochila_crear_sub),
                        pildora("›", v -> elegirMochilaPng())));
                break;
            case 1: {   // Juego
                int idi = Math.max(0, Math.min(IDIOMAS.length - 1, prefs.getInt("idioma", 0)));
                panelAjustes.addView(fila(t(R.string.lz_idioma), t(R.string.lz_idioma_sub),
                        pildora(idi == 0 ? t(R.string.lz_idioma_auto) : IDIOMAS[idi], v -> elegirIdioma())));
                // BBT_LAN_FIJA: el multijugador LAN va siempre activado (sin interruptor).
                // La IP solo sirve jugando por internet: su fila se despliega o pliega con el interruptor de la VPN.
                final View filaIp = fila(t(R.string.lz_lan_ips), t(R.string.lz_lan_ips_sub), pildora(textoIps(), v -> editarIps()));
                filaIp.setVisibility(prefs.getBoolean("lan_vpn", false) ? View.VISIBLE : View.GONE);
                Switch swVpn = interruptor("lan_vpn", false);
                swVpn.setOnCheckedChangeListener((b, activo) -> {
                    prefs.edit().putBoolean("lan_vpn", activo).apply();
                    desplegar(filaIp, activo);
                });
                panelAjustes.addView(fila(t(R.string.lz_lan_vpn), t(R.string.lz_lan_vpn_sub), swVpn));
                panelAjustes.addView(filaIp);
                panelAjustes.addView(fila(t(R.string.lz_informe), t(R.string.lz_informe_sub),
                        pildora("›", v -> crearInforme(null))));
                break;
            }
            case 2:   // Controles
                panelAjustes.addView(fila(t(R.string.lz_opacidad), null, deslizador("controles_opacidad", 100, 30, 100, v -> v + "%")));
                panelAjustes.addView(fila(t(R.string.lz_tamano), null,
                        deslizador("controles_tamano", 100, 70, 140, v -> v + "%")));
                panelAjustes.addView(fila(t(R.string.lz_desvanecer), t(R.string.lz_desvanecer_sub),
                        deslizador("controles_desvanecer", 12, 4, 30, v -> v + " s")));
                panelAjustes.addView(fila(t(R.string.lz_disposicion), null,
                        pildora(t(prefs.getInt("disposicion", 0) == 1 ? R.string.lz_clasica
                                        : prefs.getInt("disposicion", 0) == 2 ? R.string.lz_abanico : R.string.lz_bloques),
                                v -> elegirDisposicion())));
                panelAjustes.addView(fila(t(R.string.lz_movimiento), null,
                        pildora(t(prefs.getInt("movimiento", 0) == 1 ? R.string.lz_cruceta : R.string.lz_joystick),
                                v -> elegirMovimiento())));
                panelAjustes.addView(fila(t(R.string.lz_joystick_fijo), t(R.string.lz_joystick_fijo_sub),
                        interruptor("joystick_fijo", false)));
                panelAjustes.addView(fila(t(R.string.lz_camara), null,
                        deslizador("camara_sensibilidad", 100, 50, 200, v -> v + "%")));
                panelAjustes.addView(fila(t(R.string.lz_mp_tactil),
                        t(prefs.getBoolean("mp_tactil_mando", false) ? R.string.lz_mp_tactil_sub : R.string.lz_mp_tactil_off),
                        interruptor("mp_tactil_mando", false)));
                panelAjustes.addView(fila(t(R.string.lz_vibracion_toque), null, interruptor("vibracion_toque", true)));
                panelAjustes.addView(fila(t(R.string.lz_vibracion_intensidad), null,
                        deslizador("vibracion_toque_nivel", 100, 20, 100, v -> v + "%")));
                break;
            case 3:   // Pantalla
                panelAjustes.addView(fila(t(R.string.lz_modo_pantalla),
                        t(modoPantalla(prefs) == 2 ? R.string.lz_pantalla_ancha_exp_sub : R.string.lz_al_iniciar),
                        pildora(t(NOMBRES_MODO_PANTALLA[modoPantalla(prefs)]), v -> elegirModoPantalla())));
                panelAjustes.addView(fila(t(R.string.lz_fps), null, interruptor("mostrar_fps", false)));
                break;
            case 4: {   // Datos
                panelAjustes.addView(fila(t(R.string.lz_exportar), t(R.string.lz_exportar_sub),
                        pildora("›", v -> exportarCopia(true))));
                panelAjustes.addView(fila(t(R.string.lz_importar), t(R.string.lz_importar_sub),
                        pildora("›", v -> confirmarImportar())));
                panelAjustes.addView(fila(t(R.string.lz_xbox_importar), t(R.string.lz_xbox_importar_sub),
                        pildora("›", v -> confirmarImportarXbox())));
                panelAjustes.addView(fila(t(R.string.lz_playlists_exportar), t(R.string.lz_playlists_exportar_sub),
                        pildora("›", v -> elegirPlaylistsExportar())));
                panelAjustes.addView(fila(t(R.string.lz_playlists_importar), t(R.string.lz_playlists_importar_sub),
                        pildora("›", v -> elegirPlaylistsImportar())));
                panelAjustes.addView(fila(t(R.string.lz_gen), t(R.string.lz_gen_sub),
                        pildora("›", v -> elegirGenerar())));
                panelAjustes.addView(fila(t(R.string.lz_juego_importar), t(R.string.lz_juego_importar_sub),
                        botonDorado(t(R.string.lz_juego_importar_boton), v -> elegirPaqueteJuego())));
                if (usaJuegoImportado(this)) {
                    // Copia importada: siempre en la carpeta de la app, sin cambiar de ruta ni comprobar archivos.
                    panelAjustes.addView(fila(t(R.string.lz_ruta), t(R.string.lz_juego_en_app), null));
                } else {
                    panelAjustes.addView(fila(t(R.string.lz_copia), t(R.string.lz_copia_sub), pildora("›", v -> comprobarCopiaAhora())));
                    panelAjustes.addView(fila(t(R.string.lz_ruta), gameDir(this).getAbsolutePath(),
                            pildora(t(R.string.lz_cambiar), v -> elegirRuta())));
                    if (!prefs.getString("ruta_juego", "").isEmpty())
                        panelAjustes.addView(fila("", null, pildora(t(R.string.lz_restablecer), v -> {
                            prefs.edit().remove("ruta_juego").apply();
                            dibujarPanel();
                        })));
                }
                break;
            }
            default:   // Acerca de
                panelAjustes.addView(fila(t(R.string.lz_version), null, pildora(version(), null)));
                panelAjustes.addView(fila(t(R.string.lz_act_buscar), t(R.string.lz_act_buscar_sub),
                        pildora(t(R.string.lz_buscar), v -> buscarActualizacion(true))));
                panelAjustes.addView(fila(t(R.string.lz_dispositivo), null, pildora(dispositivo(), null)));
                panelAjustes.addView(fila(t(R.string.lz_repositorio), t(R.string.lz_repositorio_sub), pildora(t(R.string.lz_abrir),
                        v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO))))));
                panelAjustes.addView(fila(t(R.string.lz_restablecer_ajustes), t(R.string.lz_restablecer_sub),
                        pildora("›", v -> restablecerAjustes())));
                break;
        }
    }

    // ---- Piezas de los ajustes ----
    // ---- Mochila: objeto del hueco de la espalda que el runtime deja siempre visible en los jugadores ----
    // El runtime lee bbt_mochila.txt ($HOME) con el cuadro de kWingClip1/2 (-1 apagada). Se escribe en las dos
    // carpetas de datos de la app para no depender de cuál usa el runtime como $HOME.
    private static final int[] MOCHILA_CUADROS = {-1, 0, 1, 2, 3, 4, 6, 7, 8, 9};
    private static final int[] MOCHILA_NOMBRES = {R.string.lz_mochila_apagada, R.string.lz_mochila_alas,
            R.string.lz_mochila_cohete, R.string.lz_mochila_helice, R.string.lz_mochila_copa_oro,
            R.string.lz_mochila_copa_plata, R.string.lz_mochila_gema, R.string.lz_mochila_sombrero,
            R.string.lz_mochila_prisionero, R.string.lz_mochila_personalizada};

    private static String claveMochila(int jugador) { return jugador == 1 ? "mochila" : "mochila_" + jugador; }

    private int indiceMochila(int jugador) {
        int c = prefs.getInt(claveMochila(jugador), -1);
        for (int i = 0; i < MOCHILA_CUADROS.length; i++) if (MOCHILA_CUADROS[i] == c) return i;
        return 0;
    }


    static void guardarMochila(android.content.Context ctx, int cuadro) {
        java.io.File[] carpetas = {ctx.getFilesDir(), ctx.getExternalFilesDir(null)};
        for (java.io.File carpeta : carpetas) {
            if (carpeta == null) continue;
            try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(
                    new java.io.File(carpeta, "bbt_mochila.txt")), java.nio.charset.StandardCharsets.UTF_8)) {
                android.content.SharedPreferences p = ctx.getSharedPreferences(PREFS, MODE_PRIVATE);
                w.write(cuadro + " -1 -1 -1\n");   // solo el jugador local (1); el resto, sin mochila
            } catch (java.io.IOException e) {
                android.util.Log.w("BBT", "no pude guardar bbt_mochila.txt en " + carpeta, e);
            }
        }
    }

    // Crear mochila: tu PNG + el LittleGuyAnims.baf de tu copia con el cuadro 9 (Mochila.parchear) -> mod "Mochila propia".
    private void elegirMochilaPng() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        startActivityForResult(i, PEDIR_MOCHILA);
    }

    // Mochila propia: el dibujo se guarda (128x128) en la carpeta de la app y el mod "Mochila propia" se genera a
    // partir del LittleGuyAnims.baf de la copia del juego.
    private static final String PNG_MOCHILA = "mochila_propia.png";

    private void crearMochila(final Uri uri) {
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_mochila_creando));
        final File base = getExternalFilesDir(null);
        new Thread(() -> {
            String error = null;
            try {
                byte[] png = ajustarPng(uri);
                try (java.io.OutputStream o = new java.io.FileOutputStream(new File(base, PNG_MOCHILA))) {
                    o.write(png);
                }
                generarModPropio(base, png);
                prefs.edit().putInt("mochila", Mochila.CUADRO).apply();
                guardarMochila(this, Mochila.CUADRO);
            } catch (Exception | OutOfMemoryError e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String err = error;
            runOnUiThread(() -> {
                carga.dismiss();
                aviso(err != null ? t(R.string.lz_mochila_error, err) : t(R.string.lz_mochila_creada));
                dibujarPanel();
            });
        }).start();
    }

    /** La imagen elegida, ajustada a 128x128 sin deformarla (centrada, fondo transparente), como PNG. */
    private byte[] ajustarPng(Uri uri) throws java.io.IOException {
        android.graphics.Bitmap original;
        try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
            original = in == null ? null : android.graphics.BitmapFactory.decodeStream(in);
        }
        if (original == null) throw new java.io.IOException("imagen no válida");
        final int lado = Mochila.LADO;
        android.graphics.Bitmap dib = android.graphics.Bitmap.createBitmap(lado, lado, android.graphics.Bitmap.Config.ARGB_8888);
        float esc = Math.min((float) lado / original.getWidth(), (float) lado / original.getHeight());
        int w = Math.max(1, Math.round(original.getWidth() * esc)), h = Math.max(1, Math.round(original.getHeight() * esc));
        int x = (lado - w) / 2, y = (lado - h) / 2;
        new android.graphics.Canvas(dib).drawBitmap(original, null, new android.graphics.Rect(x, y, x + w, y + h),
                new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        java.io.ByteArrayOutputStream png = new java.io.ByteArrayOutputStream();
        dib.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, png);
        return png.toByteArray();
    }

    private void generarModPropio(File base, byte[] png) throws java.io.IOException {
        File baf = new File(gameDir(this), "GameData/AnimFiles/LittleGuyAnims.baf");
        if (!baf.isFile()) throw new java.io.IOException("no encuentro " + baf);
        byte[] nuevo = Mochila.comprimir(Mochila.parchear(Cabezas.descomprimir(baf)));
        String autor = nombreJugador().replace("\\", "").replace("\"", "");
        String ficha = "{\n  \"nombre\": \"Mochila propia\",\n  \"autor\": \"" + autor
                + "\",\n  \"version\": \"1\",\n  \"descripcion\": \"Creada en el lanzador\"\n}\n";
        java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream(nuevo.length + (1 << 16));
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(zip)) {
            agregarZip(z, "mod.json", ficha.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            agregarZip(z, "GameData/AnimFiles/LittleGuyAnims.baf", nuevo);
            agregarZip(z, "texturas/" + Mochila.nombreTextura(), png);
            agregarZip(z, "portada.png", png);
        }
        for (Mods.Mod m : Mods.listar(base))   // versiones anteriores, que cambian el mismo archivo
            if ("Mochila propia".equals(m.nombre) || "Mochila y mascota".equals(m.nombre)) Mods.borrar(base, m.carpeta);
        for (File carpeta : new File[] {getFilesDir(), base}) {   // restos de la mascota, ya quitada
            if (carpeta == null) continue;
            new File(carpeta, "mascota_propia.png").delete();
            new File(carpeta, "bbt_mascota.txt").delete();
        }
        Mods.instalar(new java.io.ByteArrayInputStream(zip.toByteArray()), "mochila_propia.zip", base);
    }

    private static void agregarZip(java.util.zip.ZipOutputStream z, String nombre, byte[] datos) throws java.io.IOException {
        z.putNextEntry(new java.util.zip.ZipEntry(nombre));
        z.write(datos);
        z.closeEntry();
    }

    // ---- Informe para reportar problemas (ver Informe.java) ----
    private static volatile boolean informeRevisado = false;

    private void crearInforme(final String cierre) {
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_informe_creando));
        new Thread(() -> {
            String ruta = null, error = null;
            try {
                ruta = Informe.crear(this, getSharedPreferences(PREFS, MODE_PRIVATE), cierre);
            } catch (Exception | OutOfMemoryError e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
            }
            final String r = ruta, err = error;
            runOnUiThread(() -> {
                carga.dismiss();
                String msg = err != null ? t(R.string.lz_informe_error, err)
                        : cierre != null ? t(R.string.lz_informe_cierre, cierre, r) : t(R.string.lz_informe_listo, r);
                new Dialogo()
                        .setTitle(t(R.string.lz_informe))
                        .setMessage(msg)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            });
        }).start();
    }

    // ---- Restablecer ajustes: solo los ajustes; se conservan nombre, ruta del juego y datos internos ----
    private static final String[] AJUSTES_RESTABLECIBLES = {"idioma", "saltar_aviso", "red_lan",
            "controles_opacidad", "controles_tamano", "controles_desvanecer", "disposicion",
            "movimiento", "joystick_fijo", "camara_sensibilidad", "mp_tactil_mando", "vibracion", "vibracion_nivel",
            "vibracion_toque", "vibracion_toque_nivel", "mostrar_fps", "pantalla_ancha", "modo_pantalla", "mochila", "mochila_2", "mochila_3", "mochila_4"};

    private void restablecerAjustes() {
        new Dialogo()
                .setTitle(t(R.string.lz_restablecer_ajustes))
                .setMessage(t(R.string.lz_restablecer_pregunta))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(t(R.string.lz_restablecer_si), (di, cual) -> {
                    final boolean cambiaIdioma = prefs.getInt("idioma", 0) != 0;
                    SharedPreferences.Editor e = prefs.edit();
                    for (String clave : AJUSTES_RESTABLECIBLES) e.remove(clave);
                    e.apply();
                    guardarMochila(this, -1);
                    if (cambiaIdioma) {
                        recreate();   // el idioma vuelve al del teléfono: se rehace el lanzador entero
                        return;
                    }
                    dibujarPanel();
                    aviso(t(R.string.lz_restablecer_hecho));
                })
                .show();
    }

    /** Lo primero que le falta a una carpeta para ser la del juego (sin distinguir mayúsculas), o null si está bien. */
    static String faltaEnJuego(File dir) {
        String[] necesarios = {"default.xex", "GameData", "GameData/AnimFiles", "GameData/AnimFiles/LittleGuyAnims.baf"};
        for (String rel : necesarios) {
            File f = dir;
            for (String parte : rel.split("/")) {
                File hallado = null;
                File[] hijos = f.listFiles();
                if (hijos != null)
                    for (File h : hijos)
                        if (h.getName().equalsIgnoreCase(parte)) { hallado = h; break; }
                if (hallado == null) return rel;
                f = hallado;
            }
        }
        return null;
    }

    private void elegirMochila(final int jugador) {
        String[] nombres = new String[MOCHILA_NOMBRES.length];
        for (int i = 0; i < nombres.length; i++) nombres[i] = t(MOCHILA_NOMBRES[i]);
        new Dialogo()
                .setTitle(t(R.string.lz_mochila_jugador, jugador))
                .setSingleChoiceItems(nombres, indiceMochila(jugador), (dlg, cual) -> {
                    prefs.edit().putInt(claveMochila(jugador), MOCHILA_CUADROS[cual]).apply();
                    guardarMochila(this, prefs.getInt("mochila", -1));
                    dlg.dismiss();
                    dibujarPanel();
                })
                .show();
    }

    private View fila(String titulo, String sub, View control) {
        LinearLayout cont = new LinearLayout(this);
        cont.setOrientation(LinearLayout.VERTICAL);
        LinearLayout f = new LinearLayout(this);
        f.setGravity(Gravity.CENTER_VERTICAL);
        f.setPadding(0, (int) (10 * d), 0, (int) (10 * d));
        LinearLayout textos = new LinearLayout(this);
        textos.setOrientation(LinearLayout.VERTICAL);
        textos.addView(texto(titulo, medium, 14, 0xFFF6F6F6));
        if (sub != null) textos.addView(texto(sub, medium, 11, 0xFF8A9098));
        f.addView(textos, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (control != null) f.addView(control);
        cont.addView(f);
        View linea = new View(this);
        linea.setBackgroundColor(0xFF2C3038);
        cont.addView(linea, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) d)));
        return cont;
    }

    /** BBT_MODS_LANZADOR: botón principal, dorado con texto oscuro (como Jugar o Instalar mod). */
    private TextView botonDorado(String t, View.OnClickListener accion) {
        TextView v = pildora(t, accion);
        v.setBackground(fondoRedondeado(VERDE, 999, 0));
        v.setTextColor(OSCURO);
        return v;
    }

    private TextView pildora(String t, View.OnClickListener accion) {
        TextView v = texto(t, bold, 13, 0xFFF6F6F6);
        v.setBackground(fondoRedondeado(0x00000000, 999, BORDE));
        v.setPadding((int) (14 * d), (int) (7 * d), (int) (14 * d), (int) (7 * d));
        if (accion != null) {
            v.setFocusable(true);
            v.setOnClickListener(accion);
        }
        return v;
    }

    private Switch interruptor(final String clave, boolean porDefecto) {
        Switch sw = new Switch(this);
        sw.setChecked(prefs.getBoolean(clave, porDefecto));
        int[][] estados = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new android.content.res.ColorStateList(estados, new int[] {VERDE, 0xFFB0B4BA}));
        sw.setTrackTintList(new android.content.res.ColorStateList(estados, new int[] {0x80F2C531, 0xFF3A3F47}));
        sw.setOnCheckedChangeListener((b, activo) -> {
            prefs.edit().putBoolean(clave, activo).apply();
            panelAjustes.post(this::dibujarPanel);
        });
        return sw;
    }

    private View deslizador(final String clave, int porDefecto, final int min, int max,
                            final java.util.function.IntFunction<String> formato) {
        LinearLayout c = new LinearLayout(this);
        c.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.SeekBar barra = new android.widget.SeekBar(this);
        barra.setMax(max - min);
        int valor = Math.max(min, Math.min(max, prefs.getInt(clave, porDefecto)));
        barra.setProgress(valor - min);
        barra.setProgressTintList(android.content.res.ColorStateList.valueOf(VERDE));
        barra.setThumbTintList(android.content.res.ColorStateList.valueOf(VERDE));
        barra.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF3A3F47));
        final TextView etiquetaValor = texto(formato.apply(valor), bold, 12, 0xFFF6F6F6);
        etiquetaValor.setGravity(Gravity.END);
        barra.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar s, int prog, boolean usuario) {
                etiquetaValor.setText(formato.apply(prog + min));
                prefs.edit().putInt(clave, prog + min).apply();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar s) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar s) {}
        });
        c.addView(barra, new LinearLayout.LayoutParams((int) (180 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        c.addView(etiquetaValor, new LinearLayout.LayoutParams((int) (44 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    /**
     * El nombre del jugador queda fijo: la carpeta y el cifrado del progreso dependen de él, y en la LAN identifica
     * a cada jugador. Sin nombre pero con progreso del nombre por defecto ("Curved"), se fija ese.
     */
    private boolean nombreListo() {
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getString("nombre", "").isEmpty()) return true;
        File ext = getExternalFilesDir(null);
        if (ext != null && new File(ext, "data/bbt/58410A30/profile/Curved/63E83FFF").isFile()) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("nombre", "Curved").apply();
            return true;
        }
        return false;
    }

    private static boolean nombreValido(String n) {
        if (n.isEmpty() || n.length() > 15) return false;
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-')) return false;
        }
        return true;
    }

    /** Pide el nombre (obligatorio, una sola vez) y después sigue con 'luego'. Nunca dos diálogos a la vez. */
    private boolean pidiendoNombre = false;
    private void pedirNombre(Runnable luego) {
        if (nombreListo()) { luego.run(); return; }
        if (pidiendoNombre) return;
        pidiendoNombre = true;
        final EditText campo = new EditText(this);
        campo.setHint(t(R.string.lz_nombre_ejemplo));   // "Player", sin un nombre concreto
        campo.setSingleLine(true);
        campo.setFilters(new InputFilter[] {new InputFilter.LengthFilter(15)});
        FrameLayout marco = new FrameLayout(this);
        marco.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        marco.addView(campo);
        new Dialogo()
                .setTitle(t(R.string.lz_nombre))
                .setMessage(t(R.string.lz_nombre_pedir))
                .setView(marco)
                .setCancelable(false)
                .setPositiveButton(android.R.string.ok, (di, w) -> {
                    pidiendoNombre = false;
                    if (nombreListo()) { luego.run(); return; }   // ya se eligió: no se cambia
                    String n = campo.getText().toString().trim();
                    if (!nombreValido(n)) { aviso(t(R.string.lz_nombre_invalido)); pedirNombre(luego); return; }
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("nombre", n).apply();
                    luego.run();
                })
                .show();
    }


    private void editarNombre() {
        if (nombreListo()) { aviso(t(R.string.lz_nombre_fijo)); return; }
        final EditText campoNombre = new EditText(this);
        campoNombre.setText(prefs.getString("nombre", ""));
        campoNombre.setHint("Curved");
        campoNombre.setSingleLine(true);
        campoNombre.setFilters(new InputFilter[] {new InputFilter.LengthFilter(15)});
        FrameLayout marco = new FrameLayout(this);
        marco.setPadding((int) (24 * d), (int) (8 * d), (int) (24 * d), 0);
        marco.addView(campoNombre);
        new Dialogo()
                .setTitle(t(R.string.lz_nombre))
                .setView(marco)
                .setPositiveButton(android.R.string.ok, (di, w) -> {
                    prefs.edit().putString("nombre", campoNombre.getText().toString().trim()).apply();
                    dibujarPanel();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void elegirIdioma() {
        new Dialogo()
                .setTitle(t(R.string.lz_idioma))
                .setItems(idiomasLocales(), (di, cual) -> {
                    prefs.edit().putInt("idioma", cual).apply();
                    actualizarIdioma();
                    mostrarAjustes();
                })
                .show();
    }

    // ---- Datos: copia de seguridad y carpeta del juego ----
    private static final int PEDIR_COPIA = 1, PEDIR_CARPETA = 2, PEDIR_PLAYLISTS = 3, PEDIR_CABEZA = 4, PEDIR_MOD = 5, PEDIR_MOCHILA = 6, PEDIR_JUEGO = 7, PEDIR_PERFIL_XBOX = 8;
    private static boolean volverAAjustes = false;
    private static final String[] CARPETAS_COPIA = {"data/bbt/58410A30", "data/bbt/B13EBABEBABEBABE", "data/bbt/achievements",
            "xuid_progreso"};   // con qué XUID está cifrado el progreso de cada perfil

    // ---- Diálogos con el estilo del lanzador: tarjeta gris con contorno, título en verde, botones como los demás.
    // Imita los métodos de AlertDialog.Builder que usa el lanzador, así cada diálogo solo cambia el "new".
    final class Dialogo {
        private CharSequence titulo, mensaje, textoSi, textoNo, textoNeutro;
        private CharSequence[] opciones;
        private int marcada = -2;   // -2: lista normal (se cierra al elegir); otro: opción única (la marcada)
        private android.content.DialogInterface.OnClickListener alElegir, si, no, neutro;
        private android.content.DialogInterface.OnDismissListener alCerrar;
        private android.content.DialogInterface.OnCancelListener alCancelar;
        private View vista;
        private boolean cancelable = true;

        Dialogo setTitle(CharSequence t) { titulo = t; return this; }
        Dialogo setTitle(int id) { titulo = t(id); return this; }
        Dialogo setMessage(CharSequence m) { mensaje = m; return this; }
        Dialogo setMessage(int id) { mensaje = t(id); return this; }
        Dialogo setView(View v) { vista = v; return this; }
        Dialogo setIcon(int id) { return this; }
        Dialogo setCancelable(boolean c) { cancelable = c; return this; }
        Dialogo setItems(CharSequence[] o, android.content.DialogInterface.OnClickListener a) {
            opciones = o; alElegir = a; marcada = -2; return this;
        }
        Dialogo setSingleChoiceItems(CharSequence[] o, int m, android.content.DialogInterface.OnClickListener a) {
            opciones = o; alElegir = a; marcada = m; return this;
        }
        Dialogo setPositiveButton(CharSequence t, android.content.DialogInterface.OnClickListener a) { textoSi = t; si = a; return this; }
        Dialogo setPositiveButton(int id, android.content.DialogInterface.OnClickListener a) { return setPositiveButton(t(id), a); }
        Dialogo setNegativeButton(CharSequence t, android.content.DialogInterface.OnClickListener a) { textoNo = t; no = a; return this; }
        Dialogo setNegativeButton(int id, android.content.DialogInterface.OnClickListener a) { return setNegativeButton(t(id), a); }
        Dialogo setNeutralButton(CharSequence t, android.content.DialogInterface.OnClickListener a) { textoNeutro = t; neutro = a; return this; }
        Dialogo setNeutralButton(int id, android.content.DialogInterface.OnClickListener a) { return setNeutralButton(t(id), a); }
        Dialogo setOnDismissListener(android.content.DialogInterface.OnDismissListener l) { alCerrar = l; return this; }
        Dialogo setOnCancelListener(android.content.DialogInterface.OnCancelListener l) { alCancelar = l; return this; }

        android.app.AlertDialog show() {
            android.app.AlertDialog dlg = create();
            dlg.show();
            if (dlg.getWindow() != null) dlg.getWindow().setLayout(anchoDialogo(), ViewGroup.LayoutParams.WRAP_CONTENT);
            return dlg;
        }

        private int anchoDialogo() {
            return Math.min((int) (440 * d), (int) (getResources().getDisplayMetrics().widthPixels * 0.92f));
        }

        android.app.AlertDialog create() {
            final android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(MainActivity.this).create();
            final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
            LinearLayout tarjeta = new LinearLayout(MainActivity.this);
            tarjeta.setOrientation(LinearLayout.VERTICAL);
            tarjeta.setBackground(fondoRedondeado(0xFF1E2127, 20, BORDE));
            int p = (int) (18 * d);
            tarjeta.setPadding(p, p, p, (int) (14 * d));
            if (titulo != null) {
                TextView tt = texto(titulo.toString(), bold, 17, VERDE);
                tt.setPadding(0, 0, 0, (int) (10 * d));
                tarjeta.addView(tt);
            }
            LinearLayout cuerpo = new LinearLayout(MainActivity.this);
            cuerpo.setOrientation(LinearLayout.VERTICAL);
            if (mensaje != null) {
                TextView tm = texto(mensaje.toString(), medium, 14, 0xFFE0E3E7);
                tm.setLineSpacing(0, 1.15f);
                cuerpo.addView(tm);
            }
            if (opciones != null) {
                for (int i = 0; i < opciones.length; i++) {
                    final int k = i;
                    final boolean sel = i == marcada;
                    TextView o = texto(opciones[i].toString(), sel ? bold : medium, 15, sel ? VERDE : 0xFFF6F6F6);
                    int q = (int) (12 * d);
                    o.setPadding(q, q, q, q);
                    o.setBackground(fondoRedondeado(sel ? 0x22F2C531 : 0x00000000, 12, sel ? VERDE : 0));
                    o.setFocusable(true);
                    o.setClickable(true);
                    o.setOnClickListener(v -> {
                        if (marcada == -2) dlg.dismiss();
                        if (alElegir != null) alElegir.onClick(dlg, k);
                    });
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
                    lp.topMargin = (int) (2 * d);
                    cuerpo.addView(o, lp);
                }
            }
            if (vista != null) {
                if (vista.getParent() instanceof ViewGroup) ((ViewGroup) vista.getParent()).removeView(vista);
                cuerpo.addView(vista);
            }
            android.widget.ScrollView scroll = new android.widget.ScrollView(MainActivity.this) {
                @Override
                protected void onMeasure(int w, int h) {   // como mucho el 60 % de la pantalla: los botones siempre se ven
                    int max = (int) (getResources().getDisplayMetrics().heightPixels * 0.6f);
                    super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(max, View.MeasureSpec.AT_MOST));
                }
            };
            scroll.addView(cuerpo);
            tarjeta.addView(scroll);
            if (textoSi != null || textoNo != null || textoNeutro != null) {
                LinearLayout botones = new LinearLayout(MainActivity.this);
                botones.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                boton(botones, dlg, textoNeutro, neutro, android.content.DialogInterface.BUTTON_NEUTRAL, false);
                boton(botones, dlg, textoNo, no, android.content.DialogInterface.BUTTON_NEGATIVE, false);
                boton(botones, dlg, textoSi, si, android.content.DialogInterface.BUTTON_POSITIVE, true);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(MATCH, WRAP);
                blp.topMargin = (int) (16 * d);
                tarjeta.addView(botones, blp);
            }
            dlg.setView(tarjeta, 0, 0, 0, 0);
            dlg.setCancelable(cancelable);
            if (alCerrar != null) dlg.setOnDismissListener(alCerrar);
            if (alCancelar != null) dlg.setOnCancelListener(alCancelar);
            dlg.create();   // montar el contenido ya: si no, Android pone su ancho al mostrarlo y luego salta
            android.view.Window w0 = dlg.getWindow();
            if (w0 != null) {   // tamaño y centro antes de mostrarlo: así no aparece descolocado y luego salta
                w0.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
                w0.setGravity(Gravity.CENTER);
                w0.setLayout(anchoDialogo(), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
            dlg.setOnShowListener(x -> {
                android.view.Window w = dlg.getWindow();
                if (w == null) return;
                w.setLayout(anchoDialogo(), ViewGroup.LayoutParams.WRAP_CONTENT);
            });
            return dlg;
        }

        private void boton(LinearLayout fila, final android.app.AlertDialog dlg, CharSequence t,
                           final android.content.DialogInterface.OnClickListener a, final int cual, boolean principal) {
            if (t == null) return;
            TextView b = texto(t.toString(), bold, 14, principal ? OSCURO : 0xFFF6F6F6);
            b.setGravity(Gravity.CENTER);
            b.setBackground(fondoRedondeado(principal ? VERDE : 0x00000000, 999, principal ? 0 : BORDE));
            b.setPadding((int) (18 * d), (int) (9 * d), (int) (18 * d), (int) (9 * d));
            b.setFocusable(true);
            b.setClickable(true);
            b.setOnClickListener(v -> {
                dlg.dismiss();
                if (a != null) a.onClick(dlg, cual);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = (int) (8 * d);
            fila.addView(b, lp);
        }
    }

    /** Aviso corto con el estilo del lanzador: una píldora abajo que se desvanece sola. */
    private void aviso(String msg) {
        // En la capa de la ventana, no en el contenido: el lanzador redibuja su pantalla al reanudarse
        // (por ejemplo al volver de elegir una carpeta) y se llevaría el aviso por delante.
        final View capa = getWindow() != null ? getWindow().getDecorView() : null;
        final ViewGroup raiz = capa instanceof FrameLayout ? (ViewGroup) capa : null;
        if (raiz == null) {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            return;
        }
        final TextView v = texto(msg, medium, 14, 0xFFF6F6F6);
        v.setGravity(Gravity.CENTER);
        v.setBackground(fondoRedondeado(0xF21E2127, 999, VERDE));
        v.setPadding((int) (20 * d), (int) (11 * d), (int) (20 * d), (int) (11 * d));
        v.setMaxWidth((int) (520 * d));
        v.setTranslationZ(24 * d);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = (int) (28 * d);
        v.setAlpha(0f);
        raiz.addView(v, lp);
        v.animate().alpha(1f).setDuration(180);
        v.postDelayed(() -> v.animate().alpha(0f).setDuration(250).withEndAction(() -> raiz.removeView(v)), 3500);
    }

    /** Guarda la partida, el perfil y los logros en Descargas/BBT/bbt_respaldo_<fecha>.zip. */
    private File exportarCopia(boolean avisar) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BBT");
        dir.mkdirs();
        String fecha = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());
        File zip = new File(dir, "bbt_respaldo_" + fecha + ".zip");
        File base = getExternalFilesDir(null);
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))) {
            for (String sub : CARPETAS_COPIA) agregarAlZip(out, new File(base, sub), sub);
        } catch (IOException e) {
            if (avisar) aviso(t(R.string.lz_error));
            return null;
        }
        if (avisar) aviso(t(R.string.lz_copia_hecha, zip.getAbsolutePath()));
        return zip;
    }

    private void agregarAlZip(java.util.zip.ZipOutputStream out, File f, String ruta) throws IOException {
        if (!f.exists()) return;
        if (f.isDirectory()) {
            File[] hijos = f.listFiles();
            if (hijos != null) for (File h : hijos) agregarAlZip(out, h, ruta + "/" + h.getName());
            return;
        }
        out.putNextEntry(new java.util.zip.ZipEntry(ruta));
        try (InputStream in = new java.io.FileInputStream(f)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        out.closeEntry();
    }

    /** Nombre de archivo del perfil en xuid_progreso, igual que lo escribe el juego (bytes no alfanuméricos -> _). */
    static String perfilArchivo(String nombre) {
        StringBuilder sb = new StringBuilder();
        for (byte b : nombre.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            sb.append((c < 128 && Character.isLetterOrDigit(c)) ? c : '_');
        }
        return sb.toString();
    }

    private void confirmarImportar() {
        new Dialogo()
                .setMessage(t(R.string.lz_confirmar_importar))
                .setPositiveButton(android.R.string.ok, (di, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/zip");
                    volverAAjustes = true;
                    startActivityForResult(i, PEDIR_COPIA);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    // ---- BBT_IMPORTAR_XBOX: progreso de un perfil de Xbox 360 (paquete STFS del perfil -> 58410A30.gpd) ----
    // BBT guarda su progreso en los ajustes del título del perfil (63E83FFF y 63E83FFE), cifrado con el XUID offline
    // del perfil (su nombre, p. ej. E00009A452DEAD39). Se copian al perfil del jugador del port y se anota ese XUID en
    // xuid_progreso: el juego lo carga con él y lo migra al XUID de este dispositivo la próxima vez que guarda.
    private void confirmarImportarXbox() {
        new Dialogo()
                .setMessage(t(R.string.lz_xbox_confirmar))
                .setPositiveButton(android.R.string.ok, (di, w) -> {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    volverAAjustes = true;
                    startActivityForResult(i, PEDIR_PERFIL_XBOX);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void importarPerfilXbox(final Uri uri) {
        final File base = getExternalFilesDir(null);
        if (base == null) {
            aviso(t(R.string.lz_error));
            return;
        }
        exportarCopia(false);   // copia de la partida actual en Descargas/BBT, por si acaso
        final String nombreDoc = nombreDocumento(uri);
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_xbox_leyendo));
        new Thread(() -> {
            String error = null, xuid = null;
            int logros = 0;
            try (android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
                 java.io.FileInputStream in = new java.io.FileInputStream(pfd.getFileDescriptor());
                 java.nio.channels.FileChannel canal = in.getChannel()) {
                Stfs paquete;
                try {
                    paquete = new Stfs(canal);
                } catch (IOException e) {
                    throw new IOException(t(R.string.lz_xbox_no_perfil));
                }
                // XUID offline: el nombre del perfil en la cabecera (UTF-16, en 0x411) o, si no, el nombre del archivo.
                java.nio.ByteBuffer cab = java.nio.ByteBuffer.allocate(0x80);
                canal.read(cab, 0x411);
                StringBuilder sb = new StringBuilder();
                for (int k = 0; k + 1 < 0x80; k += 2) {
                    char ch = cab.getChar(k);
                    if (ch == 0) break;
                    sb.append(ch);
                }
                xuid = sb.toString().trim().toUpperCase(java.util.Locale.ROOT);
                if (!xuid.matches("[0-9A-F]{16}") && nombreDoc != null)
                    xuid = nombreDoc.trim().toUpperCase(java.util.Locale.ROOT);
                if (!xuid.matches("[0-9A-F]{16}")) throw new IOException(t(R.string.lz_xbox_sin_xuid));
                byte[] gpdDatos = paquete.leerArchivo(String.format("%08X.gpd", TITULO_BBT));
                if (gpdDatos == null) throw new IOException(t(R.string.lz_xbox_sin_bbt));
                Gpd gpd = new Gpd(gpdDatos);
                byte[] progreso = gpd.ajusteBinario(0x63E83FFF), progreso2 = gpd.ajusteBinario(0x63E83FFE);
                if (progreso == null) throw new IOException(t(R.string.lz_xbox_sin_bbt));
                for (Gpd.Logro l : gpd.logros()) if (l.conseguido()) logros++;
                // Al perfil del jugador del port (la carpeta lleva su nombre, como la escribe el juego).
                String jugador = nombreJugador();
                File dir = new File(base, "data/bbt/58410A30/profile/" + jugador);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException(t(R.string.lz_error));
                escribirArchivo(new File(dir, "63E83FFF"), progreso);
                if (progreso2 != null) escribirArchivo(new File(dir, "63E83FFE"), progreso2);
                else new File(dir, "63E83FFE").delete();
                File fx = new File(new File(base, "xuid_progreso"), perfilArchivo(jugador) + ".txt");
                File px = fx.getParentFile();
                if (px != null) px.mkdirs();
                escribirArchivo(fx, (xuid + "\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                // Logros conseguidos en la consola, sumados a los que ya tenga el jugador en el port.
                importarLogros(base, jugador, gpd.logros());
            } catch (Exception | OutOfMemoryError e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
                android.util.Log.e("BBT", "Importar perfil de Xbox", e);
            }
            final String err = error, x = xuid;
            final int nLogros = logros;
            runOnUiThread(() -> {
                carga.dismiss();
                new Dialogo().setTitle(t(R.string.lz_xbox_importar))
                        .setMessage(err != null ? t(R.string.lz_juego_error, err) : t(R.string.lz_xbox_listo, x, nLogros))
                        .setPositiveButton(android.R.string.ok, null).show();
            });
        }, "BBT importar perfil").start();
    }

    /** BBT_LOGROS_XBOX: suma los logros conseguidos en la consola al archivo de logros del jugador, con el formato del
     *  runtime (achievements/<nombre>/58410A30.toml: "[unlocked.<id>]" y "filetime = <FILETIME>"). Conserva los que ya
     *  tenga y, si un logro está en los dos, se queda con la fecha más antigua. Devuelve cuántos logros nuevos añadió. */
    private static int importarLogros(File base, String jugador, java.util.List<Gpd.Logro> consola) throws IOException {
        // Carpeta como la escribe el runtime (bbt_logros_por_jugador.inc): letras y cifras ASCII, espacio, - y _.
        StringBuilder carpeta = new StringBuilder();
        for (byte b : jugador.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            carpeta.append((c < 128 && (Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_')) ? c : '_');
        }
        File f = new File(base, "data/bbt/achievements/" + carpeta + "/58410A30.toml");
        java.util.TreeMap<Integer, Long> desbloqueados = new java.util.TreeMap<>();
        // BBT_LOGROS_REEMPLAZAR: como el progreso, los logros se reemplazan por los de la consola (false = sumarlos).
        final boolean reemplazar = true;
        if (!reemplazar && f.isFile()) {
            java.util.regex.Pattern seccion = java.util.regex.Pattern.compile("^\\[unlocked\\.(\\d+)\\]$");
            Integer id = null;
            for (String linea : java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                linea = linea.trim();
                java.util.regex.Matcher m = seccion.matcher(linea);
                if (m.matches()) {
                    id = Integer.valueOf(m.group(1));
                    desbloqueados.put(id, 0L);
                } else if (id != null && linea.startsWith("filetime") && linea.contains("=")) {
                    try {
                        desbloqueados.put(id, Long.parseLong(linea.substring(linea.indexOf('=') + 1).trim()));
                    } catch (NumberFormatException ignorada) {
                        // Se queda con la fecha de hoy.
                    }
                }
            }
        }
        final long ahora = System.currentTimeMillis() * 10000L + 116444736000000000L;   // FILETIME
        int nuevos = 0;
        for (Gpd.Logro l : consola) {
            if (!l.conseguido() || l.id <= 0) continue;
            long fecha = l.fecha > 0 ? l.fecha : ahora;
            Long previa = desbloqueados.get(l.id);
            if (previa == null) {
                desbloqueados.put(l.id, fecha);
                nuevos++;
            } else if (previa == 0 || fecha < previa) {
                desbloqueados.put(l.id, fecha);
            }
        }
        StringBuilder sb = new StringBuilder("# Achievement unlock state - managed by ReXGlue runtime\n\n");
        for (java.util.Map.Entry<Integer, Long> e : desbloqueados.entrySet())
            sb.append("[unlocked.").append(e.getKey()).append("]\nfiletime = ")
                    .append(e.getValue() != 0 ? e.getValue() : ahora).append("\n\n");
        File dir = f.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("no se pudo crear " + dir);
        escribirArchivo(f, sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return nuevos;
    }

    private static void escribirArchivo(File f, byte[] datos) throws IOException {
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { o.write(datos); }
    }

    /** Sustituye la partida por la de una copia (antes guarda una copia de la actual). */
    private void importarCopia(Uri uri) {
        exportarCopia(false);
        File base = getExternalFilesDir(null);
        int archivos = 0;
        java.util.Set<String> perfiles = new java.util.HashSet<>(), conXuid = new java.util.HashSet<>();
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(getContentResolver().openInputStream(uri))) {
            java.util.zip.ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = in.getNextEntry()) != null) {
                String nombre = e.getName();
                if (e.isDirectory() || nombre.contains("..")
                        || !(nombre.startsWith("data/bbt/") || nombre.startsWith("xuid_progreso/"))) continue;
                java.util.regex.Matcher mp = java.util.regex.Pattern.compile("^data/bbt/58410A30/profile/([^/]+)/").matcher(nombre);
                if (mp.find()) perfiles.add(mp.group(1));
                if (nombre.startsWith("xuid_progreso/")) conXuid.add(nombre.substring("xuid_progreso/".length()));
                File f = new File(base, nombre);
                File padre = f.getParentFile();
                if (padre != null) padre.mkdirs();
                try (java.io.OutputStream out = new java.io.FileOutputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                archivos++;
            }
        } catch (Exception ex) {
            archivos = 0;
        }
        // Copias sin xuid_progreso (anteriores al ID de jugador propio): su progreso está cifrado con el XUID de
        // siempre. Al anotarlo, el juego lo migra solo al ID de este dispositivo la próxima vez que guarde.
        if (archivos > 0) for (String perfil : perfiles) {
            String archivo = perfilArchivo(perfil) + ".txt";
            if (conXuid.contains(archivo)) continue;
            File fx = new File(new File(base, "xuid_progreso"), archivo);
            File px = fx.getParentFile();
            if (px != null) px.mkdirs();
            try (java.io.FileWriter w = new java.io.FileWriter(fx)) { w.write("B13EBABEBABEBABE\n"); } catch (IOException ignorada) { }
        }
        aviso(t(archivos > 0 ? R.string.lz_copia_importada : R.string.lz_error));
    }

    // ---- Playlists del editor de niveles (la lógica de archivos está en Playlists) ----
    private File raizPlaylists() {
        return new File(getExternalFilesDir(null), Playlists.RAIZ);
    }

    /** Lista de playlists para exportar: "Todas" y cada una con su número de niveles. */
    private void elegirPlaylistsExportar() {
        final java.util.List<Playlists.Playlist> lista = Playlists.listar(raizPlaylists());
        if (lista.isEmpty()) {
            aviso(t(R.string.lz_playlists_ninguna));
            return;
        }
        String[] opciones = new String[lista.size() + 1];
        opciones[0] = t(R.string.lz_playlists_todas, lista.size());
        for (int i = 0; i < lista.size(); i++)
            opciones[i + 1] = t(R.string.lz_playlists_item, lista.get(i).nombre, lista.get(i).niveles);
        new Dialogo()
                .setTitle(t(R.string.lz_playlists_exportar))
                .setItems(opciones, (di, cual) -> exportarPlaylists(
                        cual == 0 ? lista : java.util.Collections.singletonList(lista.get(cual - 1))))
                .show();
    }

    /** Guarda las playlists en Descargas/BBT/playlists/<nombre>_<fecha>.zip. */
    private void exportarPlaylists(java.util.List<Playlists.Playlist> cuales) {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BBT/playlists");
        dir.mkdirs();
        String fecha = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());
        String base = cuales.size() == 1 ? Playlists.nombreArchivo(cuales.get(0).nombre) : "playlists";
        File zip = new File(dir, base + "_" + fecha + ".zip");
        int hechas;
        try {
            hechas = Playlists.exportar(raizPlaylists(), cuales, new java.io.FileOutputStream(zip));
        } catch (IOException e) {
            hechas = 0;
        }
        if (hechas == 0) {
            zip.delete();
            aviso(t(R.string.lz_error));
            return;
        }
        aviso(t(R.string.lz_playlists_exportadas, zip.getAbsolutePath()));
    }

    private void elegirPlaylistsImportar() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"application/zip", "application/x-zip-compressed"});
        volverAAjustes = true;
        startActivityForResult(i, PEDIR_PLAYLISTS);
    }

    /** Añade las playlists del zip sin sustituir ninguna (si el nombre ya existe, "Nombre 2"). */
    private void importarPlaylists(Uri uri) {
        Playlists.Resultado r;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            r = Playlists.importar(in, nombreDocumento(uri), raizPlaylists());
        } catch (Exception e) {
            aviso(t(R.string.lz_error));
            return;
        }
        if (r.importadas.isEmpty() && r.omitidas.isEmpty()) {
            aviso(t(R.string.lz_playlists_no_validas));
            return;
        }
        StringBuilder msg = new StringBuilder();
        if (!r.importadas.isEmpty()) msg.append(t(R.string.lz_playlists_importadas, String.join(", ", r.importadas)));
        if (!r.omitidas.isEmpty()) {
            if (msg.length() > 0) msg.append('\n');
            msg.append(t(R.string.lz_playlists_omitidas, String.join(", ", r.omitidas)));
        }
        aviso(msg.toString());
    }

    // ---- Generar playlists para el editor (la lógica está en Generador) ----
    private static volatile boolean generando = false;

    private void elegirGenerar() {
        final Generador.Modo[] modos = {Generador.Modo.REMIX, Generador.Modo.PIEZAS_FACIL, Generador.Modo.PIEZAS_NORMAL,
                Generador.Modo.PIEZAS_DIFICIL, Generador.Modo.ALEATORIA};
        String[] opciones = {t(R.string.lz_gen_remix), t(R.string.lz_gen_piezas_facil), t(R.string.lz_gen_piezas_normal),
                t(R.string.lz_gen_piezas_dificil), t(R.string.lz_gen_aleatoria)};
        new Dialogo()
                .setTitle(t(R.string.lz_gen))
                .setItems(opciones, (di, cual) -> generarPlaylist(modos[cual]))
                .show();
    }

    /**
     * Genera e instala la playlist en otro hilo (lee los niveles de la carpeta del juego). Mientras tanto, un diálogo
     * de carga que no se puede cerrar tapa el lanzador, para no abrir el juego antes de que la playlist exista.
     */
    private void generarPlaylist(Generador.Modo modo) {
        if (generando) return;
        generando = true;
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_gen_creando));
        final File juego = gameDir(this), raiz = raizPlaylists();
        final long semilla = 1 + new java.util.Random().nextInt(99999);
        new Thread(() -> {
            String nombre;
            try {
                nombre = Generador.generarEInstalar(modo, juego, raiz, semilla);
            } catch (Exception | OutOfMemoryError e) {
                nombre = null;
            }
            final String n = nombre;
            generando = false;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && carga.isShowing()) carga.dismiss();
                aviso(n != null ? t(R.string.lz_gen_hecha, n) : t(R.string.lz_gen_error));
            });
        }, "generar").start();
    }

    /** Diálogo de espera: rueda de carga y un texto; no se cierra con atrás ni tocando fuera. */
    private android.app.AlertDialog dialogoCarga(String mensaje) {
        LinearLayout caja = new LinearLayout(this);
        caja.setGravity(Gravity.CENTER_VERTICAL);
        int p = (int) (20 * d);
        caja.setPadding(p, p, p, p);
        android.widget.ProgressBar rueda = new android.widget.ProgressBar(this);
        rueda.setIndeterminate(true);
        rueda.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(VERDE));
        caja.addView(rueda, new LinearLayout.LayoutParams((int) (40 * d), (int) (40 * d)));
        TextView txt = texto(mensaje, medium, 15, 0xFFF6F6F6);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = (int) (16 * d);
        caja.addView(txt, lp);
        android.app.AlertDialog dlg = new Dialogo()
                .setView(caja)
                .setCancelable(false)
                .create();
        dlg.setCanceledOnTouchOutside(false);
        dlg.show();
        return dlg;
    }

    /** Nombre del archivo elegido (da nombre a una playlist suelta, sin cabecera). */
    private String nombreDocumento(Uri uri) {
        try (android.database.Cursor c = getContentResolver().query(uri,
                new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getString(0);
        } catch (Exception e) {
            // Sin nombre: se usa el genérico.
        }
        return "Playlist.zip";
    }

    // ---- Cabezas personalizadas (la lógica de archivos está en Cabezas) ----
    private static boolean volverACabezas = false;
    private static String cabezaPendiente = null;   // hash de la ranura que espera una imagen
    private static int cabezaAncho, cabezaAlto;

    /** Cabezas del juego (de LittleGuyAnims.baf) por grupo; las cambiadas, con borde verde. */
    // ---- Mods por capas (Mods.java): lista, activar, ordenar, instalar desde .zip y borrar ----
    // El runtime aplica los mods activos al iniciar el juego (files/mods_activos.txt, que escribe Mods.guardar).
    private void mostrarMods() {
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        final int alto = Math.min(dm.widthPixels, dm.heightPixels);
        final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
        FrameLayout raiz = fondoLanzador();

        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        TextView volver = texto("←", bold, 16, 0xFFF6F6F6);
        volver.setGravity(Gravity.CENTER);
        volver.setBackground(fondoRedondeado(0x00000000, 999, BORDE));
        volver.setFocusable(true);
        volver.setOnClickListener(v -> mostrarInicio());
        barra.addView(volver, new LinearLayout.LayoutParams((int) (34 * d), (int) (34 * d)));
        TextView titulo = texto(t(R.string.lz_mods), bold, 20, 0xFFF6F6F6);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = (int) (12 * d);
        barra.addView(titulo, tlp);
        TextView instalarZip = pildora(t(R.string.lz_mods_instalar), v -> elegirModZip());
        instalarZip.setBackground(fondoRedondeado(VERDE, 999, 0));   // verde, como Jugar, para que destaque
        instalarZip.setTextColor(OSCURO);
        barra.addView(instalarZip);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams((int) (ancho * 0.94f), WRAP, Gravity.TOP | Gravity.START);
        blp.leftMargin = (int) (ancho * 0.03f);
        blp.topMargin = (int) (alto * 0.05f);
        raiz.addView(barra, blp);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (14 * d));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(fondoRedondeado(PANEL, 18, BORDE));
        scroll.addView(panel);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams((int) (ancho * 0.94f), (int) (alto * 0.76f),
                Gravity.TOP | Gravity.START);
        plp.leftMargin = (int) (ancho * 0.03f);
        plp.topMargin = (int) (alto * 0.19f);
        raiz.addView(scroll, plp);

        TextView ayuda = texto(t(R.string.lz_mods_ayuda), medium, 12, 0xFF8A9098);
        ayuda.setPadding(0, (int) (6 * d), 0, (int) (6 * d));
        panel.addView(ayuda);

        final File base = getExternalFilesDir(null);
        final java.util.List<Mods.Mod> lista = Mods.listar(base);
        // Los del lanzador van al final (menos prioridad que los instalados) y no se mueven.
        java.util.List<Mods.Mod> propios = new java.util.ArrayList<>(), delLanzador = new java.util.ArrayList<>();
        for (Mods.Mod x : lista) (Mods.delLanzador(x) ? delLanzador : propios).add(x);
        final int usuarios = propios.size();
        propios.addAll(delLanzador);
        if (!propios.equals(lista)) {
            lista.clear();
            lista.addAll(propios);
            try { Mods.guardar(base, lista); } catch (Exception ignorada) { }
        }
        if (lista.isEmpty()) {
            TextView vacio = texto(t(R.string.lz_mods_vacio), medium, 13, 0xFFB0B4BA);
            vacio.setPadding(0, (int) (12 * d), 0, 0);
            panel.addView(vacio);
        }
        for (int i = 0; i < lista.size(); i++) {
            final int pos = i;
            final Mods.Mod m = lista.get(i);
            StringBuilder sub = new StringBuilder();
            if (!m.autor.isEmpty()) sub.append(t(R.string.lz_mods_de, m.autor));
            if (!m.descripcion.isEmpty()) {
                if (sub.length() > 0) sub.append(" · ");
                sub.append(m.descripcion);
            }
            if (m.conflictos > 0) {
                if (sub.length() > 0) sub.append('\n');
                sub.append(t(R.string.lz_mods_conflicto, m.conflictos));
            }
            final boolean delLanzadorMod = Mods.delLanzador(m);
            LinearLayout controles = new LinearLayout(this);
            controles.setGravity(Gravity.CENTER_VERTICAL);
            if (delLanzadorMod) {
                controles.addView(conMargen(pildora(t(m.activo ? R.string.lz_mods_lanzador_on : R.string.lz_mods_lanzador_off), null)));
            } else {
            if (pos > 0) controles.addView(conMargen(pildora("↑", v -> moverMod(lista, pos, -1))));
            if (pos < usuarios - 1) controles.addView(conMargen(pildora("↓", v -> moverMod(lista, pos, 1))));
            if (ajustesDeclarados(m) != null) controles.addView(conMargen(pildora("⚙", v -> ajustesMod(m))));
            controles.addView(conMargen(pildora("✕", v -> confirmarBorrarMod(m))));
            Switch sw = new Switch(this);
            int[][] estados = {{android.R.attr.state_checked}, {}};
            sw.setThumbTintList(new android.content.res.ColorStateList(estados, new int[] {VERDE, 0xFFB0B4BA}));
            sw.setTrackTintList(new android.content.res.ColorStateList(estados, new int[] {0x80F2C531, 0xFF3A3F47}));
            sw.setChecked(m.activo);
            sw.setOnCheckedChangeListener((b, activo) -> {
                m.activo = activo;
                guardarMods(lista);
            });
            controles.addView(conMargen(sw));
            }
            if (delLanzadorMod) {
                if (sub.length() > 0) sub.append('\n');
                sub.append(t(R.string.lz_mods_lanzador_sub));
            }
            String nombre = m.nombre + (m.version.isEmpty() ? "" : "  v" + m.version);
            View f = fila(nombre, sub.length() > 0 ? sub.toString() : null, controles);
            if (delLanzadorMod) f.setAlpha(0.55f);
            android.graphics.Bitmap portada = m.portada != null ? miniatura(m.portada, (int) (48 * d)) : null;
            if (portada == null) {
                panel.addView(f);
            } else {
                LinearLayout h = new LinearLayout(this);
                h.setGravity(Gravity.CENTER_VERTICAL);
                android.widget.ImageView iv = new android.widget.ImageView(this);
                iv.setImageBitmap(portada);
                if (delLanzadorMod) iv.setAlpha(0.55f);
                iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams((int) (44 * d), (int) (44 * d));
                ilp.rightMargin = (int) (12 * d);
                h.addView(iv, ilp);
                h.addView(f, new LinearLayout.LayoutParams(0, WRAP, 1f));
                panel.addView(h);
            }
        }
        mostrarConFundido(raiz);
    }

    // ---- BBT_LUA2: ajustes de los mods. mod.json declara "ajustes": [{"clave", "nombre", "tipo", "defecto", ...}]
    // (tipos: "interruptor", "numero" con "min" y "max", "opciones" con "opciones": [...]). Los valores elegidos se
    // guardan en files/mods_ajustes/<carpeta>.txt ("clave=valor") y el script los lee con bbt.ajuste(clave, defecto).
    private static org.json.JSONArray ajustesDeclarados(Mods.Mod m) {
        try {
            File f = new File(m.dir, "mod.json");
            String json = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            org.json.JSONArray a = new org.json.JSONObject(json).optJSONArray("ajustes");
            return a != null && a.length() > 0 ? a : null;
        } catch (Exception e) {
            return null;
        }
    }

    private File archivoAjustesMod(Mods.Mod m) {
        return new File(new File(getExternalFilesDir(null), "mods_ajustes"), m.carpeta + ".txt");
    }

    private java.util.Map<String, String> leerAjustesMod(Mods.Mod m) {
        java.util.Map<String, String> v = new java.util.LinkedHashMap<>();
        File f = archivoAjustesMod(m);
        if (!f.isFile()) return v;
        try {
            for (String l : java.nio.file.Files.readAllLines(f.toPath(), java.nio.charset.StandardCharsets.UTF_8)) {
                int i = l.indexOf('=');
                if (i > 0 && !l.startsWith("#")) v.put(l.substring(0, i).trim(), l.substring(i + 1).trim());
            }
        } catch (IOException ignorada) {
            // Sin valores guardados: los de por defecto.
        }
        return v;
    }

    private void ajustesMod(Mods.Mod m) {
        final org.json.JSONArray decl = ajustesDeclarados(m);
        if (decl == null) return;
        final java.util.Map<String, String> guardados = leerAjustesMod(m);
        final java.util.Map<String, java.util.function.Supplier<String>> lectores = new java.util.LinkedHashMap<>();
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        TextView nota = texto(t(R.string.lz_mods_ajustes_nota), medium, 12, 0xFF8A9098);
        nota.setPadding(0, 0, 0, (int) (6 * d));
        caja.addView(nota);
        int[][] estados = {{android.R.attr.state_checked}, {}};
        for (int i = 0; i < decl.length(); i++) {
            org.json.JSONObject o = decl.optJSONObject(i);
            if (o == null) continue;
            final String clave = o.optString("clave", "");
            if (clave.isEmpty() || clave.contains("=")) continue;
            final String nombre = o.optString("nombre", clave), desc = o.optString("descripcion", "");
            final String tipo = o.optString("tipo", "interruptor");
            final String actual = guardados.containsKey(clave) ? guardados.get(clave) : o.optString("defecto", "");
            if (tipo.equals("numero")) {
                final int min = o.optInt("min", 0), max = Math.max(o.optInt("max", 100), o.optInt("min", 0));
                int valor;
                try { valor = Integer.parseInt(actual); } catch (NumberFormatException e) { valor = min; }
                valor = Math.max(min, Math.min(max, valor));
                final TextView etiqueta = texto(String.valueOf(valor), bold, 14, VERDE);
                caja.addView(fila(nombre, desc.isEmpty() ? null : desc, etiqueta));
                final android.widget.SeekBar barra = new android.widget.SeekBar(this);
                barra.setMax(max - min);
                barra.setProgress(valor - min);
                barra.setProgressTintList(android.content.res.ColorStateList.valueOf(VERDE));
                barra.setThumbTintList(android.content.res.ColorStateList.valueOf(VERDE));
                barra.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(android.widget.SeekBar s, int p, boolean u) { etiqueta.setText(String.valueOf(min + p)); }
                    @Override public void onStartTrackingTouch(android.widget.SeekBar s) { }
                    @Override public void onStopTrackingTouch(android.widget.SeekBar s) { }
                });
                caja.addView(barra);
                lectores.put(clave, () -> String.valueOf(min + barra.getProgress()));
            } else if (tipo.equals("opciones")) {
                final org.json.JSONArray op = o.optJSONArray("opciones");
                if (op == null || op.length() == 0) continue;
                final String[] valores = new String[op.length()];
                int sel = 0;
                for (int k = 0; k < valores.length; k++) {
                    valores[k] = op.optString(k);
                    if (valores[k].equals(actual)) sel = k;
                }
                final int[] elegido = {sel};
                final TextView p = pildora(valores[sel], null);
                p.setOnClickListener(v -> {
                    elegido[0] = (elegido[0] + 1) % valores.length;
                    p.setText(valores[elegido[0]]);
                });
                caja.addView(fila(nombre, desc.isEmpty() ? null : desc, p));
                lectores.put(clave, () -> valores[elegido[0]]);
            } else {   // interruptor
                final Switch sw = new Switch(this);
                sw.setThumbTintList(new android.content.res.ColorStateList(estados, new int[] {VERDE, 0xFFB0B4BA}));
                sw.setTrackTintList(new android.content.res.ColorStateList(estados, new int[] {0x80F2C531, 0xFF3A3F47}));
                sw.setChecked(actual.equals("true") || actual.equals("1"));
                caja.addView(fila(nombre, desc.isEmpty() ? null : desc, sw));
                lectores.put(clave, () -> sw.isChecked() ? "true" : "false");
            }
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(caja);
        new Dialogo()
                .setTitle(m.nombre)
                .setView(scroll)
                .setPositiveButton(t(R.string.lz_mods_guardar), (di, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (java.util.Map.Entry<String, java.util.function.Supplier<String>> e : lectores.entrySet())
                        sb.append(e.getKey()).append('=').append(e.getValue().get().replace('\n', ' ')).append('\n');
                    try {
                        File f = archivoAjustesMod(m);
                        File dir = f.getParentFile();
                        if (dir != null) dir.mkdirs();
                        escribirArchivo(f, sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        aviso(t(R.string.lz_mods_ajustes_guardados));
                    } catch (IOException e) {
                        aviso(t(R.string.lz_error));
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private View conMargen(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = (int) (6 * d);
        v.setLayoutParams(lp);
        return v;
    }

    private static android.graphics.Bitmap miniatura(File png, int lado) {
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeFile(png.getPath(), o);
        if (o.outWidth <= 0 || o.outHeight <= 0) return null;
        int escala = 1;
        while (o.outWidth / (escala * 2) >= lado && o.outHeight / (escala * 2) >= lado) escala *= 2;
        android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
        o2.inSampleSize = escala;
        return android.graphics.BitmapFactory.decodeFile(png.getPath(), o2);
    }

    private void guardarMods(java.util.List<Mods.Mod> lista) {
        try {
            Mods.guardar(getExternalFilesDir(null), lista);
        } catch (Exception e) {
            aviso(e.getMessage() != null ? e.getMessage() : e.toString());
        }
        getWindow().getDecorView().post(this::mostrarMods);
    }

    private void moverMod(java.util.List<Mods.Mod> lista, int pos, int paso) {
        int otro = pos + paso;
        if (otro < 0 || otro >= lista.size()) return;
        java.util.Collections.swap(lista, pos, otro);
        guardarMods(lista);
    }

    private void confirmarBorrarMod(Mods.Mod m) {
        new Dialogo()
                .setMessage(t(R.string.lz_mods_borrar_q, m.nombre))
                .setPositiveButton(t(R.string.lz_mods_borrar), (di, b) -> {
                    try {
                        Mods.borrar(getExternalFilesDir(null), m.carpeta);
                        archivoAjustesMod(m).delete();
                    } catch (Exception e) {
                        aviso(e.getMessage() != null ? e.getMessage() : e.toString());
                    }
                    mostrarMods();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void elegirModZip() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[] {"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        startActivityForResult(i, PEDIR_MOD);
    }

    private void instalarMod(final Uri uri) {
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_mods_instalando));
        final File base = getExternalFilesDir(null);
        new Thread(() -> {
            String nombreZip = "mod.zip";
            try (android.database.Cursor c = getContentResolver().query(uri,
                    new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) nombreZip = c.getString(0);
            } catch (Exception ignorada) {
            }
            String mensaje;
            try (java.io.InputStream entrada = getContentResolver().openInputStream(uri)) {
                if (entrada == null) throw new java.io.IOException("sin datos");
                String carpeta = Mods.instalar(entrada, nombreZip, base);
                String nombre = carpeta;
                for (Mods.Mod m : Mods.listar(base)) if (m.carpeta.equals(carpeta)) nombre = m.nombre;
                mensaje = t(R.string.lz_mods_instalado, nombre);
            } catch (Mods.ErrorMod e) {
                mensaje = t("sin_ficha".equals(e.motivo) ? R.string.lz_mods_error_ficha : R.string.lz_mods_error_zip);
            } catch (Exception | OutOfMemoryError e) {
                mensaje = t(R.string.lz_mods_error_zip);
            }
            final String m = mensaje;
            runOnUiThread(() -> {
                carga.dismiss();
                aviso(m);
                mostrarMods();
            });
        }).start();
    }

    // ---- Comprobación de la copia del juego (Copia.java) ----
    // Se hace mientras el botón Jugar dice "Cargando": si faltan archivos, el botón lo dice y al pulsarlo sale el aviso.
    private volatile Copia.Resultado copiaResultado;

    // La copia se comprueba una vez por arranque; al volver de Ajustes ya no hace falta (salvo si cambió la carpeta).
    private boolean copiaVigente = false;

    private void comprobarCopiaEnSegundoPlano() {
        if (copiaVigente) return;
        copiaVigente = true;
        copiaResultado = null;
        final File juego = gameDir(this);
        new Thread(() -> copiaResultado = comprobarCopia(juego)).start();
    }

    private Copia.Resultado comprobarCopia(File juego) {
        try (java.io.InputStream in = getAssets().open(Copia.ASSET)) {
            return Copia.comprobar(in, juego);
        } catch (Exception | OutOfMemoryError e) {
            return Copia.Resultado.sinLista();
        }
    }

    private void pulsarJugar() {
        Copia.Resultado r = copiaResultado;
        if (r != null && !r.faltan.isEmpty()) informeCopia(r, true);
        else iniciarJuego();
    }

    private void comprobarCopiaAhora() {
        final android.app.AlertDialog carga = dialogoCarga(t(R.string.lz_copia_comprobando));
        final File juego = gameDir(this);
        new Thread(() -> {
            final Copia.Resultado r = comprobarCopia(juego);
            runOnUiThread(() -> {
                carga.dismiss();
                informeCopia(r, false);
            });
        }).start();
    }

    private void informeCopia(Copia.Resultado r, boolean alJugar) {
        StringBuilder sb = new StringBuilder();
        if (r.error) sb.append(t(R.string.lz_copia_error));
        else if (r.faltan.isEmpty() && r.distintos.isEmpty()) sb.append(t(R.string.lz_copia_ok, r.total));
        if (!r.faltan.isEmpty()) {
            sb.append(t(R.string.lz_copia_faltan, r.faltan.size()));
            listaCorta(sb, r.faltan, 8);
        }
        if (!r.distintos.isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(t(R.string.lz_copia_distintos, r.distintos.size()));
            listaCorta(sb, r.distintos, 5);
        }
        Dialogo b = new Dialogo()
                .setTitle(t(R.string.lz_copia))
                .setMessage(sb.toString());
        if (alJugar) {
            b.setPositiveButton(t(R.string.lz_copia_jugar_igual), (di, w) -> iniciarJuego());
            b.setNegativeButton(android.R.string.cancel, null);
        } else {
            b.setPositiveButton(android.R.string.ok, null);
        }
        b.show();
    }

    private static void listaCorta(StringBuilder sb, java.util.List<String> l, int max) {
        for (int i = 0; i < l.size() && i < max; i++) sb.append("\n• ").append(l.get(i));
        if (l.size() > max) sb.append("\n• …");
    }

    private void mostrarCabezas() {
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        final int ancho = Math.max(dm.widthPixels, dm.heightPixels);
        final int alto = Math.min(dm.widthPixels, dm.heightPixels);
        final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
        FrameLayout raiz = fondoLanzador();

        LinearLayout barra = new LinearLayout(this);
        barra.setGravity(Gravity.CENTER_VERTICAL);
        TextView volver = texto("←", bold, 16, 0xFFF6F6F6);
        volver.setGravity(Gravity.CENTER);
        volver.setBackground(fondoRedondeado(0x00000000, 999, BORDE));
        volver.setFocusable(true);
        volver.setOnClickListener(v -> mostrarAjustes());
        barra.addView(volver, new LinearLayout.LayoutParams((int) (34 * d), (int) (34 * d)));
        TextView titulo = texto(t(R.string.lz_cabezas), bold, 20, 0xFFF6F6F6);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        tlp.leftMargin = (int) (12 * d);
        barra.addView(titulo, tlp);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams((int) (ancho * 0.94f), WRAP, Gravity.TOP | Gravity.START);
        blp.leftMargin = (int) (ancho * 0.03f);
        blp.topMargin = (int) (alto * 0.05f);
        raiz.addView(barra, blp);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding((int) (18 * d), (int) (10 * d), (int) (18 * d), (int) (14 * d));
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(fondoRedondeado(PANEL, 18, BORDE));
        scroll.addView(panel);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams((int) (ancho * 0.94f), (int) (alto * 0.76f),
                Gravity.TOP | Gravity.START);
        plp.leftMargin = (int) (ancho * 0.03f);
        plp.topMargin = (int) (alto * 0.19f);
        raiz.addView(scroll, plp);

        TextView ayuda = texto(t(R.string.lz_cab_ayuda), medium, 12, 0xFF8A9098);
        ayuda.setPadding(0, (int) (6 * d), 0, 0);
        panel.addView(ayuda);
        TextView estado = texto(t(R.string.lz_cab_cargando), medium, 13, 0xFFB0B4BA);
        estado.setPadding(0, (int) (12 * d), 0, 0);
        panel.addView(estado);
        mostrarConFundido(raiz);

        // El catálogo se lee del .baf del juego (unos 18 MB descomprimidos): en otro hilo, y una vez por sesión.
        final File base = getExternalFilesDir(null);
        final int anchoPanel = (int) (ancho * 0.94f) - (int) (36 * d);
        new Thread(() -> {
            java.util.List<Cabezas.Cabeza> lista = null;
            try {
                if (catalogoCabezas == null)
                    catalogoCabezas = Cabezas.leer(new File(gameDir(this), Cabezas.ARCHIVO), base);
                lista = catalogoCabezas;
                for (Cabezas.Cabeza c : lista) c.reemplazo = Cabezas.reemplazo(base, c.hash);
            } catch (Exception | OutOfMemoryError e) {
                lista = null;
            }
            final java.util.List<Cabezas.Cabeza> l = lista;
            runOnUiThread(() -> {
                ViewGroup contenido = findViewById(android.R.id.content);
                if (contenido == null || contenido.getChildAt(0) != raiz) return;   // ya se salió de esta pantalla
                if (l == null || l.isEmpty()) {
                    estado.setText(t(R.string.lz_cab_sin_juego));
                    return;
                }
                panel.removeView(estado);
                dibujarCabezas(panel, l, anchoPanel);
            });
        }, "cabezas").start();
    }

    private static java.util.List<Cabezas.Cabeza> catalogoCabezas;

    /** Una sección por grupo (formas, caras de cada forma, especiales) con sus miniaturas. */
    private void dibujarCabezas(LinearLayout panel, java.util.List<Cabezas.Cabeza> lista, int anchoPanel) {
        final int[] titulos = {R.string.lz_cab_formas, R.string.lz_cab_circulo, R.string.lz_cab_triangulo,
                R.string.lz_cab_cuadrado, R.string.lz_cab_cilindro, R.string.lz_cab_especiales};
        final int lado = (int) (64 * d), hueco = (int) (8 * d);
        final int columnas = Math.max(1, anchoPanel / (lado + hueco));
        for (int g = 0; g < Cabezas.GRUPOS; g++) {
            java.util.List<Cabezas.Cabeza> grupo = new java.util.ArrayList<>();
            for (Cabezas.Cabeza c : lista) if (c.grupo == g) grupo.add(c);
            if (grupo.isEmpty()) continue;
            TextView tit = texto(t(titulos[g]), bold, 15, 0xFFF6F6F6);
            tit.setPadding(0, (int) (16 * d), 0, 0);
            panel.addView(tit);
            LinearLayout filaImagenes = null;
            for (int i = 0; i < grupo.size(); i++) {
                if (i % columnas == 0) {
                    filaImagenes = new LinearLayout(this);
                    filaImagenes.setPadding(0, hueco, 0, 0);
                    panel.addView(filaImagenes);
                }
                final Cabezas.Cabeza c = grupo.get(i);
                ImageView img = new ImageView(this);
                android.graphics.Bitmap bm = null;
                if (c.reemplazo != null) bm = BitmapFactory.decodeFile(c.reemplazo.getAbsolutePath());
                if (bm == null)
                    bm = android.graphics.Bitmap.createBitmap(c.argb, c.ancho, c.alto, android.graphics.Bitmap.Config.ARGB_8888);
                android.graphics.drawable.BitmapDrawable bd = new android.graphics.drawable.BitmapDrawable(getResources(), bm);
                bd.setFilterBitmap(false);   // píxeles nítidos al ampliar
                img.setImageDrawable(bd);
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                int p = (int) (4 * d);
                img.setPadding(p, p, p, p);
                img.setBackground(fondoRedondeado(0xFF2A2F36, 10, c.reemplazo != null ? VERDE : BORDE));
                img.setFocusable(true);
                img.setOnClickListener(v -> elegirCabeza(c));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(lado, lado);
                lp.rightMargin = hueco;
                filaImagenes.addView(img, lp);
            }
        }
    }

    private void elegirCabeza(Cabezas.Cabeza tx) {
        java.util.List<String> opciones = new java.util.ArrayList<>();
        opciones.add(t(R.string.lz_cab_poner));
        if (tx.reemplazo != null) opciones.add(t(R.string.lz_cab_quitar));
        new Dialogo()
                .setTitle(t(R.string.lz_cab_textura, tx.hash))
                .setItems(opciones.toArray(new String[0]), (di, cual) -> {
                    if (cual == 0) {
                        cabezaPendiente = tx.hash;
                        cabezaAncho = tx.ancho;
                        cabezaAlto = tx.alto;
                        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/*");
                        volverACabezas = true;
                        startActivityForResult(i, PEDIR_CABEZA);
                    } else {
                        Cabezas.quitar(getExternalFilesDir(null), tx.hash);
                        aviso(t(R.string.lz_cab_quitada));
                        mostrarCabezas();
                    }
                })
                .show();
    }

    /** Guarda la imagen elegida como reemplazo de la ranura: recortada al centro y escalada a su tamaño. */
    private void ponerCabeza(Uri uri) {
        final String hash = cabezaPendiente;
        cabezaPendiente = null;
        if (hash == null || cabezaAncho <= 0 || cabezaAlto <= 0) return;
        android.graphics.Bitmap src = null;
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            src = BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            src = null;
        }
        if (src == null) {
            aviso(t(R.string.lz_error));
            return;
        }
        // Recorte central con la proporción de la ranura (cuadrada en las cabezas), para no deformar la imagen.
        int w = src.getWidth(), h = src.getHeight();
        int cw = w, ch = h;
        if ((long) w * cabezaAlto > (long) h * cabezaAncho) cw = (int) ((long) h * cabezaAncho / cabezaAlto);
        else ch = (int) ((long) w * cabezaAlto / cabezaAncho);
        android.graphics.Bitmap recorte = android.graphics.Bitmap.createBitmap(src, (w - cw) / 2, (h - ch) / 2,
                Math.max(1, cw), Math.max(1, ch));
        android.graphics.Bitmap img = android.graphics.Bitmap.createScaledBitmap(recorte, cabezaAncho, cabezaAlto, true);
        if (img.getConfig() != android.graphics.Bitmap.Config.ARGB_8888)
            img = img.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
        File base = getExternalFilesDir(null);
        File destino = Cabezas.destino(base, hash);
        File temporal = new File(destino.getParentFile(), ".nueva.tmp");   // sin .png: el juego no la lee a medias
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(temporal)) {
            if (!img.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("PNG");
        } catch (IOException e) {
            temporal.delete();
            aviso(t(R.string.lz_error));
            return;
        }
        Cabezas.quitar(base, hash);
        if (!temporal.renameTo(destino)) {
            temporal.delete();
            aviso(t(R.string.lz_error));
            return;
        }
        aviso(t(R.string.lz_cab_puesta));
    }

    // ---- Importar la copia del juego desde el paquete original de Xbox 360 (lector en Stfs.java) ----
    private static final int TITULO_BBT = 0x58410A30;
    /** SHA-256 del default.xex con el que se generó el código recompilado (libmain.so). */
    private static final String XEX_SHA256 = "87a7c33f5c039dc24796173e22d9ff0d16c5e3663b73f77cdc81fb020250979f";
    private volatile boolean importacionCancelada;

    private void elegirPaqueteJuego() {
        volverAAjustes = new File(gameDir(this), "default.xex").exists();   // desde Ajustes, volver a Ajustes
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, PEDIR_JUEGO);
    }

    private void importarJuego(final Uri uri) {
        final File base = getExternalFilesDir(null);
        if (base == null) {
            aviso(t(R.string.lz_error));
            return;
        }
        importacionCancelada = false;
        LinearLayout caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        final TextView estado = texto(t(R.string.lz_juego_leyendo), medium, 14, 0xFFE0E3E7);
        caja.addView(estado);
        final android.widget.ProgressBar barra =
                new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        barra.setMax(1000);
        barra.setProgressTintList(android.content.res.ColorStateList.valueOf(VERDE));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (12 * d));
        lp.topMargin = (int) (14 * d);
        caja.addView(barra, lp);
        final android.app.AlertDialog dlg = new Dialogo()
                .setTitle(t(R.string.lz_juego_importar))
                .setView(caja)
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (di, w) -> importacionCancelada = true)
                .show();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(() -> {
            String error = null;
            boolean cancelado = false;
            final File temporal = new File(base, "juego_importando");
            final File destino = new File(base, "juego");
            try (android.os.ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
                 java.io.FileInputStream in = new java.io.FileInputStream(pfd.getFileDescriptor());
                 java.nio.channels.FileChannel canal = in.getChannel()) {
                Stfs paquete;
                try {
                    paquete = new Stfs(canal);
                } catch (IOException e) {
                    throw new IOException(t(R.string.lz_juego_no_paquete));
                }
                if (paquete.tituloId != TITULO_BBT) throw new IOException(t(R.string.lz_juego_otro));
                byte[] xex = paquete.leerArchivo("default.xex");
                if (xex == null || !XEX_SHA256.equals(sha256Hex(xex))) throw new IOException(t(R.string.lz_juego_version));
                Stfs.Filtro filtro = r -> r.equalsIgnoreCase("default.xex")
                        || r.toLowerCase(java.util.Locale.ROOT).startsWith("gamedata/");
                long necesario = paquete.tamano(filtro) + (64L << 20);
                if (base.getUsableSpace() < necesario)
                    throw new IOException(t(R.string.lz_juego_espacio,
                            android.text.format.Formatter.formatShortFileSize(this, necesario)));
                borrarArbol(temporal);
                final long[] ultimo = {0};
                boolean completo = paquete.extraer(temporal, filtro, (hechos, total, archivo) -> {
                    long ahora = android.os.SystemClock.uptimeMillis();
                    if (ahora - ultimo[0] > 100 || hechos == total) {
                        ultimo[0] = ahora;
                        final int milesimas = total == 0 ? 1000 : (int) (hechos * 1000 / total);
                        runOnUiThread(() -> {
                            barra.setProgress(milesimas);
                            estado.setText(t(R.string.lz_juego_extrayendo, milesimas / 10));
                        });
                    }
                    return !importacionCancelada;
                });
                if (!completo) {
                    cancelado = true;
                } else {
                    if (faltaEnJuego(temporal) != null) throw new IOException(t(R.string.lz_juego_incompleto));
                    borrarArbol(destino);
                    if (!temporal.renameTo(destino)) throw new IOException(t(R.string.lz_error));
                }
            } catch (Exception | OutOfMemoryError e) {
                error = e.getMessage() != null ? e.getMessage() : e.toString();
                android.util.Log.e("BBT", "Importar juego", e);
            } finally {
                borrarArbol(temporal);   // tras un fallo o al cancelar (si todo fue bien ya se renombró)
            }
            final String err = error;
            final boolean canc = cancelado;
            runOnUiThread(() -> {
                getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (dlg.isShowing()) dlg.dismiss();
                if (canc) {
                    aviso(t(R.string.lz_juego_cancelado));
                } else if (err != null) {
                    new Dialogo().setTitle(t(R.string.lz_juego_importar)).setMessage(t(R.string.lz_juego_error, err))
                            .setPositiveButton(android.R.string.ok, null).show();
                } else {
                    copiaVigente = false;
                    new Dialogo().setTitle(t(R.string.lz_juego_importar)).setMessage(t(R.string.lz_juego_listo))
                            .setCancelable(false)
                            .setPositiveButton(android.R.string.ok, (di, w) -> recreate())
                            .setNeutralButton(t(R.string.lz_juego_borrar_paquete), (di, w) -> {
                                boolean borrado = false;
                                try {
                                    borrado = android.provider.DocumentsContract.deleteDocument(getContentResolver(), uri);
                                } catch (Exception ignorada) {
                                    // El proveedor no permite borrar: se avisa.
                                }
                                Toast.makeText(this, t(borrado ? R.string.lz_juego_paquete_borrado
                                        : R.string.lz_juego_paquete_no_borrado), Toast.LENGTH_LONG).show();
                                recreate();
                            })
                            .show();
                }
            });
        }, "BBT importar juego").start();
    }

    private static String sha256Hex(byte[] datos) throws java.security.NoSuchAlgorithmException {
        StringBuilder sb = new StringBuilder();
        for (byte b : java.security.MessageDigest.getInstance("SHA-256").digest(datos)) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static void borrarArbol(File f) {
        if (f == null || !f.exists()) return;
        File[] hijos = f.isDirectory() ? f.listFiles() : null;
        if (hijos != null) for (File h : hijos) borrarArbol(h);
        f.delete();
    }

    private void elegirRuta() {
        volverAAjustes = true;
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PEDIR_CARPETA);
    }

    /** "primary:Games/BBT" -> /storage/emulated/0/Games/BBT; "XXXX-XXXX:ruta" -> /storage/XXXX-XXXX/ruta. */
    private static String rutaDeDocumento(String doc) {
        int i = doc.indexOf(':');
        if (i < 0) return null;
        String volumen = doc.substring(0, i), relativa = doc.substring(i + 1);
        String raiz = "primary".equalsIgnoreCase(volumen)
                ? Environment.getExternalStorageDirectory().getAbsolutePath() : "/storage/" + volumen;
        return relativa.isEmpty() ? raiz : raiz + "/" + relativa;
    }

    @Override
    protected void onActivityResult(int peticion, int resultado, Intent datos) {
        super.onActivityResult(peticion, resultado, datos);
        if (loc == null) actualizarIdioma();
        if (resultado != RESULT_OK || datos == null || datos.getData() == null) return;
        if (peticion == PEDIR_COPIA) {
            importarCopia(datos.getData());
        } else if (peticion == PEDIR_PLAYLISTS) {
            importarPlaylists(datos.getData());
        } else if (peticion == PEDIR_CABEZA) {
            ponerCabeza(datos.getData());
        } else if (peticion == PEDIR_MOD) {
            instalarMod(datos.getData());
        } else if (peticion == PEDIR_MOCHILA) {
            crearMochila(datos.getData());
        } else if (peticion == PEDIR_JUEGO) {
            importarJuego(datos.getData());
        } else if (peticion == PEDIR_PERFIL_XBOX) {
            importarPerfilXbox(datos.getData());
        } else if (peticion == PEDIR_CARPETA) {
            copiaVigente = false;   // otra carpeta: hay que volver a comprobar la copia
            String ruta = rutaDeDocumento(android.provider.DocumentsContract.getTreeDocumentId(datos.getData()));
            if (ruta == null) {
                aviso(t(R.string.lz_ruta_no_valida));
                return;
            }
            String falta = faltaEnJuego(new File(ruta));
            if (falta != null) {
                aviso(t(R.string.lz_ruta_falta, falta));
                return;
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("ruta_juego", ruta).apply();
        }
    }

    private void elegirMovimiento() {
        new Dialogo()
                .setTitle(t(R.string.lz_movimiento))
                .setItems(new String[] {t(R.string.lz_joystick), t(R.string.lz_cruceta)}, (di, cual) -> {
                    prefs.edit().putInt("movimiento", cual).apply();
                    dibujarPanel();
                })
                .show();
    }

    // ---- Imagen (Ajustes > Pantalla): 0 original 16:9, 1 estirar, 2 pantalla ancha ----
    private static final int[] NOMBRES_MODO_PANTALLA = {R.string.lz_modo_original, R.string.lz_pantalla_ancha,
            R.string.lz_pantalla_ancha_exp};

    /** Modo de imagen elegido; quien tenía el interruptor viejo "pantalla_ancha" entra como Estirar. */
    static int modoPantalla(SharedPreferences p) {
        if (p.contains("modo_pantalla")) return Math.max(0, Math.min(2, p.getInt("modo_pantalla", 0)));
        return p.getBoolean("pantalla_ancha", false) ? 1 : 0;
    }

    private void elegirModoPantalla() {
        new Dialogo()
                .setTitle(t(R.string.lz_modo_pantalla))
                .setItems(new String[] {t(R.string.lz_modo_original), t(R.string.lz_pantalla_ancha),
                        t(R.string.lz_pantalla_ancha_exp)}, (di, cual) -> {
                    prefs.edit().putInt("modo_pantalla", cual).remove("pantalla_ancha").apply();
                    dibujarPanel();
                })
                .show();
    }

    // ---- Botón Jugar: gris mientras se descarga la noticia; verde al terminar (o a los 4 s como mucho) ----
    private LinearLayout botonJugar;
    private ImageView iconoJugar;
    private TextView textoJugar;
    private android.widget.ProgressBar ruedaJugar;
    private long inicioCarga;

    private final Runnable vigilarCarga = new Runnable() {
        @Override
        public void run() {
            if (botonJugar == null) return;
            // Listo cuando terminó la noticia (o a los 4 s) y la comprobación de la copia (o a los 10 s como mucho).
            long pasado = android.os.SystemClock.uptimeMillis() - inicioCarga;
            boolean listo = (noticiaTerminada || pasado > 4000) && (copiaResultado != null || pasado > 10000);
            estadoJugar(listo);
            if (!listo) botonJugar.postDelayed(this, 100);
        }
    };

    private void estadoJugar(boolean listo) {
        if (listo) capaJugarListo = true;
        botonJugar.setBackground(fondoRedondeado(listo ? VERDE : 0xFF3A3F47, 16, 0));
        textoJugar.setText(t(listo ? R.string.lz_jugar : R.string.lz_cargando));
        textoJugar.setTextColor(listo ? OSCURO : 0xFFB0B4BA);
        iconoJugar.setVisibility(listo ? View.VISIBLE : View.GONE);
        ruedaJugar.setVisibility(listo ? View.GONE : View.VISIBLE);
        botonJugar.setEnabled(listo);
        botonJugar.setClickable(listo);
        Copia.Resultado copia = copiaResultado;
        if (listo && copia != null && !copia.faltan.isEmpty()) {   // faltan archivos: aviso en el botón
            botonJugar.setBackground(fondoRedondeado(0xFFE8B04A, 16, 0));
            textoJugar.setText(t(R.string.lz_copia_boton));
        }
    }

    private void elegirDisposicion() {
        new Dialogo()
                .setTitle(t(R.string.lz_disposicion))
                .setItems(new String[] {t(R.string.lz_bloques), t(R.string.lz_abanico), t(R.string.lz_clasica)}, (di, cual) -> {
                    prefs.edit().putInt("disposicion", new int[] {0, 2, 1}[cual]).apply();   // BBT_BLOQUES
                    dibujarPanel();
                })
                .show();
    }
}
