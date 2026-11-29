package com.bbt.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Controles táctiles: joysticks flotantes (izquierdo = moverse, derecho = cámara) y botones.
 *  Envía el estado a C++ (AddTouch en bbt_hooks.cpp), que lo suma al mando virtual. */
public class TouchControlsView extends View {
    // Bits de XInput (iguales a los de bbt_hooks.cpp) y dos bits propios para los gatillos.
    static final int DPAD_UP = 0x0001, DPAD_DOWN = 0x0002, DPAD_LEFT = 0x0004, DPAD_RIGHT = 0x0008;
    static final int START = 0x0010, BACK = 0x0020, LB = 0x0100, RB = 0x0200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 0x10000, RT = 0x20000;

    static native void nativeSetTouchState(int buttons, float lx, float ly, float rx, float ry);

    /** Posición: x = ancho*ax + alto*ox ; y = alto*fy ; radio = alto*fr. */
    static final class Btn {
        final String label, hint; final int bit, color; final float ax, ox, fy, fr;
        float cx, cy, r;
        Btn(String label, String hint, int bit, float ax, float ox, float fy, float fr, int color) {
            this.label = label; this.hint = hint; this.bit = bit;
            this.ax = ax; this.ox = ox; this.fy = fy; this.fr = fr; this.color = color;
        }
    }

    /** Joystick flotante: aparece donde se toca y desaparece al soltar. */
    static final class Stick {
        int pointer = -1;
        float baseX, baseY, knobX, knobY;
    }

    private final Btn[] btns = {
        new Btn("A", "", A, 1f, -0.32f, 0.84f, 0.095f, Color.rgb(80, 190, 80)),
        new Btn("X", "", X, 1f, -0.49f, 0.67f, 0.085f, Color.rgb(70, 120, 220)),
        new Btn("B", "", B, 1f, -0.15f, 0.67f, 0.085f, Color.rgb(210, 70, 70)),
        new Btn("Y", "", Y, 1f, -0.32f, 0.50f, 0.085f, Color.rgb(220, 190, 60)),
        new Btn("RT", "", RT, 1f, -0.14f, 0.24f, 0.075f, Color.GRAY),
        new Btn("LT", "", LT, 0f, 0.14f, 0.24f, 0.075f, Color.GRAY),
        new Btn("Stats", "", LB, 0f, 0.32f, 0.22f, 0.065f, Color.GRAY),
        new Btn("Start", "", START, 0.5f, 0.10f, 0.09f, 0.055f, Color.DKGRAY),
        new Btn("Back", "", BACK, 0.5f, -0.10f, 0.09f, 0.055f, Color.DKGRAY),
    };

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Stick left = new Stick(), right = new Stick();
    private int pressed = 0;
    private float stickR;

    public TouchControlsView(Context c) {
        super(c);
        ring.setStyle(Paint.Style.STROKE);
        ring.setColor(Color.argb(140, 255, 255, 255));
        text.setColor(Color.argb(200, 255, 255, 255));
        text.setTextAlign(Paint.Align.CENTER);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        for (Btn b : btns) { b.cx = w * b.ax + h * b.ox; b.cy = h * b.fy; b.r = h * b.fr; }
        stickR = h * 0.17f;
        ring.setStrokeWidth(h * 0.006f);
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

    /** Devuelve {x, y} en [-1, 1]; en XInput, arriba es positivo. */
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
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = e.getX(idx), y = e.getY(idx);
            int id = e.getPointerId(idx);
            if (hit(x, y) == null) {
                if (left.pointer == -1 && x < w * 0.4f && y > h * 0.35f) start(left, id, x, y);
                else if (right.pointer == -1 && x > w * 0.5f) start(right, id, x, y);
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            left.pointer = right.pointer = -1;
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            int id = e.getPointerId(idx);
            if (id == left.pointer) left.pointer = -1;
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
        // El stick izquierdo también actúa como cruceta, para los menús.
        if (lx > 0.5f) bits |= DPAD_RIGHT; else if (lx < -0.5f) bits |= DPAD_LEFT;
        if (ly > 0.5f) bits |= DPAD_UP; else if (ly < -0.5f) bits |= DPAD_DOWN;
        pressed = bits;
        try { nativeSetTouchState(bits, lx, ly, rx, ry); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
        return true;
    }

    private void drawStick(Canvas c, Stick s) {
        if (s.pointer == -1) return;
        fill.setColor(Color.WHITE);
        fill.setAlpha(50);
        c.drawCircle(s.baseX, s.baseY, stickR, fill);
        c.drawCircle(s.baseX, s.baseY, stickR, ring);
        fill.setAlpha(140);
        c.drawCircle(s.knobX, s.knobY, stickR * 0.45f, fill);
    }

    @Override
    protected void onDraw(Canvas c) {
        for (Btn b : btns) {
            boolean on = (pressed & b.bit) != 0;
            fill.setColor(b.color);
            fill.setAlpha(on ? 170 : 70);
            c.drawCircle(b.cx, b.cy, b.r, fill);
            c.drawCircle(b.cx, b.cy, b.r, ring);
            text.setTextSize(b.r * (b.label.length() > 2 ? 0.42f : 0.8f));
            c.drawText(b.label, b.cx, b.cy + text.getTextSize() * 0.35f, text);
        }
        drawStick(c, left);
        // El lado derecho (cámara) funciona arrastrando, sin joystick visible.
    }
}
