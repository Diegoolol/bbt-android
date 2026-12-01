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

    // ---- Situación del juego (la detecta C++): qué controles mostrar ----
    static final int CTX_GAME = 0, CTX_MENU = 1, CTX_PAUSE = 2, CTX_CUSTOM = 3, CTX_CUTSCENE = 4, CTX_TITLE = 5, CTX_NONE = 6;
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
                        : (c != CTX_GAME) ? 300
                        : (gameContext == CTX_PAUSE ? 80 : 500);               // salir de la pausa
            if (ahora - candidateSince >= umbral) applyContext(c);
            postDelayed(this, 50);
        }
    };

    private void applyContext(int c) {
        if (c == gameContext) return;
        gameContext = c;
        int bits;
        boolean stick = true, camera = false;
        switch (c) {
            case CTX_MENU:     bits = A | B; break;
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
        android.util.Log.i("BBT", "Situación del juego: " + c);
        invalidate();
    }

    // ---- Estilo: gris oscuro semitransparente con contorno gris más oscuro ----
    private static final int FILL = 0xFF4A4A4A, FILL_DOWN = 0xFF6A6A6A, EDGE = 0xFF2A2A2A;
    private static final int FILL_ALPHA = 140, FILL_ALPHA_DOWN = 190, EDGE_ALPHA = 200;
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
        new Btn("A", A, 1f, -0.30f, 0.82f, 0.078f, 0),
        new Btn("X", X, 1f, -0.44f, 0.68f, 0.078f, 0),
        new Btn("B", B, 1f, -0.16f, 0.68f, 0.078f, 0),
        new Btn("Y", Y, 1f, -0.30f, 0.54f, 0.078f, 0),
        new Btn("RT", RT, 1f, -0.40f, 0.24f, 0.09f, 0),
        new Btn("LT", LT, 0f, 0.40f, 0.24f, 0.09f, 0),
        new Btn("Stats", LB, 0.5f, -0.13f, 0.09f, 0.055f, R.drawable.ic_btn_stats),
        new Btn("Pausa", START, 0.5f, 0f, 0.09f, 0.055f, R.drawable.ic_btn_start),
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
    private static final long IDLE_MS = 12000;
    private static final float IDLE_ALPHA = 0.40f;
    private static final long FADE_MS = 600, WAKE_MS = 120;
    private boolean padMode = false;      // hay un mando conectado
    private boolean hidden = false;       // con mando: invisibles e inactivos
    private boolean swallow = false;      // el toque que los muestra no cuenta como entrada
    private boolean touchActive = false;  // con mando: modo táctil elegido al tocar
    private final Runnable fade = this::onFade;

    private float idleAlpha() { return (padMode && !touchActive) ? 0f : IDLE_ALPHA; }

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
            animate().alpha(1f).setDuration(WAKE_MS).withEndAction(() -> waking = false);
        }
        postDelayed(fade, IDLE_MS);
    }

    /** Suelta todo (al ocultar la capa, p. ej. al usar el mando). */
    public void releaseAll() {
        pressed = 0;
        left.pointer = right.pointer = -1;
        left.rest();
        try { nativeSetTouchState(0, 0, 0, 0, 0); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
    }

    public void setPadMode(boolean on) {
        padMode = on;
        removeCallbacks(fade);
        animate().cancel();
        waking = false;
        if (on) {
            releaseAll();
            setAlpha(0f);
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
        animate().alpha(0f).setDuration(200);
    }

    public TouchControlsView(Context c) {
        super(c);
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

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        for (Btn b : btns) {
            b.cx = w * b.ax + h * b.ox; b.cy = h * b.fy; b.r = h * b.fr;
            if (b.icon != 0 && b.drawable == null) b.drawable = getContext().getDrawable(b.icon).mutate();
        }
        stickR = h * 0.17f;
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
                if (stickVisible && left.pointer == -1 && x < w * 0.4f && y > h * 0.35f) start(left, id, x, y);
                else if (cameraEnabled && right.pointer == -1 && x > w * 0.5f) start(right, id, x, y);
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            left.pointer = right.pointer = -1;
            left.rest();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(idx);
            if (id == left.pointer) { left.pointer = -1; left.rest(); }
            if (id == right.pointer) right.pointer = -1;
        }

        int bits = 0; float lx = 0, ly = 0, rx = 0, ry = 0;
        boolean lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
        for (int i = 0; i < e.getPointerCount() && action != MotionEvent.ACTION_CANCEL; i++) {
            if (lifting && i == idx) continue;
            int id = e.getPointerId(i);
            float x = e.getX(i), y = e.getY(i);
            if (id == left.pointer) { float[] v = move(left, x, y); lx = v[0]; ly = v[1]; }
            else if (id == right.pointer) { float[] v = move(right, x, y); rx = v[0]; ry = v[1]; }
            else { Btn b = hit(x, y); if (b != null) bits |= b.bit; }
        }
        if (lx > 0.5f) bits |= DPAD_RIGHT; else if (lx < -0.5f) bits |= DPAD_LEFT;
        if (ly > 0.5f) bits |= DPAD_UP; else if (ly < -0.5f) bits |= DPAD_DOWN;
        pressed = bits;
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

    /** LT/RT: etiqueta rectangular con los mismos grises planos que el resto de botones. */
    private void drawTriggerTag(Canvas c, Btn b, boolean on) {
        final float w = b.r * 1.35f, h = b.r * 1.6f, rad = b.r * 0.28f;
        rect.set(b.cx - w / 2, b.cy - h / 2, b.cx + w / 2, b.cy + h / 2);
        fill.setColor(on ? FILL_DOWN : FILL);
        fill.setAlpha(on ? FILL_ALPHA_DOWN : FILL_ALPHA);
        c.drawRoundRect(rect, rad, rad, fill);
        outline.setColor(EDGE);
        outline.setAlpha(EDGE_ALPHA);
        c.drawRoundRect(rect, rad, rad, outline);
        float size = b.r * 0.78f;
        text.setTextSize(size);
        text.setColor(Color.WHITE);
        text.setAlpha(on ? ICON_ALPHA_DOWN : ICON_ALPHA);
        c.drawText(b.label, b.cx, b.cy + size * 0.35f, text);
    }

    private void drawLeftStick(Canvas c) {
        boolean active = left.pointer != -1;
        flatCircle(c, left.baseX, left.baseY, stickR, false, 0.7f);
        float width = outline.getStrokeWidth();
        outline.setStrokeWidth(width * 0.5f);
        outline.setAlpha(EDGE_ALPHA / 2);
        c.drawCircle(left.baseX, left.baseY, stickR * 0.62f, outline);
        outline.setStrokeWidth(width);
        flatCircle(c, left.knobX, left.knobY, stickR * 0.45f, active, 1f);
    }

    @Override
    protected void onDraw(Canvas c) {
        for (Btn b : btns) {
            if ((b.bit & visibleBits) == 0) continue;
            boolean on = (pressed & b.bit) != 0;
            if (GAME_STYLE && drawGameButton(c, b, on)) continue;
            flatCircle(c, b.cx, b.cy, b.r, on, 1f);
            int alpha = CARDBOARD ? (on ? 255 : 225) : (on ? ICON_ALPHA_DOWN : ICON_ALPHA);
            final boolean skip = gameContext == CTX_CUTSCENE && b.bit == START;
            if (b.drawable != null && !skip) {
                int half = (int) (b.r * 0.58f);
                b.drawable.setBounds((int) b.cx - half, (int) b.cy - half, (int) b.cx + half, (int) b.cy + half);
                b.drawable.setAlpha(alpha);
                b.drawable.draw(c);
            } else {
                final String etiqueta = skip ? "Skip" : b.label;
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
        if (stickVisible) drawLeftStick(c);
        // El lado derecho (cámara) funciona arrastrando, sin joystick visible.
    }
}
