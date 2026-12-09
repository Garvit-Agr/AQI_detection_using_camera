package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** A 6x6 heatmap: rows = true class, columns = the model's class; the diagonal is "right". */
public class ConfusionView extends View {

    private static final String[] SHORT = {"G", "S", "M", "P", "VP", "Sev"};
    private final int[][] m = new int[6][6];
    private final Paint cell = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;
    private final String rowName, colName;

    public ConfusionView(Context c, String rowName, String colName) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        this.rowName = rowName;
        this.colName = colName;
        text.setTextAlign(Paint.Align.CENTER);
    }

    public void set(int[][] counts) {
        for (int i = 0; i < 6; i++) System.arraycopy(counts[i], 0, m[i], 0, 6);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), left = 46 * d, top = 26 * d;
        float size = Math.min((w - left) / 6, (h - top - 4 * d) / 6);
        int max = 1;
        for (int[] row : m) for (int v : row) max = Math.max(max, v);
        text.setTextSize(11 * d);
        text.setColor(UiKit.MUTED);
        text.setTypeface(Typeface.DEFAULT);
        c.drawText(colName + " →", left + size * 3, 10 * d, text);
        for (int k = 0; k < 6; k++) {
            c.drawText(SHORT[k], left + size * (k + 0.5f), top - 4 * d, text);
            c.drawText(SHORT[k], left - 14 * d, top + size * (k + 0.5f) + 4 * d, text);
        }
        c.save();
        c.rotate(-90, 8 * d, top + size * 3);
        c.drawText(rowName + " →", 8 * d, top + size * 3 + 4 * d, text);
        c.restore();
        for (int i = 0; i < 6; i++) {
            for (int j = 0; j < 6; j++) {
                float x = left + size * j, y = top + size * i;
                r.set(x + 1.5f * d, y + 1.5f * d, x + size - 1.5f * d, y + size - 1.5f * d);
                double f = Math.sqrt((double) m[i][j] / max);
                int base = i == j ? UiKit.GREEN : UiKit.RED;
                int alpha = m[i][j] == 0 ? 0 : (int) (40 + 215 * f);
                cell.setColor(m[i][j] == 0 ? 0xFFF4F5F9 : (base & 0x00FFFFFF) | (alpha << 24));
                c.drawRoundRect(r, 6 * d, 6 * d, cell);
                if (m[i][j] > 0) {
                    text.setTextSize(12 * d);
                    text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                    text.setColor(f > 0.55 ? 0xFFFFFFFF : UiKit.INK);
                    c.drawText(String.valueOf(m[i][j]), x + size / 2, y + size / 2 + 4 * d, text);
                }
            }
        }
    }
}
