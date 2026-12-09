package com.qcom.aistack_objdetect;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/** A donut gauge: a coloured arc for a value 0..1, a big text in the middle and a small caption under it. */
public class RingGauge extends View {

    private float shown, target;
    private int color = UiKit.BLUE;
    private String big = "–", caption = "";
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float d;
    private ValueAnimator anim;

    public RingGauge(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.STROKE);
        track.setColor(UiKit.LINE);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        text.setTextAlign(Paint.Align.CENTER);
    }

    /** Sets the value (0..1, animated), the colour and the texts. */
    public void set(double value, int color, String big, String caption) {
        this.color = color;
        this.big = big;
        this.caption = caption;
        float to = (float) Math.max(0, Math.min(1, value));
        if (Math.abs(to - target) < 1e-4) { invalidate(); return; }
        target = to;
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(shown, to);
        anim.setDuration(350);
        anim.addUpdateListener(a -> { shown = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), size = Math.min(w, h), stroke = size * 0.1f;
        track.setStrokeWidth(stroke);
        arc.setStrokeWidth(stroke);
        arc.setColor(color);
        float cx = w / 2, cy = h / 2, r = size / 2 - stroke / 2 - 2 * d;
        box.set(cx - r, cy - r, cx + r, cy + r);
        c.drawArc(box, 0, 360, false, track);
        if (shown > 0.002f) c.drawArc(box, -90, 360 * shown, false, arc);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        text.setTextSize(size * 0.23f);
        if (text.measureText(big) > size * .7f) text.setTextSize(text.getTextSize() * size * .7f / text.measureText(big));
        text.setColor(UiKit.INK);
        c.drawText(big, cx, cy + size * 0.06f, text);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(Math.max(8 * d, size * 0.085f));
        if (text.measureText(caption) > size * .7f) text.setTextSize(text.getTextSize() * size * .7f / text.measureText(caption));
        text.setColor(UiKit.MUTED);
        c.drawText(caption, cx, cy + size * 0.2f, text);
    }

    @Override protected void onDetachedFromWindow() {
        if (anim != null) anim.cancel();
        super.onDetachedFromWindow();
    }
}
