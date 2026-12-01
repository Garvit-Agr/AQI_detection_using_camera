package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The drive-mode graphs: the last 2 minutes, one point per second, newest on the right. Five panels, each with its
 * current value in the title and labelled values on the left:
 *   Vehicle speed           km/h
 *   NPU FPS                 looks per second asked (background = NPU power mode); a lane marks each second the NPU looked
 *   Temperature             NPU, CPU and GPU, labelled to 0.1 °C
 *   Predicted AQI           the category shown on the card, over time
 *   Predicted vs actual     two colour strips (predicted, sensor) with the category written in, and a match strip under them
 */
public class DriveGraph extends View {

    private static final int SECONDS = 120;
    // Good, Satisfactory, Moderate, Poor, Very Poor, Severe (iPhone Weather style)
    private static final int[] AQI_COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};
    private static final String[] AQI_SHORT = {"Good", "Satisf.", "Moderate", "Poor", "V. Poor", "Severe"};
    private static final int BLUE = 0xFF007AFF, GREEN = 0xFF248A3D, RED = 0xFFFF3B30, ORANGE = 0xFFFF9500,
            PURPLE = 0xFFAF52DE, INK = 0xFF000000, GREY = 0xFF8E8E93;

    private List<DriveEngine.Tick> data = new ArrayList<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(), label = new Paint(Paint.ANTI_ALIAS_FLAG),
            head = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint();
    private final float dp;

    public DriveGraph(Context c, AttributeSet a) {
        super(c, a);
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * dp);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        label.setTextSize(11 * dp);
        label.setColor(GREY);
        head.setTextSize(14 * dp);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        grid.setColor(0xFFE5E5EA);
        grid.setStrokeWidth(dp);
    }

    public void setData(List<DriveEngine.Tick> ticks) {
        data = ticks;
        invalidate();
    }

    private DriveEngine.Tick last() { return data.isEmpty() ? null : data.get(data.size() - 1); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float axis = 66 * dp, left = axis, right = w - 6 * dp;
        float titleH = 26 * dp, gap = 22 * dp, axisH = 18 * dp;     // axisH: the time axis under every panel
        float band = (h - 5 * (titleH + gap + axisH)) / 5f;
        float y = 0;
        DriveEngine.Tick now = last();

        // 1. Speed
        double maxSpeed = 50;
        for (DriveEngine.Tick t : data) maxSpeed = Math.max(maxSpeed, t.speedKmh);
        final double ms = Math.ceil(maxSpeed / 25) * 25;
        boolean demo = now != null && now.demo;
        y = title(c, y, "Vehicle speed" + (demo ? " (demo slider)" : ""), now == null ? "" : String.format("%.0f km/h", now.speedKmh), BLUE, left, right);
        axisLabels(c, left, right, y, band, 0, ms, 4, "%.0f");
        plot(c, left, y, right, band, BLUE, t -> t.speedKmh / ms);
        timeAxis(c, left, right, y + band);
        y += band + axisH + gap;

        // 2. NPU FPS: the line is the looks per second the rule asks for (background = NPU power mode); under it a
        //    "NPU looked" lane with a green mark for every second in which the NPU really evaluated a photo
        double maxRate = 0.5;
        for (DriveEngine.Tick t : data) maxRate = Math.max(maxRate, t.rateHz);
        final double mr = Math.ceil(maxRate * 4) / 4;
        float lane = 22 * dp, plotH = band - lane - 8 * dp;
        y = title(c, y, "NPU FPS (looks / s)", now == null ? "" : String.format("%.2f /s", now.rateHz), GREEN, left, right);
        for (int i = 0; i < data.size(); i++) {
            String p = data.get(i).profile;
            fill.setColor("burst".equals(p) ? 0x26FF3B30 : 0x1A34C759);
            c.drawRect(x(i, left, right), y, x(i + 1, left, right), y + plotH, fill);
        }
        axisLabels(c, left, right, y, plotH, 0, mr, 4, mr < 2 ? "%.2f" : "%.1f");
        plot(c, left, y, right, plotH, GREEN, t -> t.rateHz / mr);
        float ly = y + plotH + 8 * dp;
        rowName(c, "NPU looked", left, ly + lane / 2f);
        fill.setColor(0xFFF2F2F7);
        c.drawRect(left, ly, right, ly + lane, fill);
        fill.setColor(GREEN);
        for (int i = 0; i < data.size(); i++) {          // one mark per second in which the NPU ran
            if (data.get(i).evals <= 0) continue;
            float x0 = x(i, left, right), x1 = x(i + 1, left, right), mid = (x0 + x1) / 2f;
            float half = Math.max(1.5f * dp, (x1 - x0) / 2f - 0.5f * dp);
            c.drawRect(mid - half, ly + 3 * dp, mid + half, ly + lane - 3 * dp, fill);
        }
        legend(c, right, y + band + axisH + 13 * dp, new String[]{"looks / s asked", "NPU looked", "power saver", "burst"},
                new int[]{GREEN, GREEN, 0x5534C759, 0x55FF3B30});
        timeAxis(c, left, right, y + band);
        y += band + axisH + gap;

        // 3. Temperatures, axis fitted tightly so 0.1 °C changes are visible
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (DriveEngine.Tick t : data) {
            for (float v : new float[]{t.npuC, t.cpuC, t.gpuC}) if (v > 0) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        }
        if (lo > hi) { lo = 30; hi = 40; }
        if (hi - lo < 2) { double m = (hi + lo) / 2; lo = m - 1; hi = m + 1; }
        final double tLo = Math.floor((lo - 0.3) * 10) / 10, tHi = Math.ceil((hi + 0.3) * 10) / 10;
        y = title(c, y, "Temperature (°C)", "", INK, left, right);
        axisLabels(c, left, right, y, band, tLo, tHi, 4, "%.1f");
        plot(c, left, y, right, band, ORANGE, t -> (t.cpuC - tLo) / (tHi - tLo));
        plot(c, left, y, right, band, PURPLE, t -> (t.gpuC - tLo) / (tHi - tLo));
        plot(c, left, y, right, band, RED, t -> (t.npuC - tLo) / (tHi - tLo));
        legend(c, right, y + band + axisH + 13 * dp, now == null ? new String[]{"NPU", "CPU", "GPU"}
                : new String[]{String.format("NPU %.1f", now.npuC), String.format("CPU %.1f", now.cpuC), String.format("GPU %.1f", now.gpuC)},
                new int[]{RED, ORANGE, PURPLE});
        timeAxis(c, left, right, y + band);
        y += band + axisH + gap;

        // 4. Predicted AQI category over time
        y = title(c, y, "Predicted AQI", now == null || now.smooth < 0 ? "" : AqiSmoother.NAMES[now.smooth],
                now == null || now.smooth < 0 ? INK : AQI_COLORS[now.smooth], left, right);
        categoryAxis(c, left, right, y, band);
        steps(c, left, right, y, band, t -> t.smooth, true, 0, false);
        timeAxis(c, left, right, y + band);
        y += band + axisH + gap;

        // 5. Predicted vs actual
        int both = 0, same = 0;
        // counted at each look (seconds in which the NPU evaluated), not every second: between looks the card cannot
        // know about changes it has not seen yet, and at slow rates (Nyquist) that would measure the rate, not the model
        for (DriveEngine.Tick t : data) if (t.evals > 0 && t.smooth >= 0 && t.truth >= 0) { both++; if (t.smooth == t.truth) same++; }
        y = title(c, y, "Predicted vs actual", both == 0 ? "" : String.format("match %.0f%% of looks", 100.0 * same / both), INK, left, right);
        float strip = band / 3.6f, sGap = (band - 3 * strip) / 2f;
        strips(c, left, right, y, strip, "Predicted", t -> t.smooth);
        strips(c, left, right, y + strip + sGap, strip, "Actual", t -> t.truth);
        float my = y + 2 * (strip + sGap);
        rowName(c, "Match", left, my + strip / 2f);
        int i0 = 0;
        while (i0 < data.size()) {                      // green where they agree, red where they differ, one block per stretch
            int m = matchOf(data.get(i0)), j = i0 + 1;
            while (j < data.size() && matchOf(data.get(j)) == m) j++;
            if (m >= 0) {
                fill.setColor(m == 1 ? 0xFF34C759 : 0xFFFF3B30);
                c.drawRect(x(i0, left, right), my + strip * 0.25f, x(j, left, right), my + strip * 0.75f, fill);
            }
            i0 = j;
        }
        legend(c, right, y + band + axisH + 13 * dp, new String[]{"same category", "different"}, new int[]{0xFF34C759, 0xFFFF3B30});

        timeAxis(c, left, right, y + band);
    }

    /** The time axis under a panel: a tick and a label every 30 s, from 2 min ago (left) to now (right). */
    private void timeAxis(Canvas c, float left, float right, float base) {
        String[] names = {"-2:00", "-1:30", "-1:00", "-0:30", "now"};
        for (int k = 0; k <= 4; k++) {
            float x = left + (right - left) * k / 4f;
            c.drawLine(x, base, x, base + 4 * dp, grid);
            label.setTextAlign(k == 0 ? Paint.Align.LEFT : k == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            c.drawText(names[k], x, base + 15 * dp, label);
        }
    }

    private interface Value { double of(DriveEngine.Tick t); }
    private interface Cat { int of(DriveEngine.Tick t); }

    /** Bold panel name on the left, its current value (coloured) on the right. */
    private float title(Canvas c, float y, String name, String value, int color, float left, float right) {
        head.setTextAlign(Paint.Align.LEFT);
        head.setColor(INK);
        c.drawText(name, 0, y + 15 * dp, head);
        head.setTextAlign(Paint.Align.RIGHT);
        head.setColor(color);
        c.drawText(value, right, y + 15 * dp, head);
        return y + 26 * dp;
    }

    /** n+1 grid lines from lo (bottom) to hi (top), each labelled on the left. */
    private void axisLabels(Canvas c, float left, float right, float top, float band, double lo, double hi, int n, String fmt) {
        label.setTextAlign(Paint.Align.RIGHT);
        for (int k = 0; k <= n; k++) {
            float yy = top + band - band * k / n;
            c.drawLine(left, yy, right, yy, grid);
            c.drawText(String.format(fmt, lo + (hi - lo) * k / n), left - 6 * dp, yy + 4 * dp, label);
        }
    }

    /** The six AQI categories as rows, labelled on the left, with a thin colour mark. */
    private void categoryAxis(Canvas c, float left, float right, float top, float band) {
        label.setTextAlign(Paint.Align.RIGHT);
        for (int k = 0; k < 6; k++) {
            float yy = rowY(k, top, band);
            c.drawLine(left, yy, right, yy, grid);
            c.drawText(AQI_SHORT[k], left - 10 * dp, yy + 4 * dp, label);
            fill.setColor(AQI_COLORS[k]);
            c.drawRect(left - 7 * dp, yy - 3 * dp, left - 3 * dp, yy + 3 * dp, fill);
        }
    }

    private float rowY(int k, float top, float band) { return top + band - (k + 0.5f) * band / 6f; }

    /** A category over time as steps; coloured by category, or one colour (dashed if asked). */
    private void steps(Canvas c, float left, float right, float top, float band, Cat cat, boolean byCategory, int color, boolean dashed) {
        line.setPathEffect(dashed ? new DashPathEffect(new float[]{6 * dp, 4 * dp}, 0) : null);
        line.setStrokeWidth((byCategory ? 4f : 2.5f) * dp);
        int prev = -1; float px = 0;
        Path p = new Path();
        for (int i = 0; i < data.size(); i++) {
            int k = cat.of(data.get(i));
            float x0 = x(i, left, right), x1 = x(i + 1, left, right);
            if (k < 0) { prev = -1; continue; }
            float yy = rowY(k, top, band);
            if (byCategory) {
                line.setColor(AQI_COLORS[k]);
                if (prev >= 0 && prev != k) c.drawLine(x0, rowY(prev, top, band), x0, yy, line);
                c.drawLine(x0, yy, x1, yy, line);
            } else {
                if (prev < 0) p.moveTo(x0, yy);
                else if (prev != k) p.lineTo(x0, yy);
                p.lineTo(x1, yy);
            }
            prev = k;
        }
        if (!byCategory) { line.setColor(color); c.drawPath(p, line); }
        line.setPathEffect(null);
        line.setStrokeWidth(2.5f * dp);
    }

    /** One row of a category over time: a coloured block per stretch, the category name written inside when it fits. */
    private void strips(Canvas c, float left, float right, float top, float h, String name, Cat cat) {
        rowName(c, name, left, top + h / 2f);
        fill.setColor(0xFFF2F2F7);
        c.drawRect(left, top, right, top + h, fill);
        int i = 0;
        while (i < data.size()) {
            int k = cat.of(data.get(i));
            int j = i + 1;
            while (j < data.size() && cat.of(data.get(j)) == k) j++;
            if (k >= 0) {
                float x0 = x(i, left, right), x1 = x(j, left, right);
                fill.setColor(AQI_COLORS[k]);
                c.drawRect(x0, top, x1, top + h, fill);
                String n = AQI_SHORT[k];
                if (x1 - x0 > label.measureText(n) + 8 * dp) {
                    label.setTextAlign(Paint.Align.CENTER);
                    label.setColor(k >= 4 ? 0xFFFFFFFF : 0xDD000000);
                    c.drawText(n, (x0 + x1) / 2f, top + h / 2f + 4 * dp, label);
                    label.setColor(GREY);
                }
            }
            i = j;
        }
    }

    /** 1 same category, 0 different, -1 unknown. */
    private static int matchOf(DriveEngine.Tick t) { return t.smooth < 0 || t.truth < 0 ? -1 : t.smooth == t.truth ? 1 : 0; }

    private void rowName(Canvas c, String name, float left, float midY) {
        label.setTextAlign(Paint.Align.RIGHT);
        c.drawText(name, left - 8 * dp, midY + 4 * dp, label);
    }

    /** Small coloured squares with names, right-aligned under a panel. */
    private void legend(Canvas c, float right, float y, String[] names, int[] colors) {
        label.setTextAlign(Paint.Align.LEFT);
        float x = right;
        for (int k = names.length - 1; k >= 0; k--) {
            x -= label.measureText(names[k]);
            c.drawText(names[k], x, y, label);
            x -= 12 * dp;
            fill.setColor(colors[k]);
            c.drawRect(x, y - 8 * dp, x + 8 * dp, y, fill);
            x -= 12 * dp;
        }
    }

    private void plot(Canvas c, float left, float top, float right, float band, int color, Value v) {
        if (data.size() < 2) return;
        Path p = new Path();
        for (int i = 0; i < data.size(); i++) {
            double f = Math.max(0, Math.min(1, v.of(data.get(i))));
            float px = (x(i, left, right) + x(i + 1, left, right)) / 2f, py = (float) (top + band - f * band);
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        line.setColor(color);
        c.drawPath(p, line);
    }

    /** x of the i-th second; the newest second sits at the right edge. */
    private float x(int i, float left, float right) {
        int offset = SECONDS - data.size();
        return left + (right - left) * (i + offset) / (float) SECONDS;
    }
}
