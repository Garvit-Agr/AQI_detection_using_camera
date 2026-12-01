package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The map's memory for one area (the demo's memory spot), over drive time:
 *   line + band   which class the map says there and how unsure it is (the band widens as the readings age)
 *   dots          the buses' readings in that area (the class each said; number = bus)
 * Each new reading pulls the estimate towards it by how sure it is compared with what the map already knows.
 */
public class MemoryGraph extends View {

    private static final int INK = 0xFF000000, TEXT = 0xFF8E8E93, GRID = 0xFFE5E5EA, LINE = 0xFF5856D6;
    private DemoFleet fleet;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public MemoryGraph(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTextSize(11 * d);
    }

    public void setFleet(DemoFleet f) { fleet = f; invalidate(); }

    // the six classes as equal bands; inside a band the position follows the class edges (0 50 100 200 300 400 500)
    private static final double[] EDGE = {0, 50, 100, 200, 300, 400, 500};
    private static final String[] SHORT = {"Good", "Satisf.", "Moderate", "Poor", "V. Poor", "Severe"};

    private static double band(double v) {
        v = Math.max(0, Math.min(499.9, v));
        for (int k = 0; k < 6; k++) if (v < EDGE[k + 1]) return k + (v - EDGE[k]) / (EDGE[k + 1] - EDGE[k]);
        return 6;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (fleet == null) return;
        float w = getWidth(), h = getHeight(), left = 58 * d, right = w - 8 * d, top = 6 * d, bottom = h - 22 * d;
        List<double[]> s;
        synchronized (fleet.memorySeries) { s = new ArrayList<>(fleet.memorySeries); }
        List<DemoFleet.Reading> r;
        synchronized (fleet.memoryReadings) { r = new ArrayList<>(fleet.memoryReadings); }
        double now = fleet.driveS();
        double xMax = Math.max(330, now * 1.05);           // the first minute of video (5 min of driving) fills the width
        double rows = 5;                                  // Good .. Very Poor; Severe only if needed
        for (double[] p : s) if (p[1] + p[2] > 400) rows = 6;
        for (DemoFleet.Reading p : r) if (p.cat == 5) rows = 6;
        final double yMax = rows;

        text.setTypeface(Typeface.DEFAULT);
        // the class bands
        text.setTextAlign(Paint.Align.RIGHT);
        for (int k = 0; k < rows; k++) {
            float y0 = (float) (bottom - (k + 1) / yMax * (bottom - top)), y1 = (float) (bottom - k / yMax * (bottom - top));
            fill.setColor(DemoFleet.AQI_COLORS[k]);
            fill.setAlpha(28);
            c.drawRect(left, y0, right, y1, fill);
            fill.setAlpha(255);
            text.setColor(DemoFleet.AQI_TEXT[k]);
            c.drawText(SHORT[k], left - 4 * d, (y0 + y1) / 2 + 4 * d, text);
        }
        text.setTextAlign(Paint.Align.LEFT);

        // what the map says (line) and how unsure (band)
        if (s.size() >= 2) {
            Path unsure = new Path(), mid = new Path();
            for (int i = 0; i < s.size(); i++) {
                float px = (float) (left + s.get(i)[0] / xMax * (right - left));
                float py = (float) (bottom - Math.min(yMax, band(s.get(i)[1] + s.get(i)[2])) / yMax * (bottom - top));
                if (i == 0) unsure.moveTo(px, py); else unsure.lineTo(px, py);
            }
            for (int i = s.size() - 1; i >= 0; i--) {
                float px = (float) (left + s.get(i)[0] / xMax * (right - left));
                float py = (float) (bottom - band(Math.max(0, s.get(i)[1] - s.get(i)[2])) / yMax * (bottom - top));
                unsure.lineTo(px, py);
            }
            unsure.close();
            fill.setColor(0x405856D6);
            c.drawPath(unsure, fill);
            for (int i = 0; i < s.size(); i++) {
                float px = (float) (left + s.get(i)[0] / xMax * (right - left));
                float py = (float) (bottom - Math.min(yMax, band(s.get(i)[1])) / yMax * (bottom - top));
                if (i == 0) mid.moveTo(px, py); else mid.lineTo(px, py);
            }
            line.setColor(LINE);
            line.setStrokeWidth(2.5f * d);
            c.drawPath(mid, line);
        }
        // the readings: in the middle of the class each one said
        text.setTextSize(10 * d);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        int lastBus = -1, labels = 0;
        for (DemoFleet.Reading p : r) {
            float px = (float) (left + p.driveS / xMax * (right - left));
            float py = (float) (bottom - (p.cat + 0.5) / yMax * (bottom - top));
            fill.setColor(DemoFleet.AQI_COLORS[p.cat]);
            c.drawCircle(px, py, 6 * d, fill);
            line.setColor(0xFFFFFFFF);
            line.setStrokeWidth(2 * d);
            c.drawCircle(px, py, 6 * d, line);
            if (p.bus != lastBus) {                       // label each bus once, at its first reading here
                text.setColor(INK);
                c.drawText(busOf(p), px - 10 * d, labels++ % 2 == 0 ? py - 10 * d : py + 18 * d, text);   // alternate above / below
            }
            lastBus = p.bus;
        }
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(11 * d);
        // now
        float nx = (float) (left + now / xMax * (right - left));
        line.setColor(0x55000000);
        line.setStrokeWidth(1 * d);
        c.drawLine(nx, top, nx, bottom, line);
        // time axis (drive time)
        text.setColor(TEXT);
        for (int k = 0; k <= 4; k++) {
            double t = xMax * k / 4;
            text.setTextAlign(k == 0 ? Paint.Align.LEFT : k == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            c.drawText(String.format(Locale.US, "%d min", Math.round(t / 60)), left + (right - left) * k / 4f, h - 6 * d, text);
        }
        text.setTextAlign(Paint.Align.LEFT);
        if (r.isEmpty()) {
            text.setColor(TEXT);
            c.drawText("Waiting for the first bus to pass", left + 8 * d, (top + bottom) / 2, text);
        }
    }

    private String busOf(DemoFleet.Reading p) {
        return "Bus " + p.bus;
    }
}
