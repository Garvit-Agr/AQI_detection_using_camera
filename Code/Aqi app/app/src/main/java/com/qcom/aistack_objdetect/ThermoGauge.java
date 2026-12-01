package com.qcom.aistack_objdetect;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.Locale;

/**
 * An odometer for the NPU temperature: a 240° dial from cold blue to very hot red, a needle that eases to the new
 * value, the number in the colour of where it sits, and (Adaptive) a marker at the power-saver limit.
 */
final class ThermoGauge extends View {

    static final float MIN_C = 30, MAX_C = 95;
    private static final float START = 150, SWEEP = 240;      // degrees, clockwise from 3 o'clock
    private static final int[] STOPS = {0xFF2F6BFF, 0xFF13B5C8, 0xFF2BB673, 0xFFF2C230, 0xFFF08A24, 0xFFE5322D};

    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG), track = new Paint(Paint.ANTI_ALIAS_FLAG),
            needle = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
            tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final Path pointer = new Path();
    private final float d;
    private float shown = Float.NaN, target = Float.NaN, limit = Float.NaN;
    private String caption = "NPU", sub = "";
    private ValueAnimator anim;
    private SweepGradient shader;
    private float shaderCx = -1, shaderCy = -1;
    private float lastCx, lastCy, lastR, lastStroke;
    private LimitListener limitListener;
    private float limitMin = MIN_C, limitMax = MAX_C;

    /** Told when the viewer drags the power-saver knob to a new temperature (whole °C). */
    interface LimitListener { void changed(float celsius); }

    /** Makes the limit marker a knob the viewer can drag along the dial, between min and max °C. */
    /** The lowest the knob may go (e.g. the NPU's temperature now); does not move a limit already set. */
    void limitFloor(float c) { limitMin = Math.max(MIN_C, Math.min(limitMax, c)); }

    void draggableLimit(LimitListener l, float min, float max) {
        limitListener = l;
        limitMin = Math.max(MIN_C, min);
        limitMax = Math.min(MAX_C, max);
        setContentDescription("NPU temperature gauge; drag the knob to set the power-saver temperature");
    }

    ThermoGauge(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        track.setColor(UiKit.SOFT);
        tick.setStrokeCap(Paint.Cap.ROUND);
        setContentDescription("NPU temperature gauge");
    }

    /** The temperature in °C (NaN: no reading); the needle eases there. */
    void set(double celsius, String subLine) {
        sub = subLine == null ? "" : subLine;
        float t = (float) celsius;
        if (Float.isNaN(t)) { target = Float.NaN; invalidate(); return; }
        target = t;
        if (Float.isNaN(shown)) { shown = t; invalidate(); return; }
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, t);
        anim.setDuration(700);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> { shown = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
        setContentDescription(String.format(Locale.US, "NPU temperature %.0f degrees", t));
    }

    /** The power-saver limit marker, NaN to hide it. */
    void limit(double celsius) { limit = (float) celsius; invalidate(); }

    void caption(String c) { caption = c; invalidate(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (limitListener == null || lastR <= 0) return super.onTouchEvent(e);
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {                  // only a touch on the knob drags; elsewhere the page scrolls
            if (Float.isNaN(limit)) return false;
            double a = Math.toRadians(angleOf(limit));
            float kx = lastCx + (float) Math.cos(a) * lastR, ky = lastCy + (float) Math.sin(a) * lastR;
            if (Math.hypot(e.getX() - kx, e.getY() - ky) > lastStroke * 2.2f) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            double ang = Math.toDegrees(Math.atan2(e.getY() - lastCy, e.getX() - lastCx));
            double rel = ((ang - START) % 360 + 360) % 360;
            if (rel > SWEEP) rel = rel > SWEEP + (360 - SWEEP) / 2 ? 0 : SWEEP;       // in the gap: the nearer end
            float c = Math.round(MIN_C + (float) (rel / SWEEP) * (MAX_C - MIN_C));
            c = Math.max(limitMin, Math.min(limitMax, c));
            if (c != limit) { limit = c; limitListener.changed(c); invalidate(); }
            return true;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            getParent().requestDisallowInterceptTouchEvent(false);
            if (action == MotionEvent.ACTION_UP) performClick();
            return true;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    /** The dial colour at a temperature: the same stops as the arc. */
    static int colorAt(double celsius) {
        double f = Math.max(0, Math.min(1, (celsius - MIN_C) / (MAX_C - MIN_C))) * (STOPS.length - 1);
        int i = Math.min(STOPS.length - 2, (int) f);
        double u = f - i;
        int a = STOPS[i], b = STOPS[i + 1];
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * u),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * u),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * u));
    }

    private float angleOf(float c) {
        return START + SWEEP * Math.max(0, Math.min(1, (c - MIN_C) / (MAX_C - MIN_C)));
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float k = Math.max(.55f, Math.min(1f, Math.min(w / 2f, h / 1.62f) / (130 * d)));   // smaller dial, smaller type
        float stroke = 16 * d * k;
        float r = Math.min(w / 2f, h / 1.62f) - stroke;
        // leave room under the hub for the reading, "NPU" and the CPU/GPU line
        r = Math.min(r, k >= .8f ? (h - stroke - 46 * d) / 1.4f : (h - stroke - 66 * d) / 1.5f);
        float cx = w / 2f, cy = stroke + r + 2 * d;
        box.set(cx - r, cy - r, cx + r, cy + r);
        lastCx = cx; lastCy = cy; lastR = r; lastStroke = stroke;
        arc.setStrokeWidth(stroke);
        track.setStrokeWidth(stroke);
        c.drawArc(box, START, SWEEP, false, track);
        if (shader == null || cx != shaderCx || cy != shaderCy) {
            // a sweep gradient runs 0..360 from 3 o'clock; rotate it so its start sits at the dial's start
            int[] colors = new int[STOPS.length + 1];
            float[] at = new float[STOPS.length + 1];
            for (int i = 0; i < STOPS.length; i++) { colors[i] = STOPS[i]; at[i] = SWEEP * i / (STOPS.length - 1f) / 360f; }
            colors[STOPS.length] = STOPS[0];
            at[STOPS.length] = 1f;
            shader = new SweepGradient(cx, cy, colors, at);
            Matrix m = new Matrix();
            m.setRotate(START, cx, cy);
            shader.setLocalMatrix(m);
            shaderCx = cx;
            shaderCy = cy;
        }
        arc.setShader(shader);
        c.drawArc(box, START, SWEEP, false, arc);
        arc.setShader(null);

        // scale: a tick and label every 10 °C
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(10 * d * Math.max(.8f, k));
        text.setColor(UiKit.MUTED);
        text.setTextAlign(Paint.Align.CENTER);
        tick.setColor(UiKit.MUTED);
        tick.setStrokeWidth(1.2f * d);
        for (int t = 30; t <= 90; t += k < .8f ? 20 : 10) {
            double a = Math.toRadians(angleOf(t));
            float in = r - stroke / 2 - 4 * d, out = in - 6 * d, lab = out - 9 * d;
            c.drawLine(cx + (float) Math.cos(a) * in, cy + (float) Math.sin(a) * in,
                    cx + (float) Math.cos(a) * out, cy + (float) Math.sin(a) * out, tick);
            c.drawText(String.valueOf(t), cx + (float) Math.cos(a) * lab, cy + (float) Math.sin(a) * lab + 4 * d, text);
        }

        // the power-saver limit
        if (!Float.isNaN(limit)) {
            double a = Math.toRadians(angleOf(limit));
            float o = r + stroke / 2 + 3 * d, i = r - stroke / 2 - 2 * d;
            tick.setColor(UiKit.INK);
            tick.setStrokeWidth(3 * d);
            c.drawLine(cx + (float) Math.cos(a) * i, cy + (float) Math.sin(a) * i,
                    cx + (float) Math.cos(a) * o, cy + (float) Math.sin(a) * o, tick);
            if (limitListener == null) {                      // a draggable knob says it in the card instead
                text.setColor(UiKit.INK);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                float lr = o + 10 * d;
                c.drawText(String.format(Locale.US, "%.0f°", limit), cx + (float) Math.cos(a) * lr, cy + (float) Math.sin(a) * lr + 4 * d, text);
            }
            if (limitListener != null) {                      // a knob on the ring: drag it to move the limit
                float kx = cx + (float) Math.cos(a) * r, ky = cy + (float) Math.sin(a) * r, kr = stroke * 0.95f;
                needle.setColor(0xFFFFFFFF);
                c.drawCircle(kx, ky, kr, needle);
                tick.setColor(UiKit.INK);
                tick.setStrokeWidth(3 * d);
                tick.setStyle(Paint.Style.STROKE);
                c.drawCircle(kx, ky, kr, tick);
                tick.setStyle(Paint.Style.FILL);
                needle.setColor(UiKit.INK);
                c.drawCircle(kx, ky, kr * 0.35f, needle);
            }
        }

        // the needle
        if (!Float.isNaN(shown)) {
            double a = Math.toRadians(angleOf(shown));
            float len = r - stroke / 2 - 14 * d * k, base = 5 * d * k;
            float tx = cx + (float) Math.cos(a) * len, ty = cy + (float) Math.sin(a) * len;
            float px = (float) -Math.sin(a) * base, py = (float) Math.cos(a) * base;
            pointer.reset();
            pointer.moveTo(tx, ty);
            pointer.lineTo(cx + px, cy + py);
            pointer.lineTo(cx - px, cy - py);
            pointer.close();
            needle.setColor(UiKit.INK);
            c.drawPath(pointer, needle);
            c.drawCircle(cx, cy, 8 * d * k, needle);
            needle.setColor(colorAt(shown));
            c.drawCircle(cx, cy, 4 * d * k, needle);
        }

        // the reading
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(30 * d * k);
        text.setColor(Float.isNaN(target) ? UiKit.MUTED : colorAt(Float.isNaN(shown) ? target : shown));
        c.drawText(Float.isNaN(target) ? "–" : String.format(Locale.US, "%.1f °C", Float.isNaN(shown) ? target : shown),
                cx, textY(cy, r, k), text);
        text.setTextSize(12 * d * Math.max(.85f, k));
        text.setColor(UiKit.INK);
        c.drawText(caption, cx, textY(cy, r, k) + Math.max(16 * d, 20 * d * k), text);
        if (!sub.isEmpty()) {
            text.setTypeface(Typeface.DEFAULT);
            text.setColor(UiKit.MUTED);
            c.drawText(sub, cx, textY(cy, r, k) + Math.max(31 * d, 37 * d * k), text);
        }
        text.setTextAlign(Paint.Align.LEFT);
    }

    /** Where the reading sits: inside the dial when it is big, under the dial's open ends when it is small. */
    private float textY(float cy, float r, float k) {
        return k >= .8f ? cy + r * 0.40f : cy + r * 0.5f + 26 * d * k;
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
