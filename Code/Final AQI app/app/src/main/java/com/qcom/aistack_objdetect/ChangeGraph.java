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
 * The change watcher's last 2 minutes (ChangeWatcher):
 *   four small panels: haze, visibility, brightness and colour as measured on the camera frames
 *   one panel: how far each is from its normal value, in units of its usual wobble, with the trigger line (3×)
 * Every reading is a vertical line through all panels: grey = the rule's turn, red = triggered by a change (labelled).
 */
public class ChangeGraph extends View {

    private static final int[] COLORS = {0xFF007AFF, 0xFF30B0C7, 0xFFFF9500, 0xFFAF52DE};    // haze, visibility, brightness, colour
    private static final String[] TITLES = {"Haze (dark channel)", "Visibility (contrast of the top third)", "Brightness", "Colour (blue / red of the sky)"};
    private static final int RULE = 0xFFC7C7CC, TRIGGERED = 0xFFFF3B30, GRID = 0xFFE5E5EA, TEXT = 0xFF8E8E93, INK = 0xFF000000;

    private List<ChangeWatcher.Point> pts;
    private List<ChangeWatcher.Reading> reads;
    private long nowMs;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public ChangeGraph(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * d);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTextSize(11 * d);
        mark.setStyle(Paint.Style.STROKE);
    }

    /** Height for a given width: four small panels and the change panel. */
    public static int heightDp() { return 4 * 78 + 150 + 24; }

    public void setData(List<ChangeWatcher.Point> pts, List<ChangeWatcher.Reading> reads, long nowMs) {
        this.pts = pts;
        this.reads = reads;
        this.nowMs = nowMs;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), left = 34 * d, right = w - 6 * d;
        float y = 0;
        for (int i = 0; i < 4; i++) {
            drawValues(c, i, left, right, y, y + 78 * d);
            y += 78 * d;
        }
        drawChange(c, left, right, y, y + 150 * d);
        y += 150 * d;
        // time axis
        text.setColor(TEXT);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextAlign(Paint.Align.CENTER);
        String[] labels = {"-2:00", "-1:30", "-1:00", "-0:30", "now"};
        for (int k = 0; k <= 4; k++) {
            text.setTextAlign(k == 4 ? Paint.Align.RIGHT : Paint.Align.CENTER);     // "now" ends at the right edge
            c.drawText(labels[k], k == 4 ? right : left + (right - left) * k / 4f, y + 16 * d, text);
        }
        text.setTextAlign(Paint.Align.LEFT);
    }

    private float x(long t, float left, float right) {
        return left + (right - left) * (1 - (nowMs - t) / (float) ChangeWatcher.HISTORY_MS);
    }

    /** One raw number over time, with its own scale. */
    private void drawValues(Canvas c, int i, float left, float right, float top, float bottom) {
        float plotTop = top + 20 * d, plotBottom = bottom - 8 * d;
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(COLORS[i]);
        c.drawText(TITLES[i], left, top + 13 * d, text);
        if (pts == null || pts.isEmpty()) return;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        for (ChangeWatcher.Point p : pts) { lo = Math.min(lo, p.value[i]); hi = Math.max(hi, p.value[i]); }
        double pad = Math.max((hi - lo) * 0.15, Math.abs(hi) * 0.02 + 1e-4);
        lo -= pad; hi += pad;
        text.setTypeface(Typeface.DEFAULT);
        text.setColor(TEXT);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(fmt(hi), left - 4 * d, plotTop + 8 * d, text);
        c.drawText(fmt(lo), left - 4 * d, plotBottom, text);
        text.setTextAlign(Paint.Align.LEFT);
        ChangeWatcher.Point lastP = pts.get(pts.size() - 1);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setColor(INK);
        c.drawText(fmt(lastP.value[i]), right, top + 13 * d, text);
        text.setTextAlign(Paint.Align.LEFT);
        mark.setColor(GRID);
        mark.setStrokeWidth(1 * d);
        mark.setPathEffect(null);
        c.drawLine(left, plotBottom, right, plotBottom, mark);
        drawReadings(c, left, right, plotTop, plotBottom, false);
        Path path = new Path();
        boolean first = true;
        for (ChangeWatcher.Point p : pts) {
            float px = x(p.timeMs, left, right), py = (float) (plotBottom - (p.value[i] - lo) / (hi - lo) * (plotBottom - plotTop));
            if (first) { path.moveTo(px, py); first = false; } else path.lineTo(px, py);
        }
        line.setColor(COLORS[i]);
        c.drawPath(path, line);
    }

    /** Change from normal for all four, the trigger line, and the readings with their reasons. */
    private void drawChange(Canvas c, float left, float right, float top, float bottom) {
        float plotTop = top + 34 * d, plotBottom = bottom - 8 * d;
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(INK);
        c.drawText("Change from normal (× usual wobble)", left, top + 13 * d, text);
        // legend
        text.setTypeface(Typeface.DEFAULT);
        float lx = left;
        for (int i = 0; i < 4; i++) {
            line.setColor(COLORS[i]);
            c.drawLine(lx, top + 25 * d, lx + 12 * d, top + 25 * d, line);
            text.setColor(INK);
            c.drawText(ChangeWatcher.NAMES[i], lx + 15 * d, top + 29 * d, text);
            lx += 15 * d + text.measureText(ChangeWatcher.NAMES[i]) + 12 * d;
        }
        double max = 8;
        text.setColor(TEXT);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("8×", left - 4 * d, plotTop + 8 * d, text);
        c.drawText("0", left - 4 * d, plotBottom, text);
        float ty = (float) (plotBottom - ChangeWatcher.TRIGGER / max * (plotBottom - plotTop));
        text.setColor(TRIGGERED);
        c.drawText("3×", left - 4 * d, ty + 4 * d, text);
        text.setTextAlign(Paint.Align.LEFT);
        mark.setColor(GRID);
        mark.setStrokeWidth(1 * d);
        mark.setPathEffect(null);
        c.drawLine(left, plotBottom, right, plotBottom, mark);
        mark.setColor(TRIGGERED);
        mark.setPathEffect(new DashPathEffect(new float[]{6 * d, 4 * d}, 0));
        c.drawLine(left, ty, right, ty, mark);
        mark.setPathEffect(null);
        drawReadings(c, left, right, plotTop, plotBottom, true);
        if (pts == null || pts.isEmpty()) return;
        for (int i = 0; i < 4; i++) {
            Path path = new Path();
            boolean first = true;
            for (ChangeWatcher.Point p : pts) {
                float px = x(p.timeMs, left, right), py = (float) (plotBottom - Math.min(max, p.change[i]) / max * (plotBottom - plotTop));
                if (first) { path.moveTo(px, py); first = false; } else path.lineTo(px, py);
            }
            line.setColor(COLORS[i]);
            c.drawPath(path, line);
        }
    }

    /** Vertical lines for the readings; in the change panel the triggered ones also get their reason. */
    private void drawReadings(Canvas c, float left, float right, float top, float bottom, boolean labels) {
        if (reads == null) return;
        float lastLabelX = -1e9f;
        for (ChangeWatcher.Reading r : reads) {
            float rx = x(r.timeMs, left, right);
            if (rx < left) continue;
            mark.setColor(r.triggered ? TRIGGERED : RULE);
            mark.setStrokeWidth((r.triggered ? 2 : 1) * d);
            c.drawLine(rx, top, rx, bottom, mark);
            if (labels && r.triggered && rx - lastLabelX > 70 * d) {
                text.setColor(TRIGGERED);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                float tw = text.measureText(r.what);
                c.drawText(r.what, Math.min(rx + 3 * d, right - tw), top + 10 * d, text);
                text.setTypeface(Typeface.DEFAULT);
                lastLabelX = rx;
            }
        }
    }

    private static String fmt(double v) {
        return Math.abs(v) >= 10 ? String.format(Locale.US, "%.1f", v) : String.format(Locale.US, "%.3f", v);
    }
}
