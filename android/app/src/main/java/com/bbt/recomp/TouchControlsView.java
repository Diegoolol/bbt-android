package com.bbt.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.view.View;

/** Controles táctiles con estilo de dibujo animado: joystick izquierdo siempre visible
 *  (flotante al tocar), cámara por arrastre a la derecha y botones de Xbox.
 *  Envía el estado a C++ (AddTouch en bbt_hooks.cpp). */
public class TouchControlsView extends View {
    static final int DPAD_UP = 0x0001, DPAD_DOWN = 0x0002, DPAD_LEFT = 0x0004, DPAD_RIGHT = 0x0008;
    static final int START = 0x0010, BACK = 0x0020, LB = 0x0100, RB = 0x0200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 0x10000, RT = 0x20000;

    static native void nativeSetTouchState(int buttons, float lx, float ly, float rx, float ry);

    private static final int INK = 0xFF1B0B12;  // contorno oscuro, como el trazo de la ilustración

    /** Posición: x = ancho*ax + alto*ox ; y = alto*fy ; radio = alto*fr. */
    static final class Btn {
        final String label; final int bit, color, icon; final float ax, ox, fy, fr;
        float cx, cy, r;
        Drawable drawable;
        Btn(String label, int bit, float ax, float ox, float fy, float fr, int color, int icon) {
            this.label = label; this.bit = bit; this.ax = ax; this.ox = ox;
            this.fy = fy; this.fr = fr; this.color = color; this.icon = icon;
        }
    }

    /** Joystick flotante con posición de reposo. */
    static final class Stick {
        int pointer = -1;
        float homeX, homeY, baseX, baseY, knobX, knobY;
        void rest() { baseX = knobX = homeX; baseY = knobY = homeY; }
    }

    private final Btn[] btns = {
        new Btn("A", A, 1f, -0.32f, 0.84f, 0.095f, 0xFF5BBF4A, 0),
        new Btn("X", X, 1f, -0.49f, 0.67f, 0.085f, 0xFF4A7FD6, 0),
        new Btn("B", B, 1f, -0.15f, 0.67f, 0.085f, 0xFFD94A4A, 0),
        new Btn("Y", Y, 1f, -0.32f, 0.50f, 0.085f, 0xFFE8C23A, 0),
        new Btn("RT", RT, 1f, -0.14f, 0.24f, 0.075f, 0xFF9A7458, R.drawable.ic_btn_hand),
        new Btn("LT", LT, 0f, 0.14f, 0.24f, 0.075f, 0xFF9A7458, R.drawable.ic_btn_help),
        new Btn("Stats", LB, 0f, 0.32f, 0.22f, 0.065f, 0xFF9A7458, R.drawable.ic_btn_stats),
        new Btn("Start", START, 0.5f, 0.10f, 0.09f, 0.055f, 0xFF6A5048, R.drawable.ic_btn_start),
        new Btn("Back", BACK, 0.5f, -0.10f, 0.09f, 0.055f, 0xFF6A5048, R.drawable.ic_btn_back),
    };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textInk = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Stick left = new Stick(), right = new Stick();
    private int pressed = 0;
    private float stickR;

    // Desvanecimiento automático: tras IDLE_MS sin tocar, los controles quedan casi invisibles.
    private static final long IDLE_MS = 4000;
    private static final float IDLE_ALPHA = 0.15f;
    private final Runnable fade = () -> animate().alpha(idleAlpha()).setDuration(600);

    private void wake() {
        removeCallbacks(fade);
        if (getAlpha() < 1f) animate().alpha(1f).setDuration(120);
        postDelayed(fade, IDLE_MS);
    }

