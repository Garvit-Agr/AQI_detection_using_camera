package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayDeque;
import java.util.Locale;

/** A small rolling line graph: title, current value, and the last N points. */
public class SparkLine extends View {

    private final String title, unit, format;
    private final int color, max;
    private final ArrayDeque<Double> points = new ArrayDeque<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private double lo = Double.NaN, hi = Double.NaN;

    public SparkLine(Context c, String title, String unit, String format, int color, int maxPoints) {
        super(c);
        this.title = title;
        this.unit = unit;
        this.format = format;
        this.color = color;
        this.max = maxPoints;
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(color);
        fill.setColor(color);
        fill.setAlpha(40);
        grid.setColor(0xFFE5E5EA);
        grid.setStrokeWidth(1);
    }

    /** Fixed y range (NaN = fit the data). */
    public SparkLine range(double lo, double hi) { this.lo = lo; this.hi = hi; return this; }

    public void add(double v) {
        if (Double.isNaN(v)) return;
        points.addLast(v);
        while (points.size() > max) points.removeFirst();
        invalidate();
    }

    public void clear() { points.clear(); invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(12 * d);
        text.setColor(0xFF8E8E93);
        c.drawText(title, 0, 13 * d, text);
        Double last = points.peekLast();
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(22 * d);
        text.setColor(color);
        String v = last == null ? "–" : String.format(Locale.US, format, last);
        c.drawText(v, 0, 40 * d, text);
        float vw = text.measureText(v);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(12 * d);
        text.setColor(0xFF8E8E93);
        c.drawText(unit, vw + 4 * d, 40 * d, text);

        float top = 50 * d, bottom = h - 4 * d;
        c.drawLine(0, bottom, w, bottom, grid);
        c.drawLine(0, top, w, top, grid);
        if (points.size() < 2) return;
        double a = lo, b = hi;
        if (Double.isNaN(a) || Double.isNaN(b)) {
            a = Double.MAX_VALUE; b = -Double.MAX_VALUE;
            for (double p : points) { a = Math.min(a, p); b = Math.max(b, p); }
            double pad = Math.max(1e-6, (b - a) * 0.15);
            a -= pad; b += pad;
        }
        Path p = new Path(), f = new Path();
        int i = 0, n = max;
        for (double y : points) {
            float x = w * (i + n - points.size()) / (n - 1f);
            float yy = (float) (bottom - (bottom - top) * Math.max(0, Math.min(1, (y - a) / (b - a))));
            if (i == 0) { p.moveTo(x, yy); f.moveTo(x, bottom); }
            p.lineTo(x, yy);
            f.lineTo(x, yy);
            i++;
        }
        f.lineTo(w, bottom);
        f.close();
        c.drawPath(f, fill);
        c.drawPath(p, line);
    }
}
