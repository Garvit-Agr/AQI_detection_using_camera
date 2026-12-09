package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

/** The whole drive as two strips: the Air Node's class (top) and the model's (bottom), with a playhead. */
public class DriveTimelineView extends View {

    public interface OnSeek {
        void seek(int second);
        default void start() { }
        default void preview(int second) { }
    }

    private int[] truth = new int[0], pred = new int[0];
    private int head = -1;
    private boolean upToHead;
    private OnSeek onSeek;
    private static final int BLOCK_S = 5;                   // the timeline is drawn in 5 s blocks
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Path pointer = new android.graphics.Path();
    private final float d;

    public DriveTimelineView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStrokeWidth(4f * d);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setColor(UiKit.INK);
        grid.setStrokeWidth(1f * d);
    }

    public void setData(int[] truth, int[] pred) { this.truth = truth; this.pred = pred; invalidate(); }
    public void setHead(int second) { head = second; invalidate(); }
    public void setOnSeek(OnSeek s) { onSeek = s; }
    /** Show both strips only up to the playhead: what has happened so far, nothing ahead. */
    public void setUpToHead(boolean on) { upToHead = on; invalidate(); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (onSeek == null || truth.length == 0) return false;
        float left = 70 * d;
        int s = Math.max(0, Math.min(truth.length - 1,
                Math.round((e.getX() - left) / Math.max(1, getWidth() - left) * (truth.length - 1))));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                onSeek.start();
                onSeek.preview(s);
                break;
            case MotionEvent.ACTION_MOVE:
                onSeek.preview(s);
                break;
            case MotionEvent.ACTION_UP:
                onSeek.seek(s);
                performClick();
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            case MotionEvent.ACTION_CANCEL:
                onSeek.seek(Math.max(0, head));
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), left = 70 * d, gap = 8 * d, top = upToHead ? 22 * d : 0;
        float rowH = (h - top - 22 * d - gap) / 2, bottom = top + 2 * rowH + gap;
        text.setTextSize(12 * d);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(UiKit.INK);
        c.drawText("Air Node", 0, top + rowH / 2 + 5 * d, text);
        c.drawText("Model", 0, top + rowH + gap + rowH / 2 + 5 * d, text);
        int last = upToHead ? head : Integer.MAX_VALUE;
        // up to the playhead: the scale grows one 5 s block at a time, so "now" always sits in the newest block
        int n = upToHead ? Math.max(BLOCK_S, (Math.max(0, head) / BLOCK_S + 1) * BLOCK_S) : Math.max(1, truth.length);
        strip(c, truth, left, top, w, rowH, last, n);
        strip(c, pred, left, top + rowH + gap, w, rowH, last, n);

        // 5 s blocks: a thin gap between blocks and a tick under each; labels at a readable step
        fill.setColor(0xFFFFFFFF);
        text.setTypeface(Typeface.DEFAULT);
        text.setColor(UiKit.MUTED);
        text.setTextSize(10 * d);
        int step = n <= 30 ? 5 : n <= 60 ? 15 : 30;
        for (int t = 0; t <= n; t += BLOCK_S) {
            float x = left + (w - left) * t / n;
            if (t > 0 && t < n) c.drawRect(x - 0.75f * d, top, x + 0.75f * d, bottom, fill);
            grid.setColor(UiKit.MUTED);
            c.drawLine(x, bottom + 2 * d, x, bottom + (t % step == 0 ? 7 : 4) * d, grid);
            if (t % step == 0) {
                text.setTextAlign(t == 0 ? Paint.Align.LEFT : t == n ? Paint.Align.RIGHT : Paint.Align.CENTER);
                c.drawText(clock(t), x, h - 2 * d, text);
            }
        }
        text.setTextAlign(Paint.Align.LEFT);

        // the cursor at the current second
        if (head >= 0) {
            float x = left + (w - left) * (Math.min(head, n - 1) + 0.5f) / n;
            c.drawLine(x, top - 4 * d, x, bottom + 2 * d, line);
            if (upToHead) {
                pointer.reset();
                pointer.moveTo(x - 6 * d, top - 8 * d);
                pointer.lineTo(x + 6 * d, top - 8 * d);
                pointer.lineTo(x, top - 1 * d);
                pointer.close();
                fill.setColor(UiKit.INK);
                c.drawPath(pointer, fill);
                String now = "now " + clock(Math.max(0, head));
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setTextSize(11 * d);
                float tw = text.measureText(now) + 12 * d, lx = Math.max(left, Math.min(w - tw, x - tw / 2));
                c.drawRoundRect(lx, top - 22 * d, lx + tw, top - 9 * d, 7 * d, 7 * d, fill);
                text.setColor(0xFFFFFFFF);
                c.drawText(now, lx + 6 * d, top - 12 * d, text);
            }
        }
    }

    private static String clock(int seconds) { return String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60); }

    private void strip(Canvas c, int[] cls, float x0, float y0, float x1, float hh, int last, int n) {
        fill.setColor(UiKit.SOFT);
        c.drawRect(x0, y0, x1, y0 + hh, fill);
        for (int i = 0; i < cls.length && i <= last; i++) {
            if (cls[i] < 0 || cls[i] > 5) continue;
            float a = x0 + (x1 - x0) * i / n, b = x0 + (x1 - x0) * (i + 1) / n;
            fill.setColor(DemoFleet.AQI_COLORS[cls[i]]);
            c.drawRect(a, y0, b + 0.6f, y0 + hh, fill);
        }
    }
}