    /** Suelta todo (al ocultar la capa, p. ej. al conectar un mando). */
    public void releaseAll() {
        pressed = 0;
        left.pointer = right.pointer = -1;
        left.rest();
        try { nativeSetTouchState(0, 0, 0, 0, 0); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
    }

    public TouchControlsView(Context c) {
        super(c);
        outline.setStyle(Paint.Style.STROKE);
        outline.setColor(INK);
        shadow.setColor(Color.BLACK);
        shine.setColor(Color.WHITE);
        Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        textFill.setColor(Color.WHITE);
        textFill.setTextAlign(Paint.Align.CENTER);
        textFill.setTypeface(bold);
        textInk.setColor(INK);
        textInk.setTextAlign(Paint.Align.CENTER);
        textInk.setTypeface(bold);
        textInk.setStyle(Paint.Style.STROKE);
        textInk.setStrokeJoin(Paint.Join.ROUND);
        postDelayed(fade, IDLE_MS);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        for (Btn b : btns) {
            b.cx = w * b.ax + h * b.ox; b.cy = h * b.fy; b.r = h * b.fr;
            if (b.icon != 0 && b.drawable == null) b.drawable = getContext().getDrawable(b.icon).mutate();
        }
        stickR = h * 0.17f;
        outline.setStrokeWidth(h * 0.009f);
        left.homeX = h * 0.30f;
        left.homeY = h * 0.70f;
        left.rest();
    }

    // Con mando conectado: capa invisible, pero los toques la hacen reaparecer.
    private boolean padMode = false;

    private float idleAlpha() { return padMode ? 0f : IDLE_ALPHA; }

    public void setPadMode(boolean on) {
        padMode = on;
        removeCallbacks(fade);
        animate().cancel();
        if (on) {
            releaseAll();
            setAlpha(0f);
        } else {
            wake();
        }
    }

    /** Ocultar de inmediato al usar el mando. */
    public void hideNow() {
        if (!padMode || getAlpha() == 0f) return;
        removeCallbacks(fade);
        releaseAll();
        animate().alpha(0f).setDuration(200);
    }

    private Btn hit(float x, float y) {
        Btn best = null; float bestD = Float.MAX_VALUE;
        for (Btn b : btns) {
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
        wake();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = e.getX(idx), y = e.getY(idx);
            int id = e.getPointerId(idx);
            if (hit(x, y) == null) {
                if (left.pointer == -1 && x < w * 0.4f && y > h * 0.35f) start(left, id, x, y);
                else if (right.pointer == -1 && x > w * 0.5f) start(right, id, x, y);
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

    /** Círculo "de dibujo animado": sombra desplazada, relleno, brillo y contorno grueso. */
    private void cartoonCircle(Canvas c, float cx, float cy, float r, int color, boolean down, int alpha) {
        float sink = down ? r * 0.07f : 0f;
        shadow.setAlpha((int) (alpha * 0.45f));
        c.drawCircle(cx + r * 0.07f, cy + r * 0.11f, r, shadow);
        cx += sink; cy += sink;
        fill.setColor(color);
        fill.setAlpha(alpha);
        c.drawCircle(cx, cy, r, fill);
        shine.setAlpha((int) (alpha * (down ? 0.15f : 0.35f)));
        c.drawOval(cx - r * 0.62f, cy - r * 0.78f, cx + r * 0.30f, cy - r * 0.18f, shine);
        outline.setAlpha(alpha);
        c.drawCircle(cx, cy, r, outline);
    }

    private void drawLabel(Canvas c, String label, float cx, float cy, float size, int alpha) {
        textFill.setTextSize(size);
        textInk.setTextSize(size);
        textInk.setStrokeWidth(size * 0.16f);
        textFill.setAlpha(alpha);
        textInk.setAlpha(alpha);
        float y = cy + size * 0.35f;
        c.drawText(label, cx, y, textInk);
        c.drawText(label, cx, y, textFill);
    }

    private void drawLeftStick(Canvas c) {
        boolean active = left.pointer != -1;
        int alpha = active ? 220 : 150;
        // Base: un "foso" oscuro con anillo interior.
        shadow.setAlpha((int) (alpha * 0.35f));
        c.drawCircle(left.baseX + stickR * 0.05f, left.baseY + stickR * 0.08f, stickR, shadow);
        fill.setColor(0xFF3A2620);
        fill.setAlpha((int) (alpha * 0.55f));
        c.drawCircle(left.baseX, left.baseY, stickR, fill);
        outline.setAlpha(alpha);
        c.drawCircle(left.baseX, left.baseY, stickR, outline);
        float ring = outline.getStrokeWidth();
        outline.setStrokeWidth(ring * 0.5f);
        outline.setAlpha((int) (alpha * 0.5f));
        c.drawCircle(left.baseX, left.baseY, stickR * 0.62f, outline);
        outline.setStrokeWidth(ring);
        // Palanca dorada.
        cartoonCircle(c, left.knobX, left.knobY, stickR * 0.46f, 0xFFE8C23A, false, alpha);
    }

    @Override
    protected void onDraw(Canvas c) {
        for (Btn b : btns) {
            boolean on = (pressed & b.bit) != 0;
            int alpha = on ? 235 : 165;
            cartoonCircle(c, b.cx, b.cy, b.r, b.color, on, alpha);
            float sink = on ? b.r * 0.07f : 0f;
            if (b.drawable != null) {
                int half = (int) (b.r * 0.58f);
                int x = (int) (b.cx + sink), y = (int) (b.cy + sink);
                b.drawable.setBounds(x - half, y - half, x + half, y + half);
                b.drawable.setAlpha(on ? 210 : 135);   // iconos blancos, discretos
                b.drawable.draw(c);
            } else {
                drawLabel(c, b.label, b.cx + sink, b.cy + sink, b.r * 0.95f, alpha + 20);
            }
        }
        drawLeftStick(c);
        // El lado derecho (cámara) funciona arrastrando, sin joystick visible.
    }
}
