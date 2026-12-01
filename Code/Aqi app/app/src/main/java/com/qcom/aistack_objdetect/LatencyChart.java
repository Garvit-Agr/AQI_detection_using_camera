package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/**
 * The latency test's result: one stacked bar per input (median ms of each stage), the total at the end of the bar.
 */
public class LatencyChart extends View {

    private static final String[] STAGES = {"read", "haze", "TTA views", "prepare", "NPU", "trees"};
    private static final int[] COLORS = {0xFF8E8E93, 0xFF30B0C7, 0xFFAF52DE, 0xFFFF9500, 0xFF007AFF, 0xFF34C759};
    private static final String[] SHORT = {"Memory · photos", "Memory · video", "Live camera"};
    private double[][] data = new double[3][];
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;

    public LatencyChart(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
    }

    public static int heightDp() { return 60 + 3 * 56; }

    public void setData(double[][] s) { data = s; invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), left = 4 * d, right = w - 56 * d;
        // legend
        text.setTextSize(11 * d);
        text.setTypeface(Typeface.DEFAULT);
        float lx = left, ly = 14 * d;
        for (int k = 0; k < STAGES.length; k++) {
            float tw = text.measureText(STAGES[k]);
            if (lx + 14 * d + tw > w) { lx = left; ly += 18 * d; }
            fill.setColor(COLORS[k]);
            c.drawRect(lx, ly - 9 * d, lx + 10 * d, ly + 1 * d, fill);
            text.setColor(0xFF3C3C43);
            c.drawText(STAGES[k], lx + 14 * d, ly, text);
            lx += 14 * d + tw + 12 * d;
        }
        double max = 1;
        for (double[] s : data) if (s != null) max = Math.max(max, s[0] + s[1] + s[2] + s[3] + s[4] + s[5]);
        float top = 60 * d;
        for (int k = 0; k < 3; k++) {
            float y = top + k * 56 * d;
            text.setColor(0xFF000000);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(13 * d);
            c.drawText(SHORT[k], left, y, text);
            double[] s = data == null ? null : data[k];
            if (s == null) {
                text.setTypeface(Typeface.DEFAULT);
                text.setColor(0xFF8E8E93);
                c.drawText("not run", left, y + 24 * d, text);
                continue;
            }
            float x = left;
            for (int st = 0; st < 6; st++) {
                float bw = (float) (s[st] / max * (right - left));
                fill.setColor(COLORS[st]);
                r.set(x, y + 8 * d, x + bw, y + 30 * d);
                c.drawRect(r, fill);
                x += bw;
            }
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setColor(0xFF000000);
            c.drawText(String.format(Locale.US, "%.0f ms", s[6]), x + 6 * d, y + 25 * d, text);
        }
    }
}
