package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/** Six horizontal bars, one per CPCB class: how sure the model is of each. */
public class ClassBars extends View {

    static final String[] NAMES = {"Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe"};
    static final int[] COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};

    private final double[] p = new double[6];
    private int truth = -1;
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;

    public ClassBars(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
    }

    /** Probabilities 0..1 for the six classes, and the true class to mark (-1 = none). */
    public void set(double[] probs, int truth) {
        for (int k = 0; k < 6; k++) p[k] = probs == null || k >= probs.length || !Double.isFinite(probs[k]) ? 0 : Math.max(0, Math.min(1, probs[k]));
        this.truth = truth;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), rowH = h / 6f, label = Math.min(96 * d, w * .38f), right = 36 * d;
        if (w < 100 * d || h <= 0) return;
        int best = -1;
        for (int k = 0; k < 6; k++) if (p[k] > 0 && (best < 0 || p[k] > p[best])) best = k;
        for (int k = 0; k < 6; k++) {
            float y = k * rowH, mid = y + rowH / 2;
            text.setTextSize(11 * d);
            text.setTypeface(k == best ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            text.setColor(k == best ? UiKit.INK : UiKit.MUTED);
            text.setTextAlign(Paint.Align.LEFT);
            c.drawText((k == truth ? "● " : "") + NAMES[k], 0, mid + 5 * d, text);
            r.set(label, mid - rowH * 0.3f, w - right, mid + rowH * 0.3f);
            bar.setColor(UiKit.SOFT);
            c.drawRoundRect(r, rowH * 0.3f, rowH * 0.3f, bar);
            r.right = (float) (label + (w - right - label) * p[k]);
            bar.setColor(COLORS[k]);
            c.drawRoundRect(r, rowH * 0.3f, rowH * 0.3f, bar);
            text.setTextAlign(Paint.Align.RIGHT);
            text.setColor(k == best ? UiKit.INK : UiKit.MUTED);
            c.drawText(best < 0 ? "–" : String.format(Locale.US, "%.0f%%", 100 * p[k]), w, mid + 5 * d, text);
        }
    }
}
