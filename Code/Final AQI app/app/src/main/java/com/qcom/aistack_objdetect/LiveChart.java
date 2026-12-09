package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A line chart over time with several series, a soft fill under the first one, an optional dashed limit line and
 * optional shaded background bands (e.g. when the NPU ran in Power saver).
 */
public class LiveChart extends View {

    private final String[] names;
    private final int[] colors;
    private final String unit;
    private int keep = 150;                                 // points kept: drawing stays cheap on long runs
    private final List<double[]> rows = new ArrayList<>();
    private final List<Boolean> bands = new ArrayList<>();
    private double lo = Double.NaN, hi = Double.NaN, limit = Double.NaN;
    private String limitLabel = "", bandLabel = "";
    private float legendDp = 11;
    private String xStart = "earlier", xEnd = "now";
    private int bandColor = 0x1A2F6BFF;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG), band = new Paint(),
            dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public LiveChart(Context c, String unit, String[] names, int[] colors) {
        super(c);
        this.unit = unit;
        this.names = names;
        this.colors = colors;
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setStrokeCap(Paint.Cap.ROUND);
        grid.setColor(UiKit.LINE);
        grid.setStrokeWidth(.75f * d);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(1.5f * d);
        dash.setPathEffect(new DashPathEffect(new float[]{8 * d, 6 * d}, 0));
    }

    public LiveChart range(double lo, double hi) { this.lo = lo; this.hi = hi; return this; }
    public LiveChart limit(double v, String label) { limit = v; limitLabel = label; return this; }
    public LiveChart bands(String label, int color) { bandLabel = label; bandColor = color; return this; }
    /** Keep only the last n points (one a second: the last n seconds), so the line does not squeeze over time. */
    public LiveChart keep(int n) { keep = Math.max(2, n); return this; }
    /** The words under the left and right ends of the time axis ("earlier" and "now" by default). */
    public LiveChart xLabels(String start, String end) { xStart = start; xEnd = end; return this; }
    /** Legend text size in dp (11 by default). */
    public LiveChart legend(float dp) { legendDp = dp; return this; }

    /** One point per series (NaN = no value), and whether this moment is inside a band. */
    public void add(double[] values, boolean inBand) {
        rows.add(values.clone());
        bands.add(inBand);
        while (rows.size() > keep) { rows.remove(0); bands.remove(0); }
        invalidate();
    }

    public void clear() { rows.clear(); bands.clear(); invalidate(); }

    /** A value for the legend: whole numbers from 10 up, more digits below. */
    private static String num(double v) {
        double m = Math.abs(v);
        return m >= 10 ? String.format(Locale.US, "%.0f", v) : m >= 1 ? String.format(Locale.US, "%.1f", v) : String.format(Locale.US, "%.2f", v);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), left = 40 * d, bottom = h - 24 * d, right = w - 8 * d;
        // legend: the series with their latest values
        float lx = 0, ly = legendDp * d;
        text.setTextSize(legendDp * d);
        for (int s = 0; s < names.length; s++) {
            double last = Double.NaN;
            for (int i = rows.size() - 1; i >= 0 && Double.isNaN(last); i--)
                if (s < rows.get(i).length && Double.isFinite(rows.get(i)[s])) last = rows.get(i)[s];
            String label = names[s] + (Double.isNaN(last) ? "" : "  " + (unit.equals("%") ? String.format(Locale.US, "%.0f", last) : num(last)) + unit);
            float itemW = text.measureText(label) + 26 * d;
            if (lx > 0 && lx + itemW > w) { lx = 0; ly += (legendDp + 8) * d; }
            fill.setColor(colors[s]);
            c.drawCircle(lx + 4 * d, ly - 4 * d, 3 * d, fill);
            text.setColor(UiKit.INK);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            c.drawText(label, lx + 12 * d, ly, text);
            lx += itemW;
        }
        if (!bandLabel.isEmpty()) {
            float bw = text.measureText(bandLabel) + 20 * d;
            if (lx > 0 && lx + bw > w) { lx = 0; ly += 19 * d; }
            band.setColor(bandColor);
            c.drawRoundRect(lx, ly - 9 * d, lx + 9 * d, ly, 2 * d, 2 * d, band);
            text.setColor(UiKit.MUTED);
            c.drawText(bandLabel, lx + 13 * d, ly, text);
        }
        float top = ly + (legendDp + 7) * d;
        if (right <= left || bottom - top < 12 * d) return;

        double a = lo, b = hi;
        if (Double.isNaN(a) || Double.isNaN(b)) {
            double mn = Double.MAX_VALUE, mx = -Double.MAX_VALUE;
            for (double[] r : rows) for (double v : r) if (Double.isFinite(v)) { mn = Math.min(mn, v); mx = Math.max(mx, v); }
            if (!Double.isNaN(limit)) { mn = Math.min(mn, limit); mx = Math.max(mx, limit); }
            if (mn > mx) { mn = 0; mx = 1; }
            double pad = Math.max(1, (mx - mn) * 0.15);
            double autoLo = Math.floor(mn - pad), autoHi = Math.ceil(mx + pad);
            if (mn >= 0) autoLo = Math.max(0, autoLo);              // never below zero for values that cannot be
            if (Double.isNaN(a)) a = autoLo;
            if (Double.isNaN(b)) b = autoHi;
        }
        if (b <= a) b = a + 1;
        text.setTextSize(10 * d);
        text.setColor(UiKit.MUTED);
        text.setTypeface(Typeface.DEFAULT);
        for (int k = 0; k <= 3; k++) {
            float y = bottom - (bottom - top) * k / 3f;
            c.drawLine(left, y, right, y, grid);
            double v = a + (b - a) * k / 3;
            c.drawText(b - a < 3 ? String.format(Locale.US, "%.2f", v) : b - a < 15 ? String.format(Locale.US, "%.1f", v) : String.format(Locale.US, "%.0f", v), 0, y + 4 * d, text);
        }
        int n = rows.size();
        if (n == 0) {
            text.setTextSize(12 * d);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("Waiting for readings", (left + right) / 2, (top + bottom) / 2, text);
            text.setTextAlign(Paint.Align.LEFT);
            return;
        }
        float dx = (right - left) / Math.max(1, n - 1);
        int clip = c.save();
        c.clipRect(left, top - 2 * d, right + 4 * d, bottom + 2 * d);
        for (int i = 0; i < n; i++) {
            if (!bands.get(i)) continue;
            band.setColor(bandColor);
            c.drawRect(left + dx * (i - 0.5f), top, left + dx * (i + 0.5f), bottom, band);
        }
        if (!Double.isNaN(limit) && limit >= a && limit <= b) {
            float y = (float) (bottom - (bottom - top) * (limit - a) / (b - a));
            dash.setColor(UiKit.RED);
            c.drawLine(left, y, right, y, dash);
            text.setColor(UiKit.RED);
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(limitLabel, right, y - 4 * d, text);
            text.setTextAlign(Paint.Align.LEFT);
        }
        for (int s = names.length - 1; s >= 0; s--) {
            Path p = new Path(), f = new Path();
            boolean started = false;
            float lastX = left, lastY = bottom;
            for (int i = 0; i < n; i++) {
                if (s >= rows.get(i).length) continue;
                double v = rows.get(i)[s];
                if (!Double.isFinite(v)) continue;
                float x = left + dx * i, y = (float) (bottom - (bottom - top) * Math.max(0, Math.min(1, (v - a) / (b - a))));
                if (!started) { p.moveTo(x, y); f.moveTo(x, bottom); f.lineTo(x, y); started = true; }
                else { p.lineTo(x, y); f.lineTo(x, y); }
                lastX = x;
                lastY = y;
            }
            if (!started) continue;
            if (s == 0) {
                f.lineTo(lastX, bottom);
                f.close();
                fill.setShader(new LinearGradient(0, top, 0, bottom, (colors[0] & 0x00FFFFFF) | 0x55000000,
                        colors[0] & 0x00FFFFFF, Shader.TileMode.CLAMP));
                c.drawPath(f, fill);
                fill.setShader(null);
            }
            line.setColor(colors[s]);
            c.drawPath(p, line);
            fill.setColor(0xFFFFFFFF);
            c.drawCircle(lastX, lastY, 4 * d, fill);
            fill.setColor(colors[s]);
            c.drawCircle(lastX, lastY, 2.6f * d, fill);
        }
        c.restoreToCount(clip);
        text.setColor(UiKit.MUTED);
        text.setTextSize(10 * d);
        c.drawText(xStart, left, h - 5 * d, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(xEnd, right, h - 5 * d, text);
        text.setTextAlign(Paint.Align.LEFT);
    }
}
