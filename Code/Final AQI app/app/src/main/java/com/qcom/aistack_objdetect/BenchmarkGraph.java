package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.List;

/**
 * Graphs of one benchmark run, one point per second from start to end (same style as Drive mode):
 *   Temperature   NPU, CPU and GPU in one panel, labelled to 0.1 °C (with Auto power mode: background = the mode)
 *   Busy          % of each second each processor the mode uses was working (NPU, GPU, CPU), on one graph
 *   Throughput    samples finished per second
 *   Accuracy      running accuracy over all samples so far
 */
public class BenchmarkGraph extends View {

    /** One second of the run. */
    public static class Point {
        public float npuC, cpuC, gpuC;
        public double npuBusy = -1, gpuBusy = -1, cpuBusy = -1;   // % of the second each was working; -1 = not used
        public double samplesPerSec, accuracyPct;
        public String profile;          // NPU power mode this second when Auto chose it ("burst" / "power_saver"), else null
    }

    private static final int BLUE = 0xFF007AFF, GREEN = 0xFF248A3D, RED = 0xFFFF3B30, ORANGE = 0xFFFF9500,
            PURPLE = 0xFFAF52DE, INK = 0xFF000000, GREY = 0xFF8E8E93;
    private final List<Point> data;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(), label = new Paint(Paint.ANTI_ALIAS_FLAG),
            head = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint();
    private final float dp;

