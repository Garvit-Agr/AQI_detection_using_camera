package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;
import java.util.Locale;

/** A stacked bar and aligned stage timings from the same completed readings. */
final class LabStagesView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String[] labels = {"File decode", "Preprocess + app", "NPU call", "Postprocess"};
    private final int[] colors = {UiKit.TEAL, UiKit.PURPLE, UiKit.BLUE, UiKit.ORANGE};
    private final double[] ms = new double[4];
    private final float d;
    LabStagesView(Context c) { super(c); d = getResources().getDisplayMetrics().density; }
    LabStagesView labels(String[] l) { labels = l; invalidate(); return this; }
    void set(double[] sums, double divisor) {
        for (int i = 0; i < ms.length; i++) ms[i] = Math.max(0, sums[i] / divisor);
        invalidate();
    }
    @Override protected void onDraw(Canvas c) {
        double total = 0; for (double v : ms) total += v;
        float x = 0, width = getWidth();
        for (int i = 0; i < ms.length; i++) {
            float next = x + (float)(width * ms[i] / Math.max(.001, total));
            paint.setColor(colors[i]); c.drawRect(x, 0, next, 19 * d, paint); x = next;
        }
        paint.setTextSize(12 * d);
        for (int i = 0; i < ms.length; i++) {
            float y = (45 + i * 29) * d;
            paint.setColor(colors[i]); c.drawCircle(4 * d, y - 4 * d, 3 * d, paint);
            paint.setColor(UiKit.INK); c.drawText(labels[i], 15 * d, y, paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            c.drawText(String.format(Locale.US, "%.1f ms  ·  %.0f%%", ms[i], 100 * ms[i] / Math.max(.001, total)), width, y, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }
}
