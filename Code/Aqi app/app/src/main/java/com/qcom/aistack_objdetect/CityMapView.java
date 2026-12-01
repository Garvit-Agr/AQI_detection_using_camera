package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The street map (OpenStreetMap, one picture in the assets: city_map.jpg + .json, works offline) with the demo fleet on
 * it: every 100 m area the buses have read (colour = AQI category, how solid = how sure the map is now) and every bus
 * as 🚌 (the dot under it = its last reading). A ring flashes when a bus takes a reading.
 *
 * Two modes: the demo page (the camera follows the demo script: whole city, then the memory spot, then the whole
 * city again; pinch and drag to look around, double-tap to give the camera back) and a bus page (follows one bus).
 */
public class CityMapView extends View {

    public interface OnBus { void tapped(int id); }

    static Bitmap base;
    private static double tileX0, tileY0;
    private static int ZOOM = 13;
    /** The area the whole-map view fits: north, west, south, east. */
    private static double[] CITY = {17.545, 78.31, 17.325, 78.585};

    private DemoFleet fleet;
    private int follow = -1;
    private OnBus onBus;
    private List<AreaMap.Cell> cells = new ArrayList<>();
    private long cellsAtMs;
    private final Map<Integer, Object> lastReading = new HashMap<>();
    private final Map<Integer, Long> flashAtMs = new HashMap<>();

    // camera: centre in map pixels, screen pixels per map pixel
    private double cx = 1024, cy = 1024, scale = 0.5;
    private boolean manual;
    private Boolean ageChoice;                 // null = follow the demo script
    /** Age colours: read under 1 min, 1-3 min, 3-10 min, longer ago (drive time). */
    public static final int[] AGE_COLORS = {0xFF3A2EA8, 0xFF7B6FE0, 0xFFB9B2F0, 0xFFE6E3F7};
    public static final String[] AGE_NAMES = {"< 1 min", "1–3 min", "3–10 min", "older"};
    private final Paint img = new Paint(Paint.FILTER_BITMAP_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), emoji = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final float d;
    private final ScaleGestureDetector pinch;
    private final GestureDetector gestures;

