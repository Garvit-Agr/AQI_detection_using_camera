package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

import java.util.List;
import java.util.Locale;

/**
 * The dynamic look rate over the last 2 minutes (DynamicRate):
 *   top     readings per second: the rate (blue) between the floor (green) and the ceiling (grey dashed);
 *           every reading taken is a tick on the baseline
 *   bottom  headroom (orange) and need (purple), 0..1, with need's three reasons as thin lines
 */
public class RateGraph extends View {

    private static final int RATE = 0xFF007AFF, FLOOR = 0xFF248A3D, CEILING = 0xFF8E8E93, HEADROOM = 0xFFFF9500, NEED = 0xFFAF52DE;
    private static final int CHANGE = 0xFF30B0C7, UNSURE = 0xFFFF3B30, MAP = 0xFF5856D6, GRID = 0xFFE5E5EA, TEXT = 0xFF8E8E93, INK = 0xFF000000;

    private List<DynamicRate.Point> pts;
    private List<ChangeWatcher.Reading> reads;
    private long nowMs;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public RateGraph(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTextSize(11 * d);
    }

    public static int heightDp() { return 170 + 150 + 24; }

    public void setData(List<DynamicRate.Point> pts, List<ChangeWatcher.Reading> reads, long nowMs) {
        this.pts = pts;
        this.reads = reads;
        this.nowMs = nowMs;
        invalidate();
    }

    private float x(long t, float left, float right) {
        return left + (right - left) * (1 - (nowMs - t) / (float) DynamicRate.HISTORY_MS);
    }

    private interface Value { double of(DynamicRate.Point p); }

    private void curve(Canvas c, Value v, double max, float left, float right, float top, float bottom, int color, float width, boolean dashed) {
        if (pts == null || pts.isEmpty()) return;
        Path path = new Path();
        boolean first = true;
        for (DynamicRate.Point p : pts) {
            float px = x(p.timeMs, left, right), py = (float) (bottom - Math.min(max, v.of(p)) / max * (bottom - top));
            if (first) { path.moveTo(px, py); first = false; } else path.lineTo(px, py);
        }
        line.setColor(color);
        line.setStrokeWidth(width * d);
        line.setPathEffect(dashed ? new DashPathEffect(new float[]{6 * d, 4 * d}, 0) : null);
        c.drawPath(path, line);
        line.setPathEffect(null);
    }

    private float legend(Canvas c, String name, int color, float lx, float y) {
        line.setColor(color);
        line.setStrokeWidth(2 * d);
        c.drawLine(lx, y - 4 * d, lx + 12 * d, y - 4 * d, line);
        text.setColor(INK);
        c.drawText(name, lx + 15 * d, y, text);
        return lx + 15 * d + text.measureText(name) + 12 * d;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), left = 34 * d, right = w - 6 * d;
        text.setTextAlign(Paint.Align.LEFT);

        // ---- top: the rate between its floor and ceiling ----
        float top = 0, plotTop = 36 * d, plotBottom = 160 * d;
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(INK);
        c.drawText("Readings per second", left, top + 13 * d, text);
        text.setTypeface(Typeface.DEFAULT);
        float lx = legend(c, "rate", RATE, left, top + 29 * d);
        lx = legend(c, "floor", FLOOR, lx, top + 29 * d);
        legend(c, "ceiling", CEILING, lx, top + 29 * d);
        double max = 0.5;
        if (pts != null) for (DynamicRate.Point p : pts) max = Math.max(max, p.ceiling);
        max *= 1.1;
        text.setColor(TEXT);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(String.format(Locale.US, "%.1f", max), left - 4 * d, plotTop + 8 * d, text);
        c.drawText("0", left - 4 * d, plotBottom, text);
        text.setTextAlign(Paint.Align.LEFT);
        line.setColor(GRID);
        line.setStrokeWidth(1 * d);
        c.drawLine(left, plotBottom, right, plotBottom, line);
        if (reads != null) {                                         // the readings actually taken
            for (ChangeWatcher.Reading r : reads) {
                float rx = x(r.timeMs, left, right);
                if (rx < left) continue;
                line.setColor(r.triggered ? 0xFFFF3B30 : INK);
                line.setStrokeWidth(1.5f * d);
                c.drawLine(rx, plotBottom, rx, plotBottom - 8 * d, line);
            }
        }
        curve(c, p -> p.ceiling, max, left, right, plotTop, plotBottom, CEILING, 1.5f, true);
        curve(c, p -> p.floor, max, left, right, plotTop, plotBottom, FLOOR, 2, false);
        curve(c, p -> p.rate, max, left, right, plotTop, plotBottom, RATE, 2.5f, false);

        // ---- bottom: headroom and need ----
        top = 170 * d; plotTop = top + 52 * d; plotBottom = top + 142 * d;
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(INK);
        c.drawText("Headroom and need (0 to 1)", left, top + 13 * d, text);
        text.setTypeface(Typeface.DEFAULT);
        lx = legend(c, "headroom", HEADROOM, left, top + 29 * d);
        legend(c, "need", NEED, lx, top + 29 * d);
        lx = legend(c, "change", CHANGE, left, top + 44 * d);
        lx = legend(c, "unsure", UNSURE, lx, top + 44 * d);
        legend(c, "map", MAP, lx, top + 44 * d);
        text.setColor(TEXT);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("1", left - 4 * d, plotTop + 8 * d, text);
        c.drawText("0", left - 4 * d, plotBottom, text);
        text.setTextAlign(Paint.Align.LEFT);
        line.setColor(GRID);
        line.setStrokeWidth(1 * d);
        c.drawLine(left, plotBottom, right, plotBottom, line);
        c.drawLine(left, plotTop, right, plotTop, line);
        curve(c, p -> p.needChange, 1, left, right, plotTop, plotBottom, CHANGE, 1, false);
        curve(c, p -> p.needUnsure, 1, left, right, plotTop, plotBottom, UNSURE, 1, false);
        curve(c, p -> p.needMap, 1, left, right, plotTop, plotBottom, MAP, 1, false);
        curve(c, p -> p.headroom, 1, left, right, plotTop, plotBottom, HEADROOM, 2.5f, false);
        curve(c, p -> p.need, 1, left, right, plotTop, plotBottom, NEED, 2.5f, false);

        // time axis
        text.setColor(TEXT);
        String[] labels = {"-2:00", "-1:30", "-1:00", "-0:30", "now"};
        for (int k = 0; k <= 4; k++) {
            text.setTextAlign(k == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);
            c.drawText(labels[k], k == 4 ? right : left + (right - left) * k / 4f, plotBottom + 16 * d, text);
        }
        text.setTextAlign(Paint.Align.LEFT);
    }
}
