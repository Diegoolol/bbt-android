package com.bbt.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

/** Controles táctiles minimalistas: joystick izquierdo siempre visible (flotante al tocar),
 *  cámara por arrastre a la derecha (al editar un nivel, gira los objetos), botones grises semitransparentes.
 *  Con mando conectado alterna entre modo táctil y modo mando.
 *  Envía el estado a C++ (AddTouch en bbt_hooks.cpp). */
public class TouchControlsView extends View {
    static final int DPAD_UP = 0x0001, DPAD_DOWN = 0x0002, DPAD_LEFT = 0x0004, DPAD_RIGHT = 0x0008;
    static final int START = 0x0010, BACK = 0x0020, LB = 0x0100, RB = 0x0200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 0x10000, RT = 0x20000;

    static native void nativeSetTouchState(int buttons, float lx, float ly, float rx, float ry);
    static native int nativeGetContext();
    static native int nativeGetMenuButtons();
    static native int nativeGetFps();   // fps x10
    static native boolean nativeEnEditor();      // zona del editor de niveles   // botones que consulta la pantalla (formato XInput)

    // ---- Situación del juego (la detecta C++): qué controles mostrar ----
    static final int CTX_GAME = 0, CTX_MENU = 1, CTX_PAUSE = 2, CTX_CUSTOM = 3, CTX_CUTSCENE = 4, CTX_TITLE = 5, CTX_NONE = 6, CTX_EDITOR = 7, CTX_MAIN = 8, CTX_SALA = 9, CTX_SALA_INVITADO = 10, CTX_LISTA_LAN = 11, CTX_RESULTADOS = 12;
    private android.graphics.drawable.Drawable iconoReiniciar;   // resultados: reiniciar
    private int gameContext = CTX_NONE;
    private int candidate = CTX_NONE;
    private long candidateSince = 0;
    private int visibleBits = 0;                  // botones visibles en la situación actual
    private boolean stickVisible = false, cameraEnabled = false;
    private final Runnable pollContext = new Runnable() {
        @Override public void run() {
            int c;
            try { c = nativeGetContext(); } catch (UnsatisfiedLinkError e) { c = CTX_GAME; }
            boolean edAhora = false;
            try { edAhora = nativeEnEditor(); } catch (UnsatisfiedLinkError e2) { }
            if (c != ultimoCtxDibujado || edAhora != ultimoEdDibujado) {
                ultimoCtxDibujado = c;
                ultimoEdDibujado = edAhora;
                postInvalidate();   // iconos según la pantalla
            }
            // Margen de estabilidad: la nueva situación debe durar un tiempo antes de cambiar.
            // Pausa -> partida: 150 ms (reanudar rápido). Menú -> partida: 500 ms (transiciones).
            // Hacia cualquier otra situación: 300 ms (ignorar destellos breves).
            long ahora = android.os.SystemClock.uptimeMillis();
            if (c != candidate) { candidate = c; candidateSince = ahora; }
            long umbral = (c == CTX_PAUSE) ? 80                                   // entrar en la pausa
                        : (c != CTX_GAME) ? 150
                        : ((gameContext == CTX_PAUSE || gameContext == CTX_EDITOR || gameContext == CTX_CUTSCENE || gameContext == CTX_NONE) ? 80 : 300);               // salir de la pausa
            if (ahora - candidateSince >= umbral) applyContext(c);
            if (gameContext == CTX_EDITOR) actualizarBotonesMenu();
            postDelayed(this, 50);
        }
    };

    // Botones automáticos (editor y sus transiciones): los que la pantalla consulta. Un botón consultado
    // aparece al momento; uno que deja de consultarse se mantiene 1,5 s antes de ocultarse, para que en
    // cargas y transiciones no desaparezcan botones que enseguida vuelven a hacer falta.
    private static final int[] MENU_XINPUT = {0x1000, 0x2000, 0x4000, 0x8000, 0x0100};
    private final long[] menuUltimaConsulta = new long[5];
    private long editorDesde = 0;
    private int editorBitsEntrada = 0;

    private void actualizarBotonesMenu() {
        int m;
        try { m = nativeGetMenuButtons(); } catch (UnsatisfiedLinkError e) { return; }
        final int[] locales = {A, B, X, Y, LB};
        long ahora = android.os.SystemClock.uptimeMillis();
        // Un menú de verdad consulta B (volver): se muestran exactamente sus botones, al momento.
        // Las cargas y transiciones solo consultan A: ahí se conservan 700 ms los que ya se veían.
        final boolean transicion = (m & 0x2000) == 0;
        int bits = 0;
        for (int i = 0; i < MENU_XINPUT.length; i++) {
            if ((m & MENU_XINPUT[i]) != 0) {
                menuUltimaConsulta[i] = ahora;
                bits |= locales[i];
            } else if (transicion && (visibleBits & locales[i]) != 0 && ahora - menuUltimaConsulta[i] < 700) {
                bits |= locales[i];
            }
        }
        // Al entrar en el editor, el juego consulta casi todos los botones mientras prepara la pantalla:
        // los primeros 400 ms, solo A y B (y lo que ya se veía), sin los extras.
        if (ahora - editorDesde < 400) bits &= (A | B | editorBitsEntrada);
        if (transicion && ahora - editorDesde < 700) bits |= editorBitsEntrada;
        if (!transicion) bits |= A | B;   // en los menús, A y B siempre; los extras, según se consulten
        if (bits == 0) {
            // La pantalla lee el mando de otra forma: A y B, registrados como consultados.
            bits = A | B;
            menuUltimaConsulta[0] = ahora;
            menuUltimaConsulta[1] = ahora;
        }
        if (bits == visibleBits) return;
        int ocultos = visibleBits & ~bits;
        visibleBits = bits;
        if ((pressed & ocultos) != 0) releaseAll();
        invalidate();
    }

    private void applyContext(int c) {
        if (c == gameContext) return;
        gameContext = c;
        if (c == CTX_EDITOR) {
            // Al entrar en el editor desde otra pantalla (por ejemplo, de su pausa al probar el nivel),
            // los botones que ya se veían se mantienen 1,5 s, consulte lo que consulte el juego.
            editorDesde = android.os.SystemClock.uptimeMillis();
            editorBitsEntrada = visibleBits & (A | B | X | Y | LB);
        }
        int bits;
        boolean stick = true, camera = false;
        switch (c) {
            case CTX_MAIN:     bits = A; break;       // menú principal: joystick y A
            case CTX_MENU:     bits = A | B; break;
            case CTX_EDITOR:   bits = A | B; break;   // y los que consulte cada pantalla
            case CTX_PAUSE:    bits = A | B; break;
            case CTX_CUSTOM:   bits = A | B | LT | RT; break;
            // Sala en línea: listo, salir, color, expulsar; joystick = equipo; arrastre a la derecha = RS (elegir jugador)
            case CTX_SALA:     bits = A | B | LT | RT | LB | RB; camera = true; break;
            // Sala del invitado: como la del anfitrión sin LB ni RB (listo, salir, color; arrastre = RS)
            case CTX_SALA_INVITADO: bits = A | B | LT | RT; camera = true; break;
            // Lista de partidas: A descarga la playlist, B cancela, joystick recorre (sin LB: su panel de ayuda
            // tapa el cartel que la identifica)
            case CTX_LISTA_LAN: bits = A | B; break;
            case CTX_RESULTADOS: bits = Y; stick = false; break;   // resultados: solo reiniciar
            case CTX_CUTSCENE: bits = START; stick = false; break;
            case CTX_TITLE:    bits = START; stick = false; break;   // tres rayas, no "Skip"
            case CTX_NONE:     bits = 0; stick = false; break;       // logos: sin botones
            default:           bits = ~0 & ~RB; camera = true; break;   // RB solo en la sala en línea
        }
        int hidden = visibleBits & ~bits;
        visibleBits = bits;
        stickVisible = stick;
        cameraEnabled = camera;
        // El stick derecho también se suelta al salir de la partida (p. ej. al abrir un menú del editor
        // mientras se gira un objeto): si no, el juego seguiría recibiendo el último giro.
        if ((pressed & hidden) != 0 || (!stick && left.pointer != -1) || (!camera && right.pointer != -1)) releaseAll();
        placeStart();
        android.util.Log.i("BBT", "Situación del juego: " + c);
        invalidate();
    }

