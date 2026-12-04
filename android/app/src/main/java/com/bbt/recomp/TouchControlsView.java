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
 *  cámara por arrastre a la derecha, botones grises semitransparentes.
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
    static final int CTX_GAME = 0, CTX_MENU = 1, CTX_PAUSE = 2, CTX_CUSTOM = 3, CTX_CUTSCENE = 4, CTX_TITLE = 5, CTX_NONE = 6, CTX_EDITOR = 7, CTX_MAIN = 8;
    private int gameContext = CTX_NONE;
    private int candidate = CTX_NONE;
    private long candidateSince = 0;
    private int visibleBits = 0;                  // botones visibles en la situación actual
    private boolean stickVisible = false, cameraEnabled = false;
    private final Runnable pollContext = new Runnable() {
        @Override public void run() {
            int c;
            try { c = nativeGetContext(); } catch (UnsatisfiedLinkError e) { c = CTX_GAME; }
            // Margen de estabilidad: la nueva situación debe durar un tiempo antes de cambiar.
            // Pausa -> partida: 150 ms (reanudar rápido). Menú -> partida: 500 ms (transiciones).
            // Hacia cualquier otra situación: 300 ms (ignorar destellos breves).
            long ahora = android.os.SystemClock.uptimeMillis();
            if (c != candidate) { candidate = c; candidateSince = ahora; }
            long umbral = (c == CTX_PAUSE) ? 80                                   // entrar en la pausa
                        : (c != CTX_GAME) ? 150
                        : ((gameContext == CTX_PAUSE || gameContext == CTX_EDITOR || gameContext == CTX_CUTSCENE) ? 80 : 300);               // salir de la pausa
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
            case CTX_CUTSCENE: bits = START; stick = false; break;
            case CTX_TITLE:    bits = START; stick = false; break;   // tres rayas, no "Skip"
            case CTX_NONE:     bits = 0; stick = false; break;       // logos: sin botones
            default:           bits = ~0; camera = true; break;
        }
        int hidden = visibleBits & ~bits;
        visibleBits = bits;
        stickVisible = stick;
        cameraEnabled = camera;
        if ((pressed & hidden) != 0 || (!stick && left.pointer != -1)) releaseAll();
        placeStart();
        android.util.Log.i("BBT", "Situación del juego: " + c);
        invalidate();
    }

    // ---- Estilo: gris oscuro semitransparente con contorno gris más oscuro ----
    private static final int FILL = 0xFF4A4A4A, FILL_DOWN = 0xFF6A6A6A, EDGE = 0xFF2A2A2A;
    private static final int FILL_ALPHA = 140, FILL_ALPHA_DOWN = 190, EDGE_ALPHA = 170;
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
    };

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
        for (Btn b : btns) {
            b.cx = w * b.ax + h * b.ox; b.cy = h * b.fy; b.r = h * b.fr * escala;
            if (b.icon != 0 && b.drawable == null) b.drawable = getContext().getDrawable(b.icon).mutate();
        }
        placeStart();
        stickR = h * 0.16f * escala;
        outline.setStrokeWidth(h * (CARDBOARD ? 0.009f : 0.006f));
        left.homeX = h * 0.42f;
        left.homeY = h * 0.70f;
        left.rest();
    }

    private Btn hit(float x, float y) {
        Btn best = null; float bestD = Float.MAX_VALUE;
        for (Btn b : btns) {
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
                if (stickVisible && left.pointer == -1 && x < w * 0.4f && y > h * 0.35f) { start(left, id, x, y); if (joystickFijo || cruceta) { left.baseX = left.homeX; left.baseY = left.homeY; } }
                else if (cameraEnabled && right.pointer == -1 && x > w * 0.5f) start(right, id, x, y);
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            left.pointer = right.pointer = -1;
            left.rest();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(idx);
            if (id == left.pointer) { left.pointer = -1; left.rest(); crucetaX = crucetaY = 0; }
            if (id == right.pointer) right.pointer = -1;
        }

        int bits = 0; float lx = 0, ly = 0, rx = 0, ry = 0;
        boolean lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
        for (int i = 0; i < e.getPointerCount() && action != MotionEvent.ACTION_CANCEL; i++) {
            if (lifting && i == idx) continue;
            int id = e.getPointerId(i);
            float x = e.getX(i), y = e.getY(i);
            if (id == left.pointer) { float[] v = cruceta ? moverCruceta(x, y) : move(left, x, y); lx = v[0]; ly = v[1]; }
            else if (id == right.pointer) {
                float[] v = move(right, x, y);
                rx = Math.max(-1f, Math.min(1f, v[0] * camaraSens));
                ry = Math.max(-1f, Math.min(1f, v[1] * camaraSens));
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
            outline.setColor(EDGE);
            outline.setAlpha(EDGE_ALPHA);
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
        if (!b.label.equals("LT") && !b.label.equals("RT")) return false;
        drawTriggerTag(c, b, on);
        return true;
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


    private void drawLeftStick(Canvas c) {
        if (cruceta) { dibujarCruceta(c); return; }
        boolean active = left.pointer != -1;
        flatCircle(c, left.baseX, left.baseY, stickR, false, 0.7f);
        flatCircle(c, left.knobX, left.knobY, stickR * 0.45f, active, 1f);
    }

    @Override
    protected void onDraw(Canvas c) {
        // Aparición y desaparición con desvanecimiento (FADE_BTN_MS) al cambiar los botones visibles.
        long ahora = android.os.SystemClock.uptimeMillis();
        long dt = ultimoDibujo == 0 ? 16 : Math.min(32, ahora - ultimoDibujo);
        ultimoDibujo = ahora;
        float paso = dt / FADE_BTN_MS;
        boolean animando = false;
        for (Btn b : btns) {
            float objetivo = (b.bit & visibleBits) != 0 ? 1f : 0f;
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
            dibujarBoton(c, b);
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
        // El lado derecho (cámara) funciona arrastrando, sin joystick visible.
    }

    private static final float FADE_BTN_MS = 150f;
    private long ultimoDibujo = 0;
    private float stickVis = 0f;

    private void dibujarBoton(Canvas c, Btn b) {
        boolean on = (pressed & b.bit) != 0;
        if (GAME_STYLE && drawGameButton(c, b, on)) return;
        flatCircle(c, b.cx, b.cy, b.r, on, 1f);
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

    private void dibujarCruceta(Canvas c) {
        final float cx = left.homeX, cy = left.homeY;
        final float largo = stickR * 1.04f, ancho = stickR * 0.32f, rad = stickR * 0.065f;   // 10% más pequeña
        final boolean activa = left.pointer != -1;
        // Cruz: dos barras que se cruzan.
        fill.setColor(FILL);
        fill.setAlpha(FILL_ALPHA);
        rect.set(cx - ancho, cy - largo, cx + ancho, cy + largo);
        c.drawRoundRect(rect, rad, rad, fill);
        rect.set(cx - largo, cy - ancho, cx + largo, cy + ancho);
        c.drawRoundRect(rect, rad, rad, fill);
        // Brazos pulsados, iluminados.
        if (activa) {
            fill.setColor(FILL_DOWN);
            fill.setAlpha(FILL_ALPHA_DOWN);
            if (crucetaY > 0) { rect.set(cx - ancho, cy - largo, cx + ancho, cy - ancho); c.drawRoundRect(rect, rad, rad, fill); }
            if (crucetaY < 0) { rect.set(cx - ancho, cy + ancho, cx + ancho, cy + largo); c.drawRoundRect(rect, rad, rad, fill); }
            if (crucetaX < 0) { rect.set(cx - largo, cy - ancho, cx - ancho, cy + ancho); c.drawRoundRect(rect, rad, rad, fill); }
            if (crucetaX > 0) { rect.set(cx + ancho, cy - ancho, cx + largo, cy + ancho); c.drawRoundRect(rect, rad, rad, fill); }
        }
        // Contorno de la cruz.
        Path cruz = new Path();
        cruz.addRect(cx - ancho, cy - largo, cx + ancho, cy + largo, Path.Direction.CW);
        Path horizontal = new Path();
        horizontal.addRect(cx - largo, cy - ancho, cx + largo, cy + ancho, Path.Direction.CW);
        cruz.op(horizontal, Path.Op.UNION);
        outline.setColor(EDGE);
        outline.setAlpha(EDGE_ALPHA);
        c.drawPath(cruz, outline);
        // Flechas.
        fill.setColor(Color.WHITE);
        fill.setAlpha(ICON_ALPHA);
        final float punta = largo * 0.88f, base = largo * 0.60f, mitad = ancho * 0.38f;
        Path flecha = new Path();
        flecha.moveTo(cx, cy - punta); flecha.lineTo(cx + mitad, cy - base); flecha.lineTo(cx - mitad, cy - base); flecha.close();
        flecha.moveTo(cx, cy + punta); flecha.lineTo(cx + mitad, cy + base); flecha.lineTo(cx - mitad, cy + base); flecha.close();
        flecha.moveTo(cx - punta, cy); flecha.lineTo(cx - base, cy - mitad); flecha.lineTo(cx - base, cy + mitad); flecha.close();
        flecha.moveTo(cx + punta, cy); flecha.lineTo(cx + base, cy - mitad); flecha.lineTo(cx + base, cy + mitad); flecha.close();
        c.drawPath(flecha, fill);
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
}