    public BenchmarkGraph(Context c, List<Point> data) {
        super(c);
        this.data = data;
        dp = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2.5f * dp);
        line.setStrokeJoin(Paint.Join.ROUND);
        label.setTextSize(11 * dp);
        label.setColor(GREY);
        head.setTextSize(14 * dp);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        grid.setColor(0xFFE5E5EA);
        grid.setStrokeWidth(dp);
    }

    private interface Value { double of(Point p); }

    @Override
    protected void onDraw(Canvas c) {
        if (data.size() < 2) return;
        float w = getWidth(), h = getHeight();
        float left = 50 * dp, right = w - 4 * dp, titleH = 26 * dp, gap = 24 * dp, timeH = 16 * dp;
        boolean auto = false;                            // Auto power mode ran: one more legend line under the temperatures
        for (Point p : data) if (p.profile != null) { auto = true; break; }
        float band = (h - 4 * (titleH + gap) - timeH - 16 * dp - (auto ? 16 * dp : 0)) / 4f;
        float y = 0;
        Point last = data.get(data.size() - 1);

        // 1. Temperatures
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (Point p : data) for (float v : new float[]{p.npuC, p.cpuC, p.gpuC}) if (v > 0) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
        if (hi - lo < 2) { double m = (hi + lo) / 2; lo = m - 1; hi = m + 1; }
        final double tLo = Math.floor((lo - 0.3) * 10) / 10, tHi = Math.ceil((hi + 0.3) * 10) / 10;
        y = title(c, y, "Temperature (°C)", "", INK, right);
        if (auto) {                                      // Auto power mode: red = Burst, green = Power saver
            for (int i = 0; i < data.size(); i++) {
                String pr = data.get(i).profile;
                if (pr == null) continue;
                fill.setColor("power_saver".equals(pr) ? 0x2234C759 : 0x22FF3B30);
                float x0 = left + (right - left) * Math.max(0, i - 0.5f) / (data.size() - 1);
                float x1 = left + (right - left) * Math.min(data.size() - 1, i + 0.5f) / (data.size() - 1);
                c.drawRect(x0, y, x1, y + band, fill);
            }
        }
        axis(c, left, right, y, band, tLo, tHi, "%.1f");
        plot(c, left, right, y, band, ORANGE, p -> (p.cpuC - tLo) / (tHi - tLo));
        plot(c, left, right, y, band, PURPLE, p -> (p.gpuC - tLo) / (tHi - tLo));
        plot(c, left, right, y, band, RED, p -> (p.npuC - tLo) / (tHi - tLo));
        legend(c, right, y + band + 14 * dp, new String[]{"NPU", "CPU", "GPU"}, new int[]{RED, ORANGE, PURPLE});
        if (auto) legend(c, right, y + band + 30 * dp, new String[]{"Burst", "Power saver"}, new int[]{0x66FF3B30, 0x6634C759});
        y += band + gap + (auto ? 16 * dp : 0);

        // 2. Busy: one line per processor this mode uses, legend with each average
        Value[] busy = {p -> p.npuBusy, p -> p.gpuBusy, p -> p.cpuBusy};
        String[] names = {"NPU", "GPU", "CPU"};
        int[] colors = {BLUE, PURPLE, ORANGE};
        java.util.List<String> legendNames = new java.util.ArrayList<>();
        java.util.List<Integer> legendColors = new java.util.ArrayList<>();
        for (int k = 0; k < 3; k++) {
            if (busy[k].of(last) < 0) continue;
            double avg = 0; for (Point p : data) avg += Math.max(0, busy[k].of(p)); avg /= data.size();
            legendNames.add(String.format("%s %.0f%%", names[k], avg));
            legendColors.add(colors[k]);
        }
        y = title(c, y, "Busy (%)", legendNames.size() == 1 ? "average " + legendNames.get(0).split(" ")[1] : "", INK, right);
        axis(c, left, right, y, band, 0, 100, "%.0f");
        for (int k = 0; k < 3; k++) {
            if (busy[k].of(last) < 0) continue;
            final Value v = busy[k];
            plot(c, left, right, y, band, colors[k], p -> Math.max(0, v.of(p)) / 100);
        }
        int[] lc = new int[legendColors.size()];
        for (int k = 0; k < lc.length; k++) lc[k] = legendColors.get(k);
        legend(c, right, y + band + 14 * dp, legendNames.toArray(new String[0]), lc);
        y += band + gap + 16 * dp;

        // 3. Throughput
        double maxT = 1, avgT = 0;
        for (Point p : data) { maxT = Math.max(maxT, p.samplesPerSec); avgT += p.samplesPerSec; }
        avgT /= data.size();
        final double mt = Math.ceil(maxT / 10) * 10;
        y = title(c, y, "Throughput (samples / s)", String.format("average %.0f /s", avgT), GREEN, right);
        axis(c, left, right, y, band, 0, mt, "%.0f");
        plot(c, left, right, y, band, GREEN, p -> p.samplesPerSec / mt);   // samples finished in each second, as measured
        y += band + gap;

        // 4. Running accuracy, axis around where it settles
        double aLo = 100, aHi = 0;
        for (int i = data.size() / 5; i < data.size(); i++) { aLo = Math.min(aLo, data.get(i).accuracyPct); aHi = Math.max(aHi, data.get(i).accuracyPct); }
        final double accLo = Math.max(0, Math.floor(aLo / 5) * 5 - 5), accHi = Math.min(100, Math.ceil(aHi / 5) * 5 + 5);
        y = title(c, y, "Accuracy so far (%)", String.format("%.1f%%", last.accuracyPct), INK, right);
        axis(c, left, right, y, band, accLo, accHi, "%.0f");
        plot(c, left, right, y, band, INK, p -> (p.accuracyPct - accLo) / (accHi - accLo));

        label.setTextAlign(Paint.Align.LEFT);
        c.drawText("0 s", left, h - 2 * dp, label);
        label.setTextAlign(Paint.Align.CENTER);
        c.drawText(String.format("%d s", (data.size() - 1) / 2), (left + right) / 2, h - 2 * dp, label);
        label.setTextAlign(Paint.Align.RIGHT);
        c.drawText(String.format("%d s", data.size() - 1), right, h - 2 * dp, label);
    }

    private float title(Canvas c, float y, String name, String value, int color, float right) {
        head.setTextAlign(Paint.Align.LEFT);
        head.setColor(INK);
        c.drawText(name, 0, y + 15 * dp, head);
        head.setTextAlign(Paint.Align.RIGHT);
        head.setColor(color);
        c.drawText(value, right, y + 15 * dp, head);
        return y + 26 * dp;
    }

    private void axis(Canvas c, float left, float right, float top, float band, double lo, double hi, String fmt) {
        label.setTextAlign(Paint.Align.RIGHT);
        for (int k = 0; k <= 4; k++) {
            float yy = top + band - band * k / 4;
            c.drawLine(left, yy, right, yy, grid);
            c.drawText(String.format(fmt, lo + (hi - lo) * k / 4), left - 6 * dp, yy + 4 * dp, label);
        }
    }

    private void plot(Canvas c, float left, float right, float top, float band, int color, Value v) {
        Path p = new Path();
        for (int i = 0; i < data.size(); i++) {
            double f = Math.max(0, Math.min(1, v.of(data.get(i))));
            float px = left + (right - left) * i / (float) (data.size() - 1), py = (float) (top + band - f * band);
            if (i == 0) p.moveTo(px, py); else p.lineTo(px, py);
        }
        line.setColor(color);
        c.drawPath(p, line);
    }

    private void legend(Canvas c, float right, float y, String[] names, int[] colors) {
        label.setTextAlign(Paint.Align.LEFT);
        float x = right;
        for (int k = names.length - 1; k >= 0; k--) {
            x -= label.measureText(names[k]);
            c.drawText(names[k], x, y, label);
            x -= 12 * dp;
            fill.setColor(colors[k]);
            c.drawRect(x, y - 8 * dp, x + 8 * dp, y, fill);
            x -= 10 * dp;
        }
    }
}
