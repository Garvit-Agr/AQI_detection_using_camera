package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * The roads around the unit as AQI cells: north is up, the unit is the dot in the middle, 600 m to each side.
 * Colour = CPCB category, how solid = how sure. The cells are the server's (all buses) when the unit is connected,
 * otherwise its own. The cell the unit is in has a black outline; the line behind the dot is where it came from.
 * No street map underneath (works offline); the website shows the same cells on a street map.
 */
public class AreaMapView extends View {

    private static final int[] COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};
    public static final double HALF_M = 600;

    /** A cell to draw: metres east and north of the map reference, AQI category, confidence 0..1. */
    public static class Box {
        public double x0, y0, x1, y1, conf;
        public int cat;
    }

    private List<Box> boxes = new ArrayList<>();
    private List<double[]> track = new ArrayList<>();        // {x, y} in metres, oldest first
    private double cx, cy;
    private boolean placed;
    private String note = "";
    private final Paint fill = new Paint(), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;

    public AreaMapView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        text.setTextSize(11 * d);
    }

    public void setData(boolean placed, double x, double y, List<Box> boxes, List<double[]> track, String note) {
        this.placed = placed;
        cx = x; cy = y;
        this.boxes = boxes;
        this.track = track;
        this.note = note;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawColor(0xFFEEEEF0);
        if (!placed) {
            text.setColor(0xFF8E8E93);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(14 * d);
            c.drawText("No position yet", w / 2, h / 2 - 4 * d, text);
            text.setTextSize(12 * d);
            c.drawText("GPS needs a view of the sky", w / 2, h / 2 + 14 * d, text);
            text.setTextSize(11 * d);
            text.setTextAlign(Paint.Align.LEFT);
            return;
        }
        float s = (float) (Math.min(w, h) / (2 * HALF_M));               // pixels per metre
        for (Box b : boxes) {
            float x0 = w / 2 + (float) (b.x0 - cx) * s, x1 = w / 2 + (float) (b.x1 - cx) * s;
            float y0 = h / 2 - (float) (b.y1 - cy) * s, y1 = h / 2 - (float) (b.y0 - cy) * s;      // north up
            if (x1 < 0 || x0 > w || y1 < 0 || y0 > h) continue;
            fill.setColor(COLORS[b.cat]);
            fill.setAlpha((int) (255 * (0.12 + 0.78 * b.conf)));
            c.drawRect(x0, y0, x1 - 1, y1 - 1, fill);
        }
        // the cell the unit is in
        double cell = AreaMap.CELL_M;
        float bx = w / 2 + (float) (Math.floor(cx / cell) * cell - cx) * s, by = h / 2 - (float) ((Math.floor(cy / cell) + 1) * cell - cy) * s;
        line.setColor(0xFF000000);
        line.setStrokeWidth(2 * d);
        c.drawRect(bx, by, bx + (float) cell * s, by + (float) cell * s, line);
        // where it came from
        if (track.size() > 1) {
            line.setColor(0x99000000);
            line.setStrokeWidth(1.5f * d);
            for (int i = 1; i < track.size(); i++)
                c.drawLine(w / 2 + (float) (track.get(i - 1)[0] - cx) * s, h / 2 - (float) (track.get(i - 1)[1] - cy) * s,
                        w / 2 + (float) (track.get(i)[0] - cx) * s, h / 2 - (float) (track.get(i)[1] - cy) * s, line);
        }
        fill.setColor(0xFF007AFF);
        fill.setAlpha(255);
        c.drawCircle(w / 2, h / 2, 6 * d, fill);
        line.setColor(0xFFFFFFFF);
        line.setStrokeWidth(2 * d);
        c.drawCircle(w / 2, h / 2, 6 * d, line);
        // scale bar (200 m), north mark and the source of the cells
        text.setColor(0xFF000000);
        text.setTypeface(Typeface.DEFAULT);
        line.setColor(0xFF000000);
        line.setStrokeWidth(2 * d);
        c.drawLine(10 * d, h - 12 * d, 10 * d + 200 * s, h - 12 * d, line);
        c.drawText("200 m", 10 * d, h - 18 * d, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("N ↑", w - 10 * d, 18 * d, text);
        c.drawText(note, w - 10 * d, h - 10 * d, text);
        text.setTextAlign(Paint.Align.LEFT);
    }
}
