package com.bbt.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;

/** Controles táctiles: joystick flotante a la izquierda y botones a la derecha.
 *  Envía el estado a C++ (AddTouch en bbt_hooks.cpp), que lo suma al mando virtual. */
public class TouchControlsView extends View {
    // Bits de XInput (iguales a los de bbt_hooks.cpp) y dos bits propios para los gatillos.
    static final int DPAD_UP = 0x0001, DPAD_DOWN = 0x0002, DPAD_LEFT = 0x0004, DPAD_RIGHT = 0x0008;
    static final int START = 0x0010, BACK = 0x0020, LB = 0x0100, RB = 0x0200;
    static final int A = 0x1000, B = 0x2000, X = 0x4000, Y = 0x8000;
    static final int LT = 0x10000, RT = 0x20000;

    static native void nativeSetTouchState(int buttons, float lx, float ly);

    /** Posición: x = ancho*ax + alto*ox ; y = alto*fy ; radio = alto*fr. */
    static final class Btn {
        final String label, hint; final int bit, color; final float ax, ox, fy, fr;
        float cx, cy, r;
        Btn(String label, String hint, int bit, float ax, float ox, float fy, float fr, int color) {
            this.label = label; this.hint = hint; this.bit = bit;
            this.ax = ax; this.ox = ox; this.fy = fy; this.fr = fr; this.color = color;
        }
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
    private int pressed = 0;
    private int stickPointer = -1;
    private float baseX, baseY, knobX, knobY, stickR;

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

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked(), idx = e.getActionIndex();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            float x = e.getX(idx), y = e.getY(idx);
            if (stickPointer == -1 && x < getWidth() * 0.4f && y > getHeight() * 0.35f && hit(x, y) == null) {
                stickPointer = e.getPointerId(idx);
                baseX = knobX = x; baseY = knobY = y;
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            stickPointer = -1;
        } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                && e.getPointerId(idx) == stickPointer) {
            stickPointer = -1;
        }

        int bits = 0; float lx = 0, ly = 0;
        boolean lifting = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP;
        for (int i = 0; i < e.getPointerCount() && action != MotionEvent.ACTION_CANCEL; i++) {
            if (lifting && i == idx) continue;
            int id = e.getPointerId(i);
            float x = e.getX(i), y = e.getY(i);
            if (id == stickPointer) {
                float dx = x - baseX, dy = y - baseY, len = (float) Math.hypot(dx, dy);
                if (len > stickR) { dx = dx / len * stickR; dy = dy / len * stickR; }
                knobX = baseX + dx; knobY = baseY + dy;
                lx = dx / stickR; ly = -dy / stickR;   // en XInput, arriba es positivo
            } else {
                Btn b = hit(x, y);
                if (b != null) bits |= b.bit;
            }
        }
        if (lx > 0.5f) bits |= DPAD_RIGHT; else if (lx < -0.5f) bits |= DPAD_LEFT;
        if (ly > 0.5f) bits |= DPAD_UP; else if (ly < -0.5f) bits |= DPAD_DOWN;
        pressed = bits;
        try { nativeSetTouchState(bits, lx, ly); } catch (UnsatisfiedLinkError ignored) {}
        invalidate();
        return true;
    }

    @Override
    protected void onDraw(Canvas c) {
        float h = getHeight();
        for (Btn b : btns) {
            boolean on = (pressed & b.bit) != 0;
            fill.setColor(b.color);
            fill.setAlpha(on ? 170 : 70);
            c.drawCircle(b.cx, b.cy, b.r, fill);
            c.drawCircle(b.cx, b.cy, b.r, ring);
            text.setTextSize(b.r * (b.label.length() > 1 ? 0.45f : 0.9f));
            c.drawText(b.label, b.cx, b.cy + text.getTextSize() * 0.35f, text);
            if (!b.hint.isEmpty()) {
                text.setTextSize(h * 0.028f);
                c.drawText(b.hint, b.cx, b.cy + b.r + h * 0.035f, text);
            }
        }
        if (stickPointer != -1) {
            fill.setColor(Color.WHITE);
            fill.setAlpha(50);
            c.drawCircle(baseX, baseY, stickR, fill);
            c.drawCircle(baseX, baseY, stickR, ring);
            fill.setAlpha(140);
            c.drawCircle(knobX, knobY, stickR * 0.45f, fill);
        }
    }
}
