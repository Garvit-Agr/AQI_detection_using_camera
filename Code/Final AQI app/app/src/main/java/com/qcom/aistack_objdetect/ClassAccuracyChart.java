package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.Locale;

/** Vertical bars, one per AQI class, in the class colour: how many of that class the model got right. */
public class ClassAccuracyChart extends View {

    private static final String[] SHORT = {"Good", "Satisf.", "Moderate", "Poor", "V. Poor", "Severe"};
    private final int[] total = new int[6], correct = new int[6];
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;

    public ClassAccuracyChart(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void set(int[] total, int[] correct) {
        System.arraycopy(total, 0, this.total, 0, 6);
        System.arraycopy(correct, 0, this.correct, 0, 6);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), top = 22 * d, bottom = h - 34 * d, slot = w / 6, bw = slot * 0.56f;
        for (int k = 0; k < 6; k++) {
            float cx = slot * (k + 0.5f);
            r.set(cx - bw / 2, top, cx + bw / 2, bottom);
            bar.setColor(0xFFEDEFF5);
            c.drawRoundRect(r, 8 * d, 8 * d, bar);
            double f = total[k] == 0 ? 0 : (double) correct[k] / total[k];
            r.top = (float) (bottom - (bottom - top) * f);
            bar.setColor(ClassBars.COLORS[k]);
            if (f > 0) c.drawRoundRect(r, 8 * d, 8 * d, bar);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            text.setTextSize(13 * d);
            text.setColor(UiKit.INK);
            c.drawText(total[k] == 0 ? "–" : String.format(Locale.US, "%.0f%%", 100 * f), cx, Math.max(top - 6 * d, r.top - 6 * d), text);
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(11 * d);
            text.setColor(UiKit.MUTED);
            c.drawText(SHORT[k], cx, bottom + 15 * d, text);
            c.drawText(String.format(Locale.US, "%,d", total[k]), cx, bottom + 29 * d, text);
        }
    }
}