    // ---- Estilo: gris oscuro semitransparente con contorno gris más oscuro ----
    // BBT_DORADO: fondo gris oscuro del lanzador y contorno dorado, los dos atenuados para no tapar el juego.
    private static final int FILL = 0xFF1E2127, FILL_DOWN = 0xFF343943, EDGE = 0xFF2A2A2A;
    private static final int FILL_ALPHA = 115, FILL_ALPHA_DOWN = 175, EDGE_ALPHA = 170;
    private static final int ORO = 0xFFF2C531, ORO_ALPHA = 110, ORO_ALPHA_DOWN = 175;
    private static final int ESTANTE = 0xFF0B0C0F;
    private static final int ICON_ALPHA = 150, ICON_ALPHA_DOWN = 235;

    // ---- Estilo cartón (true) o gris plano (false) ----
    private static final boolean CARDBOARD = false;
    private static final int CB_FILL = 0xFF8C6E5E, CB_FILL_DOWN = 0xFFA4846F, CB_EDGE = 0xFF2B1F1B;
    private static final int CB_GRAIN = 0xFF5E453A, CB_RIM = 0xFFB89A86, CB_TEXT = 0xFFE6E0DA;
    private static final int CB_ALPHA = 200, CB_ALPHA_DOWN = 235;

    /** Posición: x = ancho*ax + alto*ox ; y = alto*fy ; radio = alto*fr. */
    static final class Btn {
        final String label; final int bit, icon; final float ax, ox, fy, fr;
        float cx, cy, r;
        float vis = 0f;   // aparición animada (0 = oculto, 1 = visible)
        boolean modoAbanico;   // BBT: disposición con la que se dibuja (se mantiene mientras se desvanece)
        Drawable vecUltimo;    // BBT: icono con el que se dibuja (se mantiene mientras se desvanece)
        boolean pegado;        // BBT: LT/RT pegados a su lado (se mantiene mientras se desvanece)
        boolean esBloque;      // BBT_BLOQUES: botón cuadrado con escalón (solo en la partida)
        Drawable drawable;
        Btn(String label, int bit, float ax, float ox, float fy, float fr, int icon) {
            this.label = label; this.bit = bit; this.ax = ax; this.ox = ox;
            this.fy = fy; this.fr = fr; this.icon = icon;
        }
    }

    /** Joystick flotante con posición de reposo. */
    static final class Stick {
        int pointer = -1;
        float homeX, homeY, baseX, baseY, knobX, knobY;
        void rest() { baseX = knobX = homeX; baseY = knobY = homeY; }
    }

    private final Btn[] btns = {
        new Btn("A", A, 1f, -0.30f, 0.82f, 0.070f, 0),
        new Btn("X", X, 1f, -0.44f, 0.68f, 0.070f, 0),
        new Btn("B", B, 1f, -0.16f, 0.68f, 0.070f, 0),
        new Btn("Y", Y, 1f, -0.30f, 0.54f, 0.070f, 0),
        new Btn("RT", RT, 1f, -0.40f, 0.24f, 0.08f, 0),
        new Btn("LT", LT, 0f, 0.40f, 0.24f, 0.08f, 0),
        new Btn("Stats", LB, 0.5f, -0.13f, 0.09f, 0.055f, R.drawable.ic_btn_stats),
        new Btn("Pausa", START, 0.5f, 0f, 0.90f, 0.055f, R.drawable.ic_btn_start),
        new Btn("RB", RB, 0.5f, 0.13f, 0.09f, 0.055f, 0),      // BBT: sala en línea (expulsar jugador)
        new Btn("Back", BACK, 0.5f, -0.13f, 0.09f, 0.055f, 0),   // BBT: consejos, solo al editar un nivel
    };

    // ---- BBT: disposición en abanico e iconos, solo en la partida y la tienda ----
    // {desplazamiento desde el borde derecho, alto, radio}, en proporción a la altura de la pantalla.
    private static final java.util.Map<String, float[]> ABANICO = new java.util.HashMap<>();
    static {
        ABANICO.put("A", new float[] {-0.211f, 0.844f, 0.084f});    // saltar: centro del abanico
        ABANICO.put("B", new float[] {-0.444f, 0.850f, 0.070f});    // atacar
        ABANICO.put("X", new float[] {-0.375f, 0.680f, 0.070f});    // empujar
        ABANICO.put("Y", new float[] {-0.211f, 0.611f, 0.070f});    // explotar
        ABANICO.put("RT", new float[] {-0.511f, 0.556f, 0.060f});   // agarrar y lanzar
        ABANICO.put("LT", new float[] {-0.250f, 0.422f, 0.052f});   // pedir ayuda
    }
    // BBT_BLOQUES: bloques en abanico (predeterminada). {desplazamiento desde el borde derecho, alto, medio lado}.
    private static final java.util.Map<String, float[]> BLOQUES = new java.util.HashMap<>();
    static {
        // BBT_BLOQUES2: tamaños como los círculos de antes (el tercer valor es el radio equivalente).
        BLOQUES.put("A", new float[] {-0.250f, 0.833f, 0.080f});    // saltar  (BBT_BLOQUES_JUNTOS)  (BBT_BLOQUES_IZQ)
        BLOQUES.put("B", new float[] {-0.465f, 0.855f, 0.077f});    // atacar
        BLOQUES.put("X", new float[] {-0.420f, 0.678f, 0.067f});    // empujar
        BLOQUES.put("Y", new float[] {-0.250f, 0.638f, 0.067f});    // explotar
        BLOQUES.put("RT", new float[] {-0.472f, 0.444f, 0.077f});   // agarrar y lanzar
        BLOQUES.put("LT", new float[] {-0.146f, 0.389f, 0.054f});   // pedir ayuda
    }
    private final java.util.Map<String, android.graphics.Bitmap> iconosBotones = new java.util.HashMap<>();
    private boolean iconosCargados = false;
    private boolean disposicionClasica = false;   // Ajustes > Controles > Disposición: rombo del mando
    private int disposicion = 0;                  // 0 bloques, 1 clásica, 2 abanico redondo
    private final Paint pIcono = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF rIcono = new android.graphics.RectF();
    private int anchoVista, altoVista;

