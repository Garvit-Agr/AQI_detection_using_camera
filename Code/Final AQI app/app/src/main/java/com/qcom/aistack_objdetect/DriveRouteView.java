package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.View;

/** The drive's route on the street map, each second coloured by its class; a dot marks the playhead. */
public class DriveRouteView extends View {

    private double[] lat = new double[0], lon = new double[0];
    private int[] cls = new int[0];
    private int head = -1;
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix m = new Matrix();
    private final float d;

    public DriveRouteView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        CityMapView.loadBase(c);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(6 * d);
    }

    public void setRoute(double[] lat, double[] lon) { this.lat = lat; this.lon = lon; invalidate(); }
    public void setClasses(int[] cls) { this.cls = cls; invalidate(); }
    public void setHead(int second) { head = second; invalidate(); }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawColor(0xFFE8E4DC);
        if (lat.length == 0 || CityMapView.base == null) return;
        double x0 = Double.MAX_VALUE, y0 = Double.MAX_VALUE, x1 = -Double.MAX_VALUE, y1 = -Double.MAX_VALUE;
        double[][] px = new double[lat.length][];
        for (int i = 0; i < lat.length; i++) {
            if (Double.isNaN(lat[i])) continue;
            px[i] = CityMapView.mapPx(lat[i], lon[i]);
            x0 = Math.min(x0, px[i][0]); x1 = Math.max(x1, px[i][0]);
            y0 = Math.min(y0, px[i][1]); y1 = Math.max(y1, px[i][1]);
        }
        double pad = 40, s = Math.min(w / (x1 - x0 + 2 * pad), h / (y1 - y0 + 2 * pad));
        double cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
        m.reset();
        m.postTranslate((float) -cx, (float) -cy);
        m.postScale((float) s, (float) s);
        m.postTranslate(w / 2, h / 2);
        c.drawBitmap(CityMapView.base, m, img);
        c.drawColor(0x33FFFFFF);
        float[] prev = null;
        for (int i = 0; i < px.length; i++) {
            if (px[i] == null) { prev = null; continue; }
            float[] p = {(float) ((px[i][0] - cx) * s + w / 2), (float) ((px[i][1] - cy) * s + h / 2)};
            if (prev != null) {
                int k = i < cls.length ? cls[i] : -1;
                line.setColor(k >= 0 ? DemoFleet.AQI_COLORS[k] : 0xFFB0B0B5);
                c.drawLine(prev[0], prev[1], p[0], p[1], line);
            }
            prev = p;
        }
        if (head >= 0 && head < px.length && px[head] != null) {
            float x = (float) ((px[head][0] - cx) * s + w / 2), y = (float) ((px[head][1] - cy) * s + h / 2);
            dot.setColor(0xFFFFFFFF);
            c.drawCircle(x, y, 9 * d, dot);
            dot.setColor(0xFF000000);
            c.drawCircle(x, y, 6 * d, dot);
        }
    }
}