    public CityMapView(Context c) {
        super(c);
        d = getResources().getDisplayMetrics().density;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        text.setTextSize(11 * d);
        emoji.setTextAlign(Paint.Align.CENTER);
        loadBase(c);
        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector g) {
                manual = true;
                double fx = cx + (g.getFocusX() - getWidth() / 2.0) / scale, fy = cy + (g.getFocusY() - getHeight() / 2.0) / scale;
                scale = Math.max(fitScale() * 0.8, Math.min(8, scale * g.getScaleFactor()));
                cx = fx - (g.getFocusX() - getWidth() / 2.0) / scale;
                cy = fy - (g.getFocusY() - getHeight() / 2.0) / scale;
                invalidate();
                return true;
            }
        });
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (follow >= 0) return false;
                manual = true;
                cx += dx / scale; cy += dy / scale;
                invalidate();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) { manual = false; invalidate(); return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (fleet == null || onBus == null) return false;
                DemoFleet.Bus best = null;
                double bestD = 28 * d;
                for (DemoFleet.Bus b : fleet.buses) {
                    float[] p = screen(b.lat, b.lon);
                    double dd = Math.hypot(p[0] - e.getX(), p[1] - 6 * d - e.getY());
                    if (dd < bestD) { bestD = dd; best = b; }
                }
                if (best != null) onBus.tapped(best.id);
                return best != null;
            }
        });
    }

    static synchronized void loadBase(Context c) {
        if (base != null) return;
        try (InputStream in = c.getAssets().open("city_map.json")) {
            byte[] buf = new byte[in.available()];
            int n = in.read(buf);
            JSONObject o = new JSONObject(new String(buf, 0, n, "UTF-8"));
            ZOOM = o.optInt("zoom", 13);
            tileX0 = o.getDouble("tile_x0");
            tileY0 = o.getDouble("tile_y0");
            org.json.JSONArray f = o.optJSONArray("fit");
            if (f != null) CITY = new double[]{f.getDouble(0), f.getDouble(1), f.getDouble(2), f.getDouble(3)};
        } catch (Exception e) { tileX0 = 5877; tileY0 = 3689; }
        try (InputStream in = c.getAssets().open("city_map.jpg")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            base = BitmapFactory.decodeStream(in, null, o);
        } catch (Exception ignored) { }
    }

    public void setFleet(DemoFleet f) { fleet = f; }
    /** Colour the areas by how long ago they were read (true), by class (false), or as the demo script says (null). */
    public void setAgeMode(Boolean on) { ageChoice = on; invalidate(); }
    /** Whether the map shows ages right now. */
    public boolean ageMode() {
        if (ageChoice != null) return ageChoice;
        if (follow >= 0 || fleet == null) return false;
        double t = fleet.videoMs() / 1000.0;
        return t >= DemoTimeline.AGE_FROM_S && t < DemoTimeline.CITY_FROM_S;
    }
    public void setOnBus(OnBus l) { onBus = l; }
    /** Follow one bus (bus page), at street level. */
    public void follow(int busId) { follow = busId; scale = 3.2 / zoomFactor(); }

    /** Map pixels per zoom-13 pixel (8 for a zoom-16 map). */
    private static double zoomFactor() { return Math.pow(2, ZOOM - 13); }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        getParent().requestDisallowInterceptTouchEvent(e.getPointerCount() > 1 || manual && e.getActionMasked() == MotionEvent.ACTION_MOVE);
        boolean a = pinch.onTouchEvent(e);
        boolean b = gestures.onTouchEvent(e);
        return a || b;
    }

    // ---------------------------------------------------------------------------------------------
    // Projection: web mercator pixels of the zoom-13 picture
    // ---------------------------------------------------------------------------------------------

    public static double[] mapPx(double lat, double lon) {
        double n = 1 << ZOOM;
        double x = (lon + 180) / 360 * n;
        double y = (1 - Math.log(Math.tan(Math.toRadians(lat)) + 1 / Math.cos(Math.toRadians(lat))) / Math.PI) / 2 * n;
        return new double[]{(x - tileX0) * 256, (y - tileY0) * 256};
    }

    private float[] screen(double lat, double lon) {
        double[] p = mapPx(lat, lon);
        return new float[]{(float) ((p[0] - cx) * scale + getWidth() / 2.0), (float) ((p[1] - cy) * scale + getHeight() / 2.0)};
    }

    private double fitScale() {
        double[] a = mapPx(CITY[0], CITY[1]), b = mapPx(CITY[2], CITY[3]);
        return Math.min(getWidth() / (b[0] - a[0]), getHeight() / (b[1] - a[1]));
    }

    private double[] cityCentre() {
        double[] a = mapPx(CITY[0], CITY[1]), b = mapPx(CITY[2], CITY[3]);
        return new double[]{(a[0] + b[0]) / 2, (a[1] + b[1]) / 2};
    }

    /** The demo script's camera at this moment: {cx, cy, scale}. */
    private double[] script(long videoMs) {
        double[] city = cityCentre();
        double[] whole = {city[0], city[1], fitScale()};
        if (fleet == null || fleet.memorySpot.isEmpty()) return whole;
        double[] spot = mapPx(fleet.memoryLat, fleet.memoryLon);
        double[] close = {spot[0], spot[1], Math.max(5.5 / zoomFactor(), fitScale() * (ZOOM >= 15 ? 4 : 9))};
        double[] wide = {spot[0], spot[1], Math.max(1.6 / zoomFactor(), fitScale() * (ZOOM >= 15 ? 1.8 : 2.6))};
        double t = videoMs / 1000.0;
        if (t < 1) return whole;
        if (t < 3) return blend(whole, close, (t - 1) / 2);
        if (t < DemoTimeline.AGE_FROM_S) return close;
        if (t < DemoTimeline.AGE_FROM_S + 3) return blend(close, wide, (t - DemoTimeline.AGE_FROM_S) / 3);
        if (t < DemoTimeline.CITY_FROM_S) return wide;
        if (t < DemoTimeline.CITY_FROM_S + 4) return blend(wide, whole, (t - DemoTimeline.CITY_FROM_S) / 4);
        return whole;
    }

    private static double[] blend(double[] a, double[] b, double f) {
        f = f * f * (3 - 2 * f);
        return new double[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, Math.exp(Math.log(a[2]) + (Math.log(b[2]) - Math.log(a[2])) * f)};
    }

    // ---------------------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        c.drawColor(0xFFE8E4DC);
        if (fleet == null || base == null) return;
        long v = fleet.videoMs();
        double nowS = fleet.driveS();
        DemoFleet.Bus followed = null;
        if (follow >= 0) for (DemoFleet.Bus b : fleet.buses) if (b.id == follow) followed = b;
        if (followed != null) {
            double[] p = mapPx(followed.lat, followed.lon);
            cx = p[0]; cy = p[1];
        } else if (!manual) {
            double[] s = script(v);
            cx = s[0]; cy = s[1]; scale = s[2];
        }

        // street map
        matrix.reset();
        matrix.postTranslate((float) -cx, (float) -cy);
        matrix.postScale((float) scale, (float) scale);
        matrix.postTranslate(w / 2, h / 2);
        c.drawBitmap(base, matrix, img);
        fill.setColor(0x26FFFFFF);
        c.drawRect(0, 0, w, h, fill);                       // a little paler, so the AQI colours stand out

        // the areas read
        long nowMs = SystemClock.uptimeMillis();
        if (nowMs - cellsAtMs > 500) { cells = fleet.map.known(); cellsAtMs = nowMs; }
        float minPx = 3 * d;
        boolean age = ageMode();
        float pulse = (float) (0.5 + 0.5 * Math.sin(nowMs / 160.0));
        for (AreaMap.Cell cell : cells) {
            double[] sw = AreaMap.toLatLon(cell.ix * AreaMap.CELL_M, cell.iy * AreaMap.CELL_M);
            double[] ne = AreaMap.toLatLon((cell.ix + 1) * AreaMap.CELL_M, (cell.iy + 1) * AreaMap.CELL_M);
            float[] a = screen(sw[0], sw[1]), b = screen(ne[0], ne[1]);
            float x0 = Math.min(a[0], b[0]), x1 = Math.max(a[0], b[0]), y0 = Math.min(a[1], b[1]), y1 = Math.max(a[1], b[1]);
            if (x1 < 0 || x0 > w || y1 < 0 || y0 > h) continue;
            if (x1 - x0 < minPx) { float m = (x0 + x1) / 2; x0 = m - minPx / 2; x1 = m + minPx / 2; }
            if (y1 - y0 < minPx) { float m = (y0 + y1) / 2; y0 = m - minPx / 2; y1 = m + minPx / 2; }
            double conf = cell.confAt(nowS);
            if (age) {
                double ago = nowS - cell.t;
                fill.setColor(AGE_COLORS[ago < 60 ? 0 : ago < 180 ? 1 : ago < 600 ? 2 : 3]);
                fill.setAlpha(220);
            } else {
                fill.setColor(DemoFleet.AQI_COLORS[AreaMap.category(cell.aqi())]);
                fill.setAlpha((int) (255 * (0.18 + 0.72 * conf)));
            }
            c.drawRect(x0, y0, x1, y1, fill);
            boolean big = x1 - x0 >= 7 * d;
            if (cell.waiting) {                                   // a surprise held here: red, pulsing
                line.setColor(0xFFFF3B30);
                line.setAlpha((int) (120 + 135 * pulse));
                line.setStrokeWidth(3 * d);
                c.drawRect(x0 - 2 * d, y0 - 2 * d, x1 + 2 * d, y1 + 2 * d, line);
                line.setAlpha(255);
            } else if (cell.events > 0 && big) {                  // a sudden change was confirmed here
                line.setColor(0xFF000000);
                line.setStrokeWidth(2.5f * d);
                c.drawRect(x0, y0, x1, y1, line);
            } else if (cell.n > 0 && big) {                       // read by a bus (the others: from readings nearby)
                line.setColor(0xB3000000);
                line.setStrokeWidth(1 * d);
                c.drawRect(x0 + 0.5f, y0 + 0.5f, x1 - 0.5f, y1 - 0.5f, line);
            }
        }

        // the memory spot (during the memory scene, and on the city view)
        if (!fleet.memorySpot.isEmpty() && followed == null) {
            float[] s = screen(fleet.memoryLat, fleet.memoryLon);
            boolean scene = v < DemoTimeline.CITY_FROM_S * 1000;
            line.setColor(scene ? 0xFF5856D6 : 0x805856D6);
            line.setStrokeWidth((scene ? 2.5f : 1.5f) * d);
            float r = (float) Math.max(10 * d, 150 * scale * zoomFactor() / 18.2);           // ~150 m
            c.drawCircle(s[0], s[1], r, line);
            if (scene) {
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setTextSize(12 * d);
                pill(c, "Memory: " + fleet.memorySpot, s[0] + r + 4 * d, s[1] - r, 0xFF5856D6, 0xFFFFFFFF);
            }
        }

        // the routes driven so far
        for (DemoFleet.Bus b : fleet.buses) {
            List<double[]> t;
            synchronized (b.track) { t = new ArrayList<>(b.track); }
            if (t.size() < 2) continue;
            Path p = new Path();
            for (int i = 0; i < t.size(); i++) {
                float[] s = screen(t.get(i)[0], t.get(i)[1]);
                if (i == 0) p.moveTo(s[0], s[1]); else p.lineTo(s[0], s[1]);
            }
            line.setColor(b.id == follow ? 0xCC007AFF : 0x66000000);
            line.setStrokeWidth((b.id == follow ? 3 : 1.5f) * d);
            c.drawPath(p, line);
        }

        // the buses
        float size = (followed != null ? 30 : scale * zoomFactor() > 1.5 ? 26 : 20) * d;
        emoji.setTextSize(size);
        for (DemoFleet.Bus b : fleet.buses) {
            float[] s = screen(b.lat, b.lon);
            if (s[0] < -size || s[0] > w + size || s[1] < -size || s[1] > h + size) continue;
            DemoFleet.Reading r = b.last;
            if (r != null && lastReading.get(b.id) != r) { lastReading.put(b.id, r); flashAtMs.put(b.id, nowMs); }
            Long fa = flashAtMs.get(b.id);
            if (fa != null && nowMs - fa < 900 && r != null) {                    // a reading just now
                float f = (nowMs - fa) / 900f;
                line.setColor(DemoFleet.AQI_COLORS[r.cat]);
                line.setAlpha((int) (255 * (1 - f)));
                line.setStrokeWidth(3 * d);
                c.drawCircle(s[0], s[1], size * (0.5f + 1.2f * f), line);
                line.setAlpha(255);
            }
            int cat = b.categoryNow();
            fill.setColor(cat < 0 ? 0xFF8E8E93 : DemoFleet.AQI_COLORS[cat]);
            c.drawCircle(s[0], s[1] + size * 0.32f, size * 0.36f, fill);
            line.setColor(0xFFFFFFFF);
            line.setStrokeWidth(1.5f * d);
            c.drawCircle(s[0], s[1] + size * 0.32f, size * 0.36f, line);
            emoji.setAlpha(b.done ? 120 : 255);
            c.drawText("🚌", s[0], s[1] + size * 0.35f, emoji);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(10 * d);
            pill(c, String.valueOf(b.id), s[0] + size * 0.35f, s[1] - size * 0.75f, b.id == follow ? 0xFF007AFF : 0xE6000000, 0xFFFFFFFF);
        }

        if (age) {                                                // what the age colours mean
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(10 * d);
            float lx = 8 * d, ly = 8 * d;
            pill(c, "read:", lx, ly, 0xE6FFFFFF, 0xFF000000);
            lx += text.measureText("read:") + 14 * d;
            for (int k = 0; k < 4; k++) {
                pill(c, AGE_NAMES[k], lx, ly, AGE_COLORS[k], k < 2 ? 0xFFFFFFFF : 0xFF000000);
                lx += text.measureText(AGE_NAMES[k]) + 14 * d;
            }
        }

        // credits and scale
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(9 * d);
        text.setColor(0xCC000000);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText("© OpenStreetMap contributors", w - 6 * d, h - 6 * d, text);
        text.setTextAlign(Paint.Align.LEFT);
        double metresPerPx = 18.24 / zoomFactor() / scale;   // 18.24 m per pixel at zoom 13, Hyderabad's latitude
        double bar = 100;
        for (double b : new double[]{200, 500, 1000, 2000, 5000}) if (b / metresPerPx <= 110 * d) bar = b;
        float bw = (float) (bar / metresPerPx);
        line.setColor(0xFF000000);
        line.setStrokeWidth(2 * d);
        c.drawLine(8 * d, h - 10 * d, 8 * d + bw, h - 10 * d, line);
        text.setTextSize(10 * d);
        c.drawText(bar >= 1000 ? (int) (bar / 1000) + " km" : (int) bar + " m", 8 * d, h - 15 * d, text);
        if (manual && followed == null && !age) {
            text.setTextSize(11 * d);
            pill(c, "double-tap: back to the demo view", 8 * d, 8 * d, 0xE6FFFFFF, 0xFF007AFF);
        }
    }

    private final RectF box = new RectF();

    private void pill(Canvas c, String s, float x, float y, int bg, int fg) {
        float tw = text.measureText(s), th = text.getTextSize();
        box.set(x, y, x + tw + 10 * d, y + th + 6 * d);
        fill.setColor(bg);
        c.drawRoundRect(box, 7 * d, 7 * d, fill);
        text.setColor(fg);
        c.drawText(s, x + 5 * d, y + th + 1.5f * d, text);
    }
}
