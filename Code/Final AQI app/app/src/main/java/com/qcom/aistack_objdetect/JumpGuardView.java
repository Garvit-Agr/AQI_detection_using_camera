package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The jump guard at work: the last readings as two rows, what the model said and what the screen showed.
 */
final class JumpGuardView extends View {

    private static final int KEEP = 20;
    private static final String[] SHORT = {"G", "S", "M", "P", "VP", "Sv"};

    private static final class Step {
        final int said, shown;
        final boolean held, confirmed;
        Step(int said, int shown, boolean held, boolean confirmed) {
            this.said = said; this.shown = shown; this.held = held; this.confirmed = confirmed;
        }
    }

    private final List<Step> steps = new ArrayList<>();
    private int total;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float d;

    JumpGuardView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        setContentDescription("Jump guard: what the model said and what the screen showed");
    }

    /** One reading: the model's class, the class shown, held back, and whether it confirmed a held jump. */
    void add(int said, int shown, boolean held, boolean confirmed) {
        steps.add(new Step(said, shown, held, confirmed));
        while (steps.size() > KEEP) steps.remove(0);
        total++;
        invalidate();
    }

    void clear() {
        steps.clear();
        total = 0;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), left = 64 * d, top = 26 * d, rowH = 30 * d, gap = 8 * d;
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setTextSize(13 * d);
        text.setColor(UiKit.INK);
        c.drawText(String.format(Locale.US, "%d readings", total), 0, 14 * d, text);
        text.setTextSize(12 * d);
        c.drawText("Model", 0, top + rowH / 2 + 4 * d, text);
        c.drawText("Shown", 0, top + rowH + gap + rowH / 2 + 4 * d, text);

        float cw = (w - left) / KEEP;
        if (steps.isEmpty()) {
            text.setColor(UiKit.MUTED);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("Waiting for readings", (left + w) / 2, top + rowH + 4 * d, text);
            text.setTextAlign(Paint.Align.LEFT);
        }
        text.setTextAlign(Paint.Align.CENTER);
        text.setTextSize(Math.min(9 * d, cw * 0.42f));
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            float x0 = left + (KEEP - steps.size() + i) * cw + 1.5f * d, x1 = x0 + cw - 3 * d, cx = (x0 + x1) / 2;
            block(c, x0, top, x1, top + rowH, s.said, cx);
            block(c, x0, top + rowH + gap, x1, top + 2 * rowH + gap, s.shown, cx);
        }
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(11 * d);
        text.setColor(UiKit.MUTED);
        float ty = top + 2 * rowH + gap + 20 * d;
        text.setTextAlign(Paint.Align.LEFT);
        c.drawText("older  ←", left, ty, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("→  newest", w, ty, text);
        text.setTextAlign(Paint.Align.LEFT);
    }

    private void block(Canvas c, float x0, float y0, float x1, float y1, int cls, float cx) {
        if (cls < 0 || cls > 5) return;
        fill.setColor(ClassBars.COLORS[cls]);
        r.set(x0, y0, x1, y1);
        c.drawRoundRect(r, 4 * d, 4 * d, fill);
        text.setColor(cls >= 4 ? 0xFFFFFFFF : UiKit.INK);
        c.drawText(SHORT[cls], cx, (y0 + y1) / 2 + 3 * d, text);
    }

    /** Height the view needs, in dp. */
    static int heightDp() { return 26 + 2 * 30 + 8 + 30; }
}