    /** Iconos de assets/iconos_botones (solo en el APK personal); sin ellos, los botones llevan su letra. */
    private void cargarIconosBotones() {
        iconosCargados = true;
        disposicion = getContext().getSharedPreferences("bbt", 0).getInt("disposicion", 0);
        disposicionClasica = disposicion == 1;
        for (String n : new String[] {"A", "B", "X", "Y", "RT", "LT"}) {
            try (java.io.InputStream in = getContext().getAssets().open("iconos_botones/" + n + ".png")) {
                android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in);
                if (bm != null) iconosBotones.put(n, bm);
            } catch (java.io.IOException sinIcono) {
                // Sin icono: se dibuja la letra.
            }
        }
    }

    private boolean enPartidaOTienda() {
        // Partida, tienda y prueba de niveles; mientras se edita un nivel, como en los menús.
        return gameContext == CTX_GAME && !editandoNivel;
    }

    /** Abanico en la partida y la tienda; en el resto de pantallas, la posición de siempre. */
    private boolean editandoNivel = false;   // editor de niveles, editando (no probando): como en los menús

    private void aplicarDisposicion() {
        if (!iconosCargados) cargarIconosBotones();
        try {
            editandoNivel = nativeEnEditor();
        } catch (UnsatisfiedLinkError e) {
            editandoNivel = false;
        }
        if (editandoNivel && gameContext == CTX_GAME) visibleBits |= BACK;
        else visibleBits &= ~BACK;
        if (anchoVista == 0) return;
        boolean abanico = enPartidaOTienda();
        for (Btn b : btns) {
            float[] p = (disposicion == 0 ? BLOQUES : ABANICO).get(b.label);
            if (p == null) continue;
            if ((b.bit & visibleBits) != 0 || b.vis <= 0.01f) {
                b.modoAbanico = abanico;
                b.esBloque = abanico && disposicion == 0;
            }
            if (b.modoAbanico && !disposicionClasica) {
                b.cx = anchoVista + altoVista * p[0];
                b.cy = altoVista * p[1];
                b.r = altoVista * p[2] * escala;
            } else {
                b.cx = anchoVista * b.ax + altoVista * b.ox;
                // LT y RT pegados a sus lados en la personalización y al editar un nivel (misma altura).
                // (Mientras se desvanecen conservan la posición: si no, al salir de la personalización volverían a su sitio
                // antes de desaparecer.)
                if ((b.bit & visibleBits) != 0 || b.vis <= 0.01f) b.pegado = gameContext == CTX_CUSTOM || editandoNivel;
                if (b.pegado && (b.bit == LT || b.bit == RT))
                    b.cx = b.bit == LT ? altoVista * 0.17f : anchoVista - altoVista * 0.17f;
                b.cy = altoVista * b.fy;
                b.r = altoVista * b.fr * escala;
            }
        }
    }

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grain = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Stick left = new Stick(), right = new Stick();
    private int pressed = 0;
    private float stickR;

    // ---- Desvanecimiento y modos (mando / táctil) ----
    private long IDLE_MS = 12000;   // ajustable: controles_desvanecer
    private static final float IDLE_ALPHA = 0.34f;
    // Ajustes del lanzador (se leen al crear la vista).
    private float opacidad = 1f, escala = 1f;
    private boolean ocultarConMando = true;
    private boolean tactilMando = false;   // multijugador local: la pantalla es el jugador 1
    private boolean joystickFijo = false, mostrarFps = false;
    private boolean cruceta = false;        // Ajustes > Controles > Movimiento
    private int crucetaX = 0, crucetaY = 0; // dirección pulsada en la cruceta (-1, 0, 1; Y hacia arriba)
    private float camaraSens = 1f;
    private int fpsX10 = 0;
    private android.graphics.Paint fpsTexto, fpsFondo;
    private final Runnable tickFps = new Runnable() {
        @Override public void run() {
            try { fpsX10 = nativeGetFps(); } catch (UnsatisfiedLinkError e) { }
            invalidate();
            postDelayed(this, 500);
        }
    };
    private static final long FADE_MS = 600, WAKE_MS = 120;
    private boolean padMode = false;      // hay un mando conectado
    private boolean hidden = false;       // con mando: invisibles e inactivos
    private boolean swallow = false;      // el toque que los muestra no cuenta como entrada
    private boolean touchActive = false;  // con mando: modo táctil elegido al tocar
    private final Runnable fade = this::onFade;

    private float idleAlpha() { return (padMode && !touchActive && ocultarConMando) ? 0f : IDLE_ALPHA * opacidad; }

    private void onFade() {
        if (left.pointer != -1 || right.pointer != -1 || pressed != 0) {
            postDelayed(fade, IDLE_MS);
            return;
        }
        waking = false;
        if (padMode && !touchActive) { hidden = true; releaseAll(); }
        animate().alpha(idleAlpha()).setDuration(FADE_MS);
    }

    private boolean waking = false;  // animación de reaparición en curso

    private void wake() {
        removeCallbacks(fade);
        if (getAlpha() < 1f && !waking) {
            waking = true;
            animate().alpha(opacidad).setDuration(WAKE_MS).withEndAction(() -> waking = false);
        }
        postDelayed(fade, IDLE_MS);
    }

    /** Suelta todo (al ocultar la capa, p. ej. al usar el mando). */
    public void releaseAll() {
        pressed = 0;
        left.pointer = right.pointer = -1;
        left.rest();
        giroX = giroY = 0;
        vibrarNuevos(pressed);
        try { nativeSetTouchState(0, 0, 0, 0, 0); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
    }

    public void setPadMode(boolean on) {
        padMode = !tactilMando && (on);
        removeCallbacks(fade);
        animate().cancel();
        waking = false;
        if (on) {
            releaseAll();
            if (ocultarConMando) setAlpha(0f);
            hidden = true;
            touchActive = false;
        } else {
            hidden = false;
            swallow = false;
            wake();
        }
    }

    /** Al usar el mando: modo mando, controles ocultos e inactivos. */
    public void hideNow() {
        if (!padMode) return;
        touchActive = false;
        waking = false;
        if (getAlpha() == 0f) { hidden = true; return; }
        removeCallbacks(fade);
        releaseAll();
        hidden = true;
        if (ocultarConMando) animate().alpha(0f).setDuration(200);
    }

    public TouchControlsView(Context c) {
        super(c);
        android.content.SharedPreferences bbtPrefs =
                getContext().getSharedPreferences("bbt", android.content.Context.MODE_PRIVATE);
        opacidad = bbtPrefs.getInt("controles_opacidad", 100) / 100f;
        escala = bbtPrefs.getInt("controles_tamano", 100) / 100f;
        IDLE_MS = bbtPrefs.getInt("controles_desvanecer", 12) * 1000L;
        tactilMando = bbtPrefs.getBoolean("mp_tactil_mando", false);
        joystickFijo = bbtPrefs.getBoolean("joystick_fijo", false);
        cruceta = bbtPrefs.getInt("movimiento", 0) == 1;
        camaraSens = bbtPrefs.getInt("camara_sensibilidad", 100) / 100f;
        mostrarFps = false;   // el contador lo muestra GameActivity, fuera de la capa táctil
        if (mostrarFps) post(tickFps);
        ocultarConMando = !tactilMando;   // sin "táctil + mandos", se ocultan al conectar un mando
        vibrarAlTocar = bbtPrefs.getBoolean("vibracion_toque", true);
        vibracionNivel = bbtPrefs.getInt("vibracion_toque_nivel", 100) / 100f;
        outline.setStyle(Paint.Style.STROKE);
        outline.setColor(EDGE);
        text.setColor(CARDBOARD ? CB_TEXT : Color.WHITE);
        textEdge.setColor(CB_EDGE);
        textEdge.setTextAlign(Paint.Align.CENTER);
        textEdge.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textEdge.setStyle(Paint.Style.STROKE);
        textEdge.setStrokeJoin(Paint.Join.ROUND);
        grain.setColor(CB_GRAIN);
        grain.setStyle(Paint.Style.STROKE);
        grain.setStrokeCap(Paint.Cap.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        postDelayed(fade, IDLE_MS);
        post(pollContext);
    }

    // Posición del botón de pausa según la pantalla: en la partida, arriba a la derecha (al alcance
    // del pulgar); en el título y en las cinemáticas, abajo en el centro.
    private Drawable iconoPausa, iconoRayas, iconoSaltar;   // iconos del botón de pausa

    private void placeStart() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        for (Btn b : btns) {
            if (b.bit != START) continue;
            if ((visibleBits & START) == 0) continue;   // se está ocultando: no moverlo
            if (iconoRayas == null) {
                iconoRayas = b.drawable;
                iconoPausa = getContext().getDrawable(R.drawable.ic_btn_pause);
                iconoSaltar = getContext().getDrawable(R.drawable.ic_btn_saltar);
                iconoReiniciar = getContext().getDrawable(R.drawable.ic_btn_reiniciar);
            }
            b.drawable = (gameContext == CTX_GAME && iconoPausa != null) ? iconoPausa
                    : (gameContext == CTX_CUTSCENE && iconoSaltar != null) ? iconoSaltar : iconoRayas;
            if (gameContext == CTX_GAME) {
                b.cx = w * 0.5f;
                b.cy = h * 0.09f;
            } else {
                b.cx = w * 0.5f;
                b.cy = h * 0.88f;
            }
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        anchoVista = w;
        altoVista = h;
        for (Btn b : btns) {
            b.cx = w * b.ax + h * b.ox; b.cy = h * b.fy; b.r = h * b.fr * escala;
            if (b.icon != 0 && b.drawable == null) b.drawable = getContext().getDrawable(b.icon).mutate();
        }
        placeStart();
        stickR = h * 0.16f * escala;
        outline.setStrokeWidth(h * (CARDBOARD ? 0.009f : 0.006f));
        left.homeX = h * 0.42f;
        // Cruceta y joystick un poco más a la izquierda, sin acercarse al borde (su radio + 4 % del alto de margen).
        left.homeX = Math.max(stickR + h * 0.04f, left.homeX - w * 0.04f);
        left.homeY = h * 0.70f;
        left.rest();
    }

    private Btn hit(float x, float y) {
        Btn best = null; float bestD = Float.MAX_VALUE;
        for (Btn b : btns) {
            if (b.bit == LB && editandoNivel && gameContext == CTX_GAME) continue;   // gema oculta al editar un nivel
            if ((b.bit & visibleBits) == 0) continue;
            float d = (float) Math.hypot(x - b.cx, y - b.cy);
            if (d < b.r * 1.3f && d < bestD) { best = b; bestD = d; }
        }
        return best;
    }

    private static void start(Stick s, int id, float x, float y) {
        s.pointer = id; s.baseX = s.knobX = x; s.baseY = s.knobY = y;
    }

    private float[] move(Stick s, float x, float y) {
        float dx = x - s.baseX, dy = y - s.baseY, len = (float) Math.hypot(dx, dy);
        if (len > stickR) { dx = dx / len * stickR; dy = dy / len * stickR; }
        s.knobX = s.baseX + dx; s.knobY = s.baseY + dy;
        return new float[] { dx / stickR, -dy / stickR };
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked(), idx = e.getActionIndex();
        int w = getWidth(), h = getHeight();
        if (padMode && (hidden || swallow)) {
            if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) && hidden) {
                hidden = false;
                swallow = true;
                touchActive = true;
                wake();
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) swallow = false;
            return true;
        }
        wake();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = e.getX(idx), y = e.getY(idx);
            int id = e.getPointerId(idx);
            if (hit(x, y) == null) {
                if (stickVisible && left.pointer == -1 && enZonaIzquierda(x, y)) { start(left, id, x, y); if (joystickFijo || cruceta) { left.baseX = left.homeX; left.baseY = left.homeY; } }
                // Al editar un nivel, el giro no empieza junto a los botones: un toque que no acierta
                // del todo en uno no debe girar el objeto.
                else if (cameraEnabled && right.pointer == -1 && x > w * 0.5f
                        && !(editandoConGiro() && cercaDeBoton(x, y))) { start(right, id, x, y); giroX = giroY = 0; }
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            left.pointer = right.pointer = -1;
            left.rest();
            giroX = giroY = 0;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(idx);
            if (id == left.pointer) { left.pointer = -1; left.rest(); crucetaX = crucetaY = 0; }
            if (id == right.pointer) { right.pointer = -1; giroX = giroY = 0; }
        }

        int bits = 0; float lx = 0, ly = 0, rx = 0, ry = 0;
        boolean lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
        for (int i = 0; i < e.getPointerCount() && action != MotionEvent.ACTION_CANCEL; i++) {
            if (lifting && i == idx) continue;
            int id = e.getPointerId(i);
            float x = e.getX(i), y = e.getY(i);
            if (id == left.pointer) { float[] v = cruceta ? moverCruceta(x, y) : move(left, x, y); lx = v[0]; ly = v[1]; }
            else if (id == right.pointer) {
                if (editandoConGiro()) {   // editor: giro de objetos (4 direcciones, a fondo)
                    float[] v = moverGiro(x, y);
                    rx = v[0]; ry = v[1];
                } else {                   // partida: cámara (analógica, con su sensibilidad)
                    float[] v = move(right, x, y);
                    rx = Math.max(-1f, Math.min(1f, v[0] * camaraSens));
                    ry = Math.max(-1f, Math.min(1f, v[1] * camaraSens));
                }
            }
            else { Btn b = hit(x, y); if (b != null) bits |= b.bit; }
        }
        if (lx > 0.5f) bits |= DPAD_RIGHT; else if (lx < -0.5f) bits |= DPAD_LEFT;
        if (ly > 0.5f) bits |= DPAD_UP; else if (ly < -0.5f) bits |= DPAD_DOWN;
        pressed = bits;
        vibrarNuevos(pressed);
        try { nativeSetTouchState(bits, lx, ly, rx, ry); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
        return true;
    }

    /** Círculo del botón: cartón (marrón con vetas, borde claro, contorno grueso) o gris plano. */
    private void flatCircle(Canvas c, float cx, float cy, float r, boolean down, float fillScale) {
        if (!CARDBOARD) {
            fill.setColor(down ? FILL_DOWN : FILL);
            fill.setAlpha((int) ((down ? FILL_ALPHA_DOWN : FILL_ALPHA) * fillScale));
            c.drawCircle(cx, cy, r, fill);
            outline.setColor(ORO);
            outline.setAlpha(ORO_ALPHA);
            c.drawCircle(cx, cy, r, outline);
            return;
        }
        fill.setColor(down ? CB_FILL_DOWN : CB_FILL);
        fill.setAlpha((int) ((down ? CB_ALPHA_DOWN : CB_ALPHA) * fillScale));
        c.drawCircle(cx, cy, r, fill);
        // Vetas verticales del cartón, recortadas al círculo.
        c.save();
        clip.reset();
        clip.addCircle(cx, cy, r, Path.Direction.CW);
        c.clipPath(clip);
        grain.setAlpha((int) (90 * fillScale));
        grain.setStrokeWidth(Math.max(1f, r * 0.045f));
        for (float gx = cx - r * 0.78f; gx < cx + r; gx += r * 0.36f) {
            c.drawLine(gx, cy - r, gx + r * 0.05f, cy + r, grain);
        }
        c.restore();
        // Borde interior claro y contorno grueso oscuro, como un recorte de cartón.
        float w = outline.getStrokeWidth();
        outline.setColor(CB_RIM);
        outline.setAlpha((int) (120 * fillScale));
        outline.setStrokeWidth(w * 0.5f);
        c.drawCircle(cx, cy, r - w * 1.1f, outline);
        outline.setStrokeWidth(w);
        outline.setColor(CB_EDGE);
        outline.setAlpha(230);
        c.drawCircle(cx, cy, r, outline);
    }

    // ---- Estilo inspirado en los botones de los menús del juego (false = gris plano) ----
    private static final boolean GAME_STYLE = true;
    private static final int INK = 0xFF1C1A1A;
    private final android.graphics.RectF rect = new android.graphics.RectF();

    private static int darken(int c) {
        return 0xFF000000 | (((c >> 16 & 0xFF) * 6 / 10) << 16) | (((c >> 8 & 0xFF) * 6 / 10) << 8) | ((c & 0xFF) * 6 / 10);
    }

    private static int lighten(int c) {
        int r = c >> 16 & 0xFF, g = c >> 8 & 0xFF, b = c & 0xFF;
        return 0xFF000000 | ((r + (255 - r) / 4) << 16) | ((g + (255 - g) / 4) << 8) | (b + (255 - b) / 4);
    }

    /** LT/RT se dibujan como etiquetas; el resto de botones, como círculos grises. */
    private boolean drawGameButton(Canvas c, Btn b, boolean on) {
        return false;   // LT y RT: redondos como el resto (antes, en forma de píldora: drawTriggerTag)
    }

    /** LT/RT: píldora con los mismos grises planos que el resto de botones. */
    private void drawTriggerTag(Canvas c, Btn b, boolean on) {
        final float w = b.r * 2.6f, h = b.r * 1.3f, rr = h / 2f;
        rect.set(b.cx - w / 2, b.cy - h / 2, b.cx + w / 2, b.cy + h / 2);
        fill.setColor(on ? FILL_DOWN : FILL);
        fill.setAlpha(on ? FILL_ALPHA_DOWN : FILL_ALPHA);
        c.drawRoundRect(rect, rr, rr, fill);
        outline.setColor(EDGE);
        outline.setAlpha(EDGE_ALPHA);
        c.drawRoundRect(rect, rr, rr, outline);
        float size = b.r * 0.78f;
        text.setTextSize(size);
        text.setColor(Color.WHITE);
        text.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
        c.drawText(b.label, b.cx, b.cy + size * 0.35f, text);
    }

    // ---- BBT_BLOQUES: escalón oscuro bajo cada control; al pulsar, el control baja sobre él ----
    private static final float PROF_BLOQUE = 0.16f;      // altura del escalón de los bloques, en medios lados
    private static final float PROF_STICK = 0.07f;       // del joystick y la cruceta, en radios del joystick
    private static final int ESTANTE_ALPHA = 150;
    private final android.graphics.RectF rectB = new android.graphics.RectF(), rectE = new android.graphics.RectF();
    private final Path formaB = new Path();

    private static final float LADO_BLOQUE = 0.886f;   // medio lado = radio × 0,886: la misma superficie que el círculo

    private void dibujarBloque(Canvas c, Btn b, boolean on) {
        final float r = b.r * LADO_BLOQUE, rr = r * 0.34f;
        rectB.set(b.cx - r, b.cy - r, b.cx + r, b.cy + r);
        if (!on) {   // pulsado, el bloque tapa su escalón (dibujarBoton ya lo ha bajado)
            formaB.reset();
            formaB.addRoundRect(rectB, rr, rr, Path.Direction.CW);
            c.save();
            c.clipOutPath(formaB);
            rectE.set(rectB);
            rectE.offset(0, r * PROF_BLOQUE);
            fill.setColor(ESTANTE);
            fill.setAlpha(ESTANTE_ALPHA);
            c.drawRoundRect(rectE, rr, rr, fill);
            c.restore();
        }
        fill.setColor(on ? FILL_DOWN : FILL);
        fill.setAlpha(on ? FILL_ALPHA_DOWN : FILL_ALPHA);
        c.drawRoundRect(rectB, rr, rr, fill);
        outline.setColor(ORO);
        outline.setAlpha(on ? ORO_ALPHA_DOWN : ORO_ALPHA);
        c.drawRoundRect(rectB, rr, rr, outline);
    }

    /** Escalón bajo un círculo: la media luna oscura que asoma por debajo. */
    private void estanteCirculo(Canvas c, float cx, float cy, float r, float prof, float escalaAlpha) {
        formaB.reset();
        formaB.addCircle(cx, cy, r, Path.Direction.CW);
        c.save();
        c.clipOutPath(formaB);
        fill.setColor(ESTANTE);
        fill.setAlpha((int) (ESTANTE_ALPHA * escalaAlpha));
        c.drawCircle(cx, cy + prof, r, fill);
        c.restore();
    }

    private void drawLeftStick(Canvas c) {
        if (cruceta) { dibujarCruceta(c); return; }
        // BBT_CONTROLES_V2: base gris como los botones; palanca blanca semitransparente, como los iconos.
        estanteCirculo(c, left.baseX, left.baseY, stickR, stickR * PROF_STICK, 0.7f);
        flatCircle(c, left.baseX, left.baseY, stickR, false, 0.7f);
        final float rp = stickR * 0.45f;
        final boolean activo = left.pointer != -1;
        final float profP = rp * 0.18f;
        if (!activo) estanteCirculo(c, left.knobX, left.knobY, rp, profP, 1f);
        final float ky = left.knobY + (activo ? profP : 0f);   // al tocarla, la palanca baja sobre su escalón
        fill.setColor(Color.WHITE);
        fill.setAlpha(PALANCA_ALPHA);
        c.drawCircle(left.knobX, ky, rp, fill);
        outline.setColor(ORO);
        outline.setAlpha(activo ? ORO_ALPHA_DOWN : ORO_ALPHA);
        c.drawCircle(left.knobX, ky, rp, outline);
    }

    private static final int PALANCA_ALPHA = 153;   // blanco al 60 %


    @Override
    protected void onDraw(Canvas c) {
        // Con la vista más alta que ancha (p. ej. al salir del juego con el móvil en vertical) no se dibuja nada:
        // si no, los controles salen enormes y amontonados en la vista de apps recientes.
        if (getHeight() > getWidth()) return;
        // Aparición y desaparición con desvanecimiento (FADE_BTN_MS) al cambiar los botones visibles.
        long ahora = android.os.SystemClock.uptimeMillis();
        long dt = ultimoDibujo == 0 ? 16 : Math.min(32, ahora - ultimoDibujo);
        ultimoDibujo = ahora;
        aplicarDisposicion();
        float paso = dt / FADE_BTN_MS;
        boolean animando = false;
        for (Btn b : btns) {
            float objetivo = (b.bit & visibleBits) != 0 && !(b.bit == LB && editandoNivel && gameContext == CTX_GAME) ? 1f : 0f;
            if (b.vis != objetivo) {
                b.vis = objetivo > b.vis ? Math.min(objetivo, b.vis + paso) : Math.max(objetivo, b.vis - paso);
                if (b.vis != objetivo) animando = true;
            }
            if (b.vis <= 0.01f) continue;
            int capa = -1;
            if (b.vis < 0.99f) {
                float m = b.r * 1.4f;
                capa = c.saveLayerAlpha(b.cx - m, b.cy - m, b.cx + m, b.cy + m, (int) (255 * b.vis));
            }
            final boolean hundido = (pressed & b.bit) != 0;   // todos los botones son bloques
            if (hundido) { c.save(); c.translate(0, b.r * LADO_BLOQUE * PROF_BLOQUE); }   // baja sobre su escalón
            dibujarBoton(c, b);
            if (hundido) c.restore();
            if (capa >= 0) c.restoreToCount(capa);
        }
        float objetivoStick = stickVisible ? 1f : 0f;
        if (stickVis != objetivoStick) {
            stickVis = objetivoStick > stickVis ? Math.min(1f, stickVis + paso) : Math.max(0f, stickVis - paso);
            if (stickVis != objetivoStick) animando = true;
        }
        if (stickVis > 0.01f) {
            int capa = stickVis < 0.99f ? c.saveLayerAlpha(0, 0, getWidth(), getHeight(), (int) (255 * stickVis)) : -1;
            drawLeftStick(c);
            if (capa >= 0) c.restoreToCount(capa);
        }
        if (mostrarFps) dibujarFps(c);
        if (animando) postInvalidateOnAnimation();
        // El lado derecho (cámara; al editar un nivel, giro de objetos) funciona arrastrando, sin joystick visible.
    }

    private static final float FADE_BTN_MS = 150f;
    private long ultimoDibujo = 0;
    private float stickVis = 0f;

    private void dibujarBoton(Canvas c, Btn b) {
        boolean on = (pressed & b.bit) != 0;
        if (GAME_STYLE && drawGameButton(c, b, on)) return;
        dibujarBloque(c, b, on);
        android.graphics.Bitmap icono = b.modoAbanico ? iconosBotones.get(b.label) : null;
        if (icono == null) {
            // Mientras se desvanece, el botón conserva su icono: si no, al cambiar de pantalla (p. ej. al salir de la
            // personalización) saldrían un momento las letras de LT y RT.
            Drawable vec;
            if ((b.bit & visibleBits) != 0 || b.vis <= 0.01f) { vec = iconoVectorial(b); b.vecUltimo = vec; }
            else vec = b.vecUltimo;
            if (vec != null) {
                int m = (int) (b.r * 0.62f);
                vec.setBounds((int) b.cx - m, (int) b.cy - m, (int) b.cx + m, (int) b.cy + m);
                vec.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
                vec.draw(c);
                if (b.bit != START && b.bit != LB && b.bit != BACK) letraEsquina(c, b, on);
                return;
            }
        }
        if (icono != null) {
            float m = b.r * 0.72f;
            rIcono.set(b.cx - m, b.cy - m, b.cx + m, b.cy + m);
            pIcono.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
            c.drawBitmap(icono, null, rIcono, pIcono);
            // Letra pequeña en la esquina, para relacionarla con los avisos del juego ("pulsa X").
            float ts = b.r * 0.36f;
            text.setTextSize(ts);
            textEdge.setTextSize(ts);
            text.setColor(Color.WHITE);
            text.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
            float lx = b.cx + b.r * 0.62f, ly = b.cy + b.r * 0.80f;
            c.drawText(b.label, lx, ly, textEdge);
            c.drawText(b.label, lx, ly, text);
            return;
        }
        int alpha = CARDBOARD ? (on ? 255 : 225) : (on ? ICON_ALPHA_DOWN : ICON_ALPHA);
        final boolean visible = (b.bit & visibleBits) != 0;
        final boolean skip = false;   // saltar ahora es un icono (ic_btn_saltar)
        final boolean textoLB = visible && b.bit == LB && gameContext != CTX_GAME;
        if (b.drawable != null && !skip && !textoLB) {
            int half = (int) (b.r * 0.58f);
            b.drawable.setBounds((int) b.cx - half, (int) b.cy - half, (int) b.cx + half, (int) b.cy + half);
            b.drawable.setAlpha(alpha);
            b.drawable.draw(c);
        } else {
            final String etiqueta = skip ? "Skip" : (textoLB ? "LB" : b.label);
            text.setTextSize(b.r * (etiqueta.length() > 2 ? 0.55f : 0.85f));
            text.setAlpha(alpha);
            float ty = b.cy + text.getTextSize() * 0.35f;
            if (CARDBOARD) {
                textEdge.setTextSize(b.r * 0.85f);
                textEdge.setStrokeWidth(b.r * 0.14f);
                textEdge.setAlpha(alpha);
                c.drawText(etiqueta, b.cx, ty, textEdge);
            }
            c.drawText(etiqueta, b.cx, ty, text);
        }
    }

    // ---- Vibración al tocar ----
    // A: clic nítido. X: clic medio (ataca, desliza y empuja: se usa mucho). B: golpe. Pausa y gema: toque suave.
    // Solo en la partida; en el resto de pantallas, un clic simple.
    // RT mantenido: continua suave. LT mantenido: continua algo más notoria. Y mantenido (explotar):
    // crece 1 s, se mantiene hasta los 2 s, termina con un golpe algo más fuerte y se detiene. Un clic interrumpe un instante
    // la vibración mantenida, que se reanuda justo después donde iba.
    private android.os.Vibrator vibrador;
    private boolean vibrarAlTocar = true;
    private float vibracionNivel = 1f;
    private int ultimosVibrados = 0;
    private long yDesde = 0;         // cuándo se pulsó Y (0 = no está pulsada)
    private int mantenido = 0;       // efecto mantenido en marcha: 0 ninguno, 1 RT, 2 LT, 3 explosión
    private static final long EXPLOSION_MS = 1350, EXPLOSION_SUBIDA_MS = 750;

    private android.os.Vibrator vibrador() {
        if (vibrador == null) {
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                android.os.VibratorManager vm = (android.os.VibratorManager)
                        getContext().getSystemService(android.content.Context.VIBRATOR_MANAGER_SERVICE);
                vibrador = vm != null ? vm.getDefaultVibrator() : null;
            } else {
                vibrador = (android.os.Vibrator) getContext().getSystemService(android.content.Context.VIBRATOR_SERVICE);
            }
        }
        return (vibrador != null && vibrador.hasVibrator()) ? vibrador : null;
    }

    private int amplitud(int base) {
        return Math.max(1, Math.min(255, Math.round(base * vibracionNivel)));
    }

    private void vibrarNuevos(int bits) {
        int nuevos = bits & ~ultimosVibrados;
        int soltados = ultimosVibrados & ~bits;
        ultimosVibrados = bits;
        if (!vibrarAlTocar || (nuevos == 0 && soltados == 0)) return;
        long ahora = android.os.SystemClock.uptimeMillis();
        boolean enEditor = false;
        try { enEditor = nativeEnEditor(); } catch (UnsatisfiedLinkError e) { }
        if (gameContext != CTX_GAME || enEditor) {
            // Fuera de la partida y la tienda, o en el editor de niveles: un clic simple.
            yDesde = 0;
            if (mantenido != 0) actualizarMantenido(0);
            if (nuevos != 0)
                efecto(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, android.os.VibrationEffect.EFFECT_CLICK, 0.7f);
            return;
        }
        if ((soltados & Y) != 0) yDesde = 0;

        boolean clic = false;
        if ((nuevos & X) != 0) {   // A no: el salto vibra por su sonido (vibrarEvento 15)
            clic = efecto(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, android.os.VibrationEffect.EFFECT_CLICK, 0.55f);
        } else if ((nuevos & B) != 0) {   // B: un golpe, más que A y X pero sin ser brusco
            clic = efecto(android.os.VibrationEffect.Composition.PRIMITIVE_THUD, android.os.VibrationEffect.EFFECT_HEAVY_CLICK, 0.6f);
        } else if ((nuevos & RT) != 0) {   // RT: un clic al pulsar (se mantiene mucho para agarrarse)
            clic = efecto(android.os.VibrationEffect.Composition.PRIMITIVE_CLICK, android.os.VibrationEffect.EFFECT_CLICK, 0.65f);
        } else if ((nuevos & (START | LB | Y)) != 0) {   // Y: toque; la explosión la empieza el redoble
            clic = efecto(android.os.VibrationEffect.Composition.PRIMITIVE_TICK, android.os.VibrationEffect.EFFECT_TICK, 1f);
        }
        if (clic) {
            mantenido = 0;   // el clic ha sustituido la vibración mantenida: reanudarla después
            postDelayed(() -> actualizarMantenido(ultimosVibrados), 60);
        } else {
            actualizarMantenido(bits);
        }
    }

    /** Pone en marcha (o detiene) la vibración del botón mantenido de más prioridad: Y > LT > RT. */
    private void actualizarMantenido(int bits) {
        android.os.Vibrator v = vibrador();
        if (v == null || !vibrarAlTocar) return;
        long ahora = android.os.SystemClock.uptimeMillis();
        int quiero = ((bits & Y) != 0 && yDesde != 0) ? 3 : (bits & LT) != 0 ? 2 : 0;
        if (quiero == 3 && ahora - yDesde >= EXPLOSION_MS + 200) quiero = 0;   // ya explotó
        if (quiero == mantenido && quiero != 3) return;
        if (quiero == 3 && mantenido == 3) return;
        mantenido = quiero;
        try {
            if (quiero == 0) {
                v.cancel();
            } else if (quiero == 3) {
                // Explosión: lo que quede de los 3 s, creciendo en pasos de 100 ms, y un golpe final.
                long pasado = Math.max(0, ahora - yDesde);
                int pasos = (int) Math.max(1, (EXPLOSION_MS - pasado) / 100);
                long[] tiempos = new long[pasos + 1];
                int[] amps = new int[pasos + 1];
                for (int i = 0; i < pasos; i++) {
                    float f = Math.min(1f, (pasado + i * 100f) / EXPLOSION_SUBIDA_MS);
                    tiempos[i] = 100;
                    amps[i] = amplitud((int) (15 + 70 * f));
                }
                tiempos[pasos] = 1;   // el golpe final lo da el sonido de la explosión (vibrarEvento 6)
                amps[pasos] = 0;
                v.vibrate(android.os.VibrationEffect.createWaveform(tiempos, amps, -1));
            } else {
                // Continua mientras se mantenga: RT suave, LT algo más notoria.
                int a = amplitud(quiero == 2 ? 18 : 12);
                v.vibrate(android.os.VibrationEffect.createWaveform(new long[] {1000}, new int[] {a}, 0));
            }
        } catch (RuntimeException ignorada) {
            // Sin vibración en este dispositivo.
        }
    }

    /** Efecto corto; devuelve true si se ha reproducido. */
    private boolean efecto(int primitiva, int predefinido, float fuerza) {
        android.os.Vibrator v = vibrador();
        if (v == null) return false;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30 && v.areAllPrimitivesSupported(primitiva)) {
                v.vibrate(android.os.VibrationEffect.startComposition()
                        .addPrimitive(primitiva, Math.max(0.05f, fuerza * vibracionNivel)).compose());
            } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                v.vibrate(android.os.VibrationEffect.createPredefined(predefinido));
            } else {
                v.vibrate(android.os.VibrationEffect.createOneShot(15, amplitud((int) (255 * fuerza))));
            }
            return true;
        } catch (RuntimeException ignorada) {
            return false;
        }
    }

    private void dibujarFps(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        if (fpsTexto == null) {
            fpsTexto = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            fpsTexto.setColor(0xFFF6F6F6);
            fpsTexto.setTextSize(12 * d);
            fpsTexto.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            fpsFondo = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            fpsFondo.setColor(0xB31E2127);
        }
        String t = Math.round(fpsX10 / 10f) + " fps";
        float x = 12 * d, y = 12 * d, w = fpsTexto.measureText(t) + 16 * d, h = 22 * d;
        c.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, fpsFondo);
        c.drawText(t, x + 8 * d, y + h / 2 + fpsTexto.getTextSize() * 0.35f, fpsTexto);
    }

    // ---- Cruceta (Ajustes > Controles > Movimiento) ----
    // 4 direcciones (el juego no tiene movimientos diagonales): gana el eje con más desplazamiento, con
    // una zona muerta en el centro. Se puede deslizar el pulgar sin levantarlo.
    private float[] moverCruceta(float x, float y) {
        float dx = x - left.homeX, dy = y - left.homeY;
        if (Math.hypot(dx, dy) < stickR * 0.25f) {
            crucetaX = crucetaY = 0;
        } else if (Math.abs(dx) >= Math.abs(dy)) {   // 4 direcciones: gana el eje con más desplazamiento
            crucetaX = dx > 0 ? 1 : -1;
            crucetaY = 0;
        } else {
            crucetaX = 0;
            crucetaY = dy < 0 ? 1 : -1;            // en pantalla, Y crece hacia abajo
        }
        return new float[] {crucetaX, crucetaY};
    }

    private final Path crucetaForma = new Path(), crucetaFlecha = new Path();

    /** Cruz con las esquinas exteriores redondeadas (r) y los rincones interiores suavizados (ri). */
    private static void formaCruz(Path p, float cx, float cy, float a, float l, float r, float ri) {
        p.reset();
        p.moveTo(cx - a, cy - l + r);
        p.quadTo(cx - a, cy - l, cx - a + r, cy - l);
        p.lineTo(cx + a - r, cy - l);
        p.quadTo(cx + a, cy - l, cx + a, cy - l + r);
        p.lineTo(cx + a, cy - a - ri);
        p.quadTo(cx + a, cy - a, cx + a + ri, cy - a);
        p.lineTo(cx + l - r, cy - a);
        p.quadTo(cx + l, cy - a, cx + l, cy - a + r);
        p.lineTo(cx + l, cy + a - r);
        p.quadTo(cx + l, cy + a, cx + l - r, cy + a);
        p.lineTo(cx + a + ri, cy + a);
        p.quadTo(cx + a, cy + a, cx + a, cy + a + ri);
        p.lineTo(cx + a, cy + l - r);
        p.quadTo(cx + a, cy + l, cx + a - r, cy + l);
        p.lineTo(cx - a + r, cy + l);
        p.quadTo(cx - a, cy + l, cx - a, cy + l - r);
        p.lineTo(cx - a, cy + a + ri);
        p.quadTo(cx - a, cy + a, cx - a - ri, cy + a);
        p.lineTo(cx - l + r, cy + a);
        p.quadTo(cx - l, cy + a, cx - l, cy + a - r);
        p.lineTo(cx - l, cy - a + r);
        p.quadTo(cx - l, cy - a, cx - l + r, cy - a);
        p.lineTo(cx - a - ri, cy - a);
        p.quadTo(cx - a, cy - a, cx - a, cy - a - ri);
        p.close();
    }

    // Zona de toque del joystick / cruceta: un círculo alrededor de su posición de reposo (antes, casi
    // toda la mitad izquierda). La cruceta, un poco más que su tamaño; el joystick flotante, algo más.
    private static final float ZONA_CRUCETA = 1.5f;    // en radios del joystick (la cruz mide 1,04)
    private static final float ZONA_JOYSTICK = 2.0f;

    private boolean enZonaIzquierda(float x, float y) {
        float zona = stickR * (cruceta ? ZONA_CRUCETA : ZONA_JOYSTICK);
        return Math.hypot(x - left.homeX, y - left.homeY) <= zona;
    }

    private void dibujarCruceta(Canvas c) {
        final float cx = left.homeX, cy = left.homeY;
        final float largo = stickR * 1.04f, ancho = stickR * 0.32f;
        final boolean activa = left.pointer != -1;
        final boolean arriba = activa && crucetaY > 0, abajo = activa && crucetaY < 0;
        final boolean izquierda = activa && crucetaX < 0, derecha = activa && crucetaX > 0;
        formaCruz(crucetaForma, cx, cy, ancho, largo, ancho * 0.47f, ancho * 0.26f);
        final boolean pulsada = arriba || abajo || izquierda || derecha;
        final float prof = stickR * PROF_STICK;
        profCruceta = 0f;   // BBT_CRUCETA_3D: las flechas ya se mueven con la cruz entera
        // Escalón bajo la cruz (fijo: la cruz se inclina encima de él).
        c.save();
        c.clipOutPath(crucetaForma);
        c.translate(0, prof);
        fill.setColor(ESTANTE);
        fill.setAlpha(ESTANTE_ALPHA);
        c.drawPath(crucetaForma, fill);
        c.restore();
        // Inclinación 3D: el lado pulsado se aleja y el contrario se acerca; además, la cruz baja un poco.
        camaraCruceta.save();
        if (arriba) camaraCruceta.rotateX(INCLINACION_CRUCETA);
        else if (abajo) camaraCruceta.rotateX(-INCLINACION_CRUCETA);
        else if (izquierda) camaraCruceta.rotateY(-INCLINACION_CRUCETA);
        else if (derecha) camaraCruceta.rotateY(INCLINACION_CRUCETA);
        camaraCruceta.getMatrix(matrizCruceta);
        camaraCruceta.restore();
        matrizCruceta.preTranslate(-cx, -cy);
        matrizCruceta.postTranslate(cx, cy + (pulsada ? prof * 0.6f : 0f));
        c.save();
        c.concat(matrizCruceta);
        fill.setColor(FILL);
        fill.setAlpha(FILL_ALPHA);
        c.drawPath(crucetaForma, fill);
        if (pulsada) {   // el brazo pulsado, con el gris más claro de un botón pulsado
            c.save();
            if (arriba) c.clipRect(cx - largo, cy - largo - 1, cx + largo, cy - ancho);
            else if (abajo) c.clipRect(cx - largo, cy + ancho, cx + largo, cy + largo + 1);
            else if (izquierda) c.clipRect(cx - largo - 1, cy - largo, cx - ancho, cy + largo);
            else c.clipRect(cx + ancho, cy - largo, cx + largo + 1, cy + largo);
            fill.setColor(FILL_DOWN);
            fill.setAlpha(FILL_ALPHA_DOWN);
            c.drawPath(crucetaForma, fill);
            c.restore();
        }
        outline.setColor(ORO);
        outline.setAlpha(pulsada ? ORO_ALPHA_DOWN : ORO_ALPHA);
        c.drawPath(crucetaForma, outline);
        // Círculo hundido en el centro.
        final float rc = ancho * 0.58f;
        fill.setColor(EDGE);
        fill.setAlpha(115);
        c.drawCircle(cx, cy, rc, fill);
        float grosor = outline.getStrokeWidth();
        outline.setStrokeWidth(grosor * 0.67f);
        c.drawCircle(cx, cy, rc, outline);
        outline.setStrokeWidth(grosor);
        // Flechas: la del brazo pulsado, más opaca (como el icono de un botón pulsado).
        final float punta = largo * 0.88f, base = largo * 0.60f, mitad = ancho * 0.38f;
        fill.setColor(Color.WHITE);
        flecha(c, arriba, cx, cy - punta, cx + mitad, cy - base, cx - mitad, cy - base);
        flecha(c, abajo, cx, cy + punta, cx + mitad, cy + base, cx - mitad, cy + base);
        flecha(c, izquierda, cx - punta, cy, cx - base, cy - mitad, cx - base, cy + mitad);
        flecha(c, derecha, cx + punta, cy, cx + base, cy - mitad, cx + base, cy + mitad);
        c.restore();   // fin de la inclinación de la cruz
    }

    private float profCruceta = 0f;
    private static final float INCLINACION_CRUCETA = 9f;   // grados (si se inclina al revés, cambiar el signo)
    private final android.graphics.Camera camaraCruceta = new android.graphics.Camera();
    private final android.graphics.Matrix matrizCruceta = new android.graphics.Matrix();

    private void flecha(Canvas c, boolean on, float x0, float y0, float x1, float y1, float x2, float y2) {
        if (on) { y0 += profCruceta; y1 += profCruceta; y2 += profCruceta; }   // la flecha baja con su brazo
        crucetaFlecha.reset();
        crucetaFlecha.moveTo(x0, y0);
        crucetaFlecha.lineTo(x1, y1);
        crucetaFlecha.lineTo(x2, y2);
        crucetaFlecha.close();
        fill.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
        c.drawPath(crucetaFlecha, fill);
    }

    // ---- BBT: stick derecho al editar un nivel (gira los objetos) ----
    // Invisible, como la cámara en la partida, pero con otra respuesta: en vez de un valor analógico
    // (que con poca sensibilidad puede no llegar al umbral del juego y con mucha gira sin querer), da el
    // stick a fondo en 4 direcciones en cuanto el dedo recorre GIRO_UMBRAL, como un golpe de stick en el
    // mando. Para volver a girar se regresa hacia el punto de partida (o se levanta el dedo) y se repite.
    private static final float GIRO_MARGEN = 2.0f;       // sin giro a menos de 2 radios de un botón visible
    private static final float GIRO_UMBRAL = 0.35f;      // recorrido para girar, en radios del joystick
    private static final float GIRO_SOLTAR = 0.6f;       // vuelve al centro por debajo del 60% del umbral
    private static final float GIRO_CAMBIO_EJE = 1.5f;   // cambia de eje si el otro es 1,5 veces mayor (~56°)
    private static final float GIRO_SEGUIR = 0.6f;       // la base sigue al dedo a esta distancia (en radios)
    private int giroX = 0, giroY = 0;                    // dirección del giro (-1, 0, 1; Y hacia arriba)

    /** Editando un nivel (no probándolo): el stick derecho gira objetos en vez de mover la cámara. */
    private boolean editandoConGiro() {
        return editandoNivel && gameContext == CTX_GAME;
    }

    /** ¿Está el toque en la zona de algún botón visible (con margen)? Ahí no empieza el giro. */
    private boolean cercaDeBoton(float x, float y) {
        for (Btn b : btns) {
            if ((b.bit & visibleBits) == 0) continue;
            if (b.bit == LB && editandoNivel && gameContext == CTX_GAME) continue;   // gema oculta al editar
            if (Math.hypot(x - b.cx, y - b.cy) < b.r * GIRO_MARGEN) return true;
        }
        return false;
    }

    private float[] moverGiro(float x, float y) {
        float dx = x - right.baseX, dy = y - right.baseY;
        float len = (float) Math.hypot(dx, dy);
        // La base sigue al dedo si se aleja más de GIRO_SEGUIR radios: para volver al centro (y girar otra
        // vez) basta con retroceder un poco, sin desandar todo el arrastre.
        final float seguir = stickR * GIRO_SEGUIR;
        if (len > seguir) {
            right.baseX = x - dx / len * seguir;
            right.baseY = y - dy / len * seguir;
            dx = x - right.baseX;
            dy = y - right.baseY;
            len = seguir;
        }
        right.knobX = x;
        right.knobY = y;
        int nx = 0, ny = 0;
        if (len >= stickR * GIRO_UMBRAL * GIRO_SOLTAR) {
            final float ax = Math.abs(dx), ay = Math.abs(dy);
            // Histéresis: se mantiene el eje actual hasta que el otro domine con claridad, para que un
            // arrastre algo torcido no salte de una dirección a otra.
            final boolean horizontal = giroX != 0 ? ay <= ax * GIRO_CAMBIO_EJE
                                     : giroY != 0 ? ax > ay * GIRO_CAMBIO_EJE
                                     : ax >= ay;
            final int cx = horizontal ? (dx > 0 ? 1 : -1) : 0;
            final int cy = horizontal ? 0 : (dy < 0 ? 1 : -1);   // en pantalla, Y crece hacia abajo
            // La dirección en curso se mantiene hasta bajar de GIRO_SOLTAR; una dirección nueva (también
            // al invertir de golpe) necesita el recorrido completo.
            if ((cx == giroX && cy == giroY) || len >= stickR * GIRO_UMBRAL) { nx = cx; ny = cy; }
        }
        if ((nx != 0 || ny != 0) && (nx != giroX || ny != giroY) && vibrarAlTocar) {
            // Un toque suave por cada giro, para notarlo sin mirar el stick (que no se ve).
            efecto(android.os.VibrationEffect.Composition.PRIMITIVE_TICK, android.os.VibrationEffect.EFFECT_TICK, 0.8f);
        }
        giroX = nx;
        giroY = ny;
        return new float[] {nx, ny};
    }

    /** El juego ha empezado la explosión con Y (suena el redoble): vibración creciente si la Y sigue pulsada. */
    public void empezarExplosion() {
        post(() -> {
            if (!vibrarAlTocar || (ultimosVibrados & Y) == 0) return;
            yDesde = android.os.SystemClock.uptimeMillis();
            mantenido = 0;
            actualizarMantenido(ultimosVibrados);
        });
    }

    @Override
    public void draw(Canvas c) {
        super.draw(c);
    }

    /** Dirección del texto de cada botón: 0 izquierda, 1 derecha, 2 abajo, 3 arriba. */
    private int lado(String etiqueta) {
        boolean abanico = !disposicionClasica;
        switch (etiqueta) {
            case "A": return 2;
            case "B": return abanico ? 0 : 2;
            case "X": return 0;
            case "Y": return abanico ? 1 : 3;
            case "RT": return 0;
            default: return 1;   // LT
        }
    }

    // ---- BBT: iconos vectoriales de los menús y del editor (en todas las versiones) ----
    private Drawable vAceptar, vVolver, vBorrar, vSubir, vColocar, vBorrarBloque, vAlejar, vAcercar, vBloque,
            vBloqueAlt, vConsejos, vIzquierda, vDerecha, vControles;
    private boolean vectoresCargados = false;
    // Menús del editor donde X borra e Y sube (se reconocerán por su pantalla; de momento, desactivado).
    private boolean menuEditorNiveles = false;

    private Drawable vector(int id) {
        Drawable d = getContext().getDrawable(id);
        return d != null ? d.mutate() : null;
    }

    private void cargarVectores() {
        vectoresCargados = true;
        vAceptar = vector(R.drawable.ic_bbt_aceptar);
        vVolver = vector(R.drawable.ic_bbt_volver);
        vBorrar = vector(R.drawable.ic_bbt_borrar);
        vSubir = vector(R.drawable.ic_bbt_subir);
        vColocar = vector(R.drawable.ic_bbt_colocar);
        vBorrarBloque = vector(R.drawable.ic_bbt_borrar_bloque);
        vAlejar = vector(R.drawable.ic_bbt_alejar);
        vAcercar = vector(R.drawable.ic_bbt_acercar);
        vBloque = vector(R.drawable.ic_bbt_bloque);
        vBloqueAlt = vector(R.drawable.ic_bbt_bloque_alt);
        vConsejos = vector(R.drawable.ic_bbt_consejos);
        vIzquierda = vector(R.drawable.ic_bbt_izquierda);
        vDerecha = vector(R.drawable.ic_bbt_derecha);
        vControles = vector(R.drawable.ic_bbt_controles);
    }

    /** Icono de cada botón según la pantalla; null = su letra (o el dibujo de siempre). */
    private Drawable vExpulsar;   // RB del lobby del anfitrión (LAN)

    private Drawable iconoVectorial(Btn b) {
        if (gameContext == CTX_RESULTADOS && b.bit == Y && iconoReiniciar != null) return iconoReiniciar;   // resultados: reiniciar
        if (!vectoresCargados) cargarVectores();
        // Editando un nivel (en el editor y con la situación de juego).
        if (editandoNivel && gameContext == CTX_GAME) {
            if (b.bit == BACK) return vConsejos;
            switch (b.label) {
                case "A": return vColocar;
                case "B": return vBorrarBloque;
                case "X": return vAcercar;
                case "Y": return vAlejar;
                case "LT": return vBloqueAlt;
                case "RT": return vBloque;
                default: return null;
            }
        }
        if (gameContext == CTX_GAME) return null;   // partida sin siluetas (APK público): letras
        // Personalización del personaje: LT y RT cambian de opción.
        if (gameContext == CTX_CUSTOM || gameContext == CTX_SALA || gameContext == CTX_SALA_INVITADO) {
            if (b.label.equals("LT")) return vIzquierda;
            if (b.label.equals("RT")) return vDerecha;
        }
        // Lobby del anfitrión (LAN): LB muestra los controles (como en el editor) y RB expulsa al jugador elegido.
        if (gameContext == CTX_SALA) {
            if (b.bit == LB) return vControles;
            if (b.bit == RB) {
                if (vExpulsar == null) vExpulsar = getContext().getDrawable(R.drawable.ic_btn_expulsar);
                return vExpulsar;
            }
        }
        // Menús del editor: la LB muestra los botones.
        if (editandoNivel && b.bit == LB) return vControles;
        // Menús (y menús del editor, donde X borra e Y sube).
        switch (b.label) {
            case "A": return vAceptar;
            case "B": return vVolver;
            case "X": return editandoNivel ? vBorrar : null;
            case "Y": return editandoNivel ? vSubir : null;
            default: return null;
        }
    }

    /** Letra pequeña en la esquina del icono, para relacionarla con los avisos del juego. */
    private void letraEsquina(Canvas c, Btn b, boolean on) {
        float ts = b.r * 0.36f;
        text.setTextSize(ts);
        textEdge.setTextSize(ts);
        text.setColor(Color.WHITE);
        text.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
        float lx = b.cx + b.r * 0.62f, ly = b.cy + b.r * 0.80f;
        c.drawText(b.label, lx, ly, textEdge);
        c.drawText(b.label, lx, ly, text);
    }

    private int ultimoCtxDibujado = -1;
    private boolean ultimoEdDibujado = false;
}
