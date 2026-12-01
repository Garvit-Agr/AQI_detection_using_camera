package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;

import java.util.Locale;

/**
 * One bus of the demo, as a small live box: its drive playing (the same motion as the drive video: the front view
 * flows into the road, then blends into the next photo), with where it is, its speed and its last reading.
 * Drawn from the photos themselves, so 13 boxes need no video decoders; the bus page plays the real videos.
 */
public class BusTileView extends View {

    private static final double BASE = 1.10;
    private static final float BLEND = 0.5f;
    private final DemoFleet fleet;
    private final DemoFleet.Bus bus;
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            text = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final RectF box = new RectF();
    private final float d;
    private Bitmap shown;
    private Object lastReading;
    private long flashMs;
    private Shader shade;
    private int shadeH;

    public BusTileView(Context c, DemoFleet fleet, DemoFleet.Bus bus) {
        super(c);
        this.fleet = fleet;
        this.bus = bus;
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawColor(0xFF000000);
        long v = Math.min(fleet.videoMs(), bus.videoMs - 1);
        int i = bus.photo;
        while (i + 1 < bus.rows.size() && bus.rows.get(i + 1).videoMs <= v) i++;
        DemoFleet.Row r = bus.rows.get(i);
        float frac = (float) Math.max(0, Math.min(1, (v - r.videoMs) / (double) Math.max(1, r.holdMs)));
        Bitmap a = bus.thumb(i), b = bus.thumb(i + 1);
        if (a != null) shown = a;
        if (shown != null && !shown.isRecycled()) {
            // as in the videos (make_demo_fleet.py): the photo keeps growing by the distance driven, and in the second
            // half of its time the next photo dissolves in at the size that matches it
            double metres = r.stop ? 0 : r.kmh / 3.6 * r.realS;
            double z = 1 + Math.min(0.45, metres / 150.0);
            draw(c, shown, (float) (BASE * Math.pow(z, frac)), 255);
            if (b != null && frac > 1 - BLEND && !b.isRecycled()) {
                float t = (frac - (1 - BLEND)) / BLEND;
                float fade = t * t * (3 - 2 * t);
                draw(c, b, (float) Math.max(1, BASE * Math.pow(z, frac - 1)), (int) (255 * fade));
            }
        }
        if (shadeH != (int) h) {
            shade = new LinearGradient(0, h * 0.55f, 0, h, 0x00000000, 0xCC000000, Shader.TileMode.CLAMP);
            shadeH = (int) h;
        }
        fill.setShader(shade);
        c.drawRect(0, h * 0.55f, w, h, fill);
        fill.setShader(null);

        // bus number, its reading, place and speed
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(12 * d);
        pill(c, "🚌 " + bus.id, 6 * d, 6 * d, 0xCC000000, 0xFFFFFFFF, false);
        DemoFleet.Reading rd = bus.last;
        if (rd != null) {
            text.setTextSize(11 * d);
            pill(c, String.format(Locale.US, "%s · %.0f%%", AqiSmoother.NAMES[rd.cat], 100 * rd.conf), w - 6 * d, 6 * d,
                    DemoFleet.AQI_COLORS[rd.cat], rd.cat == 2 || rd.cat == 1 ? 0xFF000000 : 0xFFFFFFFF, true);
            if (rd != lastReading) { lastReading = rd; flashMs = SystemClock.uptimeMillis(); }
        }
        text.setColor(0xFFFFFFFF);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextSize(13 * d);
        c.drawText(bus.place, 8 * d, h - 22 * d, text);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(11 * d);
        c.drawText(String.format(Locale.US, "%.0f km/h", bus.kmh), 8 * d, h - 8 * d, text);

        long since = SystemClock.uptimeMillis() - flashMs;
        if (rd != null && since < 700) {                       // a reading was just taken: flash the edge
            line.setColor(DemoFleet.AQI_COLORS[rd.cat]);
            line.setAlpha((int) (255 * (1 - since / 700f)));
            line.setStrokeWidth(5 * d);
            c.drawRect(0, 0, w, h, line);
        }
        if (bus.done) {
            fill.setColor(0x99000000);
            c.drawRect(0, 0, w, h, fill);
            text.setColor(0xFFFFFFFF);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(14 * d);
            c.drawText("Drive finished", w / 2, h / 2, text);
            text.setTextAlign(Paint.Align.LEFT);
        }
    }

    /** The photo filling the box, zoomed by `zoom` around where the road vanishes. */
    private void draw(Canvas c, Bitmap bmp, float zoom, int alpha) {
        float w = getWidth(), h = getHeight();
        float s = Math.max(w / bmp.getWidth(), h / bmp.getHeight()) * zoom;
        float vx = bmp.getWidth() / 2f, vy = bmp.getHeight() * 0.45f;
        m.reset();
        m.postTranslate(-vx, -vy);
        m.postScale(s, s);
        m.postTranslate(w / 2, h * 0.45f);
        img.setAlpha(alpha);
        c.drawBitmap(bmp, m, img);
    }

    private void pill(Canvas c, String s, float x, float y, int bg, int fg, boolean right) {
        float tw = text.measureText(s), th = text.getTextSize();
        float x0 = right ? x - tw - 12 * d : x;
        box.set(x0, y, x0 + tw + 12 * d, y + th + 8 * d);
        fill.setColor(bg);
        c.drawRoundRect(box, 8 * d, 8 * d, fill);
        text.setColor(fg);
        c.drawText(s, x0 + 6 * d, y + th + 2.5f * d, text);
    }
}
