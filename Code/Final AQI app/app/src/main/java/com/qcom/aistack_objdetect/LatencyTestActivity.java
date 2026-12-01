package com.qcom.aistack_objdetect;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaMetadataRetriever;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.File;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Latency test: how long one reading takes, from reading the pictures to the answer, and where the time goes.
 *
 * The same reading (Transformer + ML on the NPU, 4 TTA views, trees on the CPU) is timed with three inputs:
 *   Memory · photos         a front + rear photo pair decoded from files (PNG)
 *   Memory · dashcam video  a front + rear frame decoded from the recorded dashcam videos
 *   Live camera             a frame from the QIDK's camera, used as both front and rear (the QIDK takes one camera;
 *                           point it at a monitor: the answer does not matter here, only the time)
 * Stages: read (decode or camera frame conversion), haze numbers, TTA views, prepare (resize + normalise), NPU call,
 * trees. For the camera, the time from the sensor's exposure to the frame reaching the app is measured too.
 * Every run is saved to files/latency/latency_<time>.csv.
 *
 * adb: am start -n com.qcom.aistack_objdetect/.LatencyTestActivity --ez autorun true [--es power burst|power_saver]
 *      [--ez tta true|false] [--ei runs 40]
 */
public class LatencyTestActivity extends AppCompatActivity {

    private static final String TAG = "LatencyTest";

    static { System.loadLibrary("objectdetectionYoloNas"); }     // also when opened straight from adb
    static final String[] SOURCES = {"Memory · photos", "Memory · dashcam video", "Live camera (same frame twice)"};
    private static final int WARMUP = 5;

    /** One timed reading. */
    static class Run {
        int source;
        double readMs, hazeMs, viewsMs, prepareMs, npuMs, treesMs, totalMs, sensorToAppMs = Double.NaN;
        int views;
    }

    private DemoUi ui;
    private TextView status, cameraNote;
    private LatencyChart chart;
    private LinearLayout table;
    private MaterialButton runButton;
    private TextView[] powerChips = new TextView[2], ttaChips = new TextView[2];
    private String power = "burst";
    private boolean tta = true;
    private int runs = 40;
    private volatile boolean busy;
    private final List<Run> results = Collections.synchronizedList(new ArrayList<>());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        ui = new DemoUi(this);
        android.content.Intent in = getIntent();
        if (in != null) {
            if (in.hasExtra("power")) power = in.getStringExtra("power");
            if (in.hasExtra("tta")) tta = in.getBooleanExtra("tta", true);
            runs = in.getIntExtra("runs", 40);
        }
        setContentView(buildPage());
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        HomeScreenActivity.npuModelChangedElsewhere = true;
        if (in != null && in.getBooleanExtra("autorun", false)) start();
    }

    private void start() {
        if (busy) return;
        busy = true;
        results.clear();
        runButton.setEnabled(false);
        new Thread(this::runAll, "latency-test").start();
    }

    private void say(String s) { runOnUiThread(() -> status.setText(s)); }

    // ---------------------------------------------------------------------------------------------
    // The test
    // ---------------------------------------------------------------------------------------------

    private void runAll() {
        QNNHelper helper = new QNNHelper(getApplication());
        try {
            say("Loading the model on the NPU…");
            if (!helper.loadingMODELS("libQnnHtp.so", QNNHelper.TRANSFORMER_ML, power)) { say("Could not load the model on the NPU."); return; }
            helper.setTta(tta);
            float[] weather = DriveSources.weather(28, 50, "Monsoon", true);      // fixed: only the time matters here

            // 1 memory: photos
            File fd = new File(getFilesDir(), "New_front"), rd = new File(getFilesDir(), "New_rear");
            String[] names = fd.list();
            if (names != null && names.length > 0) {
                Arrays.sort(names);
                for (int k = 0; k < WARMUP + runs; k++) {
                    String n = names[(k * 37) % names.length];
                    long t0 = System.nanoTime();
                    Mat f = load(new File(fd, n)), r = load(new File(rd, n));
                    if (f == null || r == null) continue;
                    long read = System.nanoTime() - t0;
                    infer(helper, 0, f, r, weather, read, Double.NaN, k >= WARMUP);
                    f.release(); r.release();
                    say(String.format(Locale.US, "%s: %d / %d", SOURCES[0], Math.max(0, k - WARMUP + 1), runs));
                }
            }

            // 2 memory: dashcam video (the recorded drive's two videos)
            File vf = new File(getExternalFilesDir(null), "drive/front.mp4"), vr = new File(getExternalFilesDir(null), "drive/rear.mp4");
            if (!vf.exists()) { vf = new File(getExternalFilesDir(null), "demo/bus_01/front.mp4"); vr = new File(getExternalFilesDir(null), "demo/bus_01/rear.mp4"); }
            if (vf.exists() && vr.exists()) {
                MediaMetadataRetriever mf = new MediaMetadataRetriever(), mr = new MediaMetadataRetriever();
                try {
                    mf.setDataSource(vf.getAbsolutePath());
                    mr.setDataSource(vr.getAbsolutePath());
                    for (int k = 0; k < WARMUP + runs; k++) {
                        long us = 2_000_000L * k + 500_000;
                        long t0 = System.nanoTime();
                        Bitmap fb = mf.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
                        Bitmap rb = mr.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST);
                        if (fb == null || rb == null) continue;
                        Mat f = toMat(fb), r = toMat(rb);
                        long read = System.nanoTime() - t0;
                        infer(helper, 1, f, r, weather, read, Double.NaN, k >= WARMUP);
                        f.release(); r.release();
                        say(String.format(Locale.US, "%s: %d / %d", SOURCES[1], Math.max(0, k - WARMUP + 1), runs));
                    }
                } finally {
                    mf.release(); mr.release();
                }
            }

            // 3 live camera, the same frame as front and rear
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) cameraRuns(helper, weather);
            else runOnUiThread(() -> cameraNote.setText("No camera permission: the live camera was not tested."));

            File csv = save();
            say("Done  ·  saved " + (csv == null ? "nothing" : csv.getName()));
        } catch (Exception e) {
            Log.e(TAG, "test failed", e);
            say("The test failed: " + e);
        } finally {
            helper.unloadQNN();
            busy = false;
            runOnUiThread(() -> { runButton.setEnabled(true); show(); });
        }
    }

    private void infer(QNNHelper helper, int source, Mat f, Mat r, float[] weather, long readNs, double sensorToAppMs, boolean keep) {
        QNNHelper.Timing t = new QNNHelper.Timing();
        long t0 = System.nanoTime();
        helper.inferAQITimed(QNNHelper.MAIN, f, r, weather, t);
        long infer = System.nanoTime() - t0;
        if (!keep) return;
        Run x = new Run();
        x.source = source;
        x.readMs = readNs / 1e6;
        x.hazeMs = t.hazeNs / 1e6; x.viewsMs = t.viewsNs / 1e6; x.prepareMs = t.prepareNs / 1e6;
        x.npuMs = t.npuNs / 1e6; x.treesMs = t.treesNs / 1e6;
        x.totalMs = (readNs + infer) / 1e6;
        x.views = t.views;
        x.sensorToAppMs = sensorToAppMs;
        results.add(x);
        runOnUiThread(this::show);
    }

    private static Mat load(File f) {
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
        return b == null ? null : toMat(b);
    }

    private static Mat toMat(Bitmap b) {
        Mat m = new Mat();
        Utils.bitmapToMat(b, m);
        b.recycle();
        return m;
    }

    // ---- live camera ----

    private final Object frameLock = new Object();
    private volatile boolean wantFrame;
    private Mat frame;
    private long frameReadNs;
    private double frameSensorToAppMs = Double.NaN;

    @SuppressLint("MissingPermission")
    private void cameraRuns(QNNHelper helper, float[] weather) throws Exception {
        CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
        String[] ids = cm.getCameraIdList();
        if (ids.length == 0) { runOnUiThread(() -> cameraNote.setText("No camera found.")); return; }
        String id = ids[0];
        CameraCharacteristics ch = cm.getCameraCharacteristics(id);
        Integer rot = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
        Integer src = ch.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
        final boolean realtime = src != null && src == CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME;
        HandlerThread ht = new HandlerThread("latency-camera");
        ht.start();
        Handler h = new Handler(ht.getLooper());
        ImageReader reader = ImageReader.newInstance(1280, 720, ImageFormat.YUV_420_888, 2);
        reader.setOnImageAvailableListener(rd -> {
            Image img = rd.acquireLatestImage();
            if (img == null) return;
            try {
                if (!wantFrame) return;
                double sensorToApp = realtime ? (SystemClock.elapsedRealtimeNanos() - img.getTimestamp()) / 1e6 : Double.NaN;
                long t0 = System.nanoTime();
                Mat m = DriveSources.toUprightRgba(img, rot == null ? 0 : rot);
                long read = System.nanoTime() - t0;
                synchronized (frameLock) {
                    frame = m; frameReadNs = read; frameSensorToAppMs = sensorToApp;
                    wantFrame = false;
                    frameLock.notifyAll();
                }
            } finally {
                img.close();
            }
        }, h);
        final CameraDevice[] dev = new CameraDevice[1];
        final Object opened = new Object();
        cm.openCamera(id, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice d) {
                dev[0] = d;
                try {
                    CaptureRequest.Builder req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                    req.addTarget(reader.getSurface());
                    d.createCaptureSession(Collections.singletonList(reader.getSurface()), new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            try { s.setRepeatingRequest(req.build(), null, h); } catch (Exception e) { Log.e(TAG, "repeat", e); }
                            synchronized (opened) { opened.notifyAll(); }
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) { synchronized (opened) { opened.notifyAll(); } }
                    }, h);
                } catch (Exception e) { Log.e(TAG, "session", e); }
            }
            @Override public void onDisconnected(CameraDevice d) { d.close(); }
            @Override public void onError(CameraDevice d, int e) { d.close(); synchronized (opened) { opened.notifyAll(); } }
        }, h);
        synchronized (opened) { opened.wait(5000); }
        Thread.sleep(800);                                          // let exposure settle
        try {
            for (int k = 0; k < WARMUP + runs; k++) {
                Mat m; long read; double s2a;
                synchronized (frameLock) {
                    frame = null;
                    wantFrame = true;
                    long until = System.currentTimeMillis() + 3000;
                    while (frame == null && System.currentTimeMillis() < until) frameLock.wait(500);
                    if (frame == null) continue;
                    m = frame; read = frameReadNs; s2a = frameSensorToAppMs;
                }
                infer(helper, 2, m, m, weather, read, s2a, k >= WARMUP);    // the same frame as front and rear
                m.release();
                say(String.format(Locale.US, "%s: %d / %d", SOURCES[2], Math.max(0, k - WARMUP + 1), runs));
            }
        } finally {
            if (dev[0] != null) dev[0].close();
            reader.close();
            ht.quitSafely();
        }
        if (!realtime) runOnUiThread(() -> cameraNote.setText("This camera's timestamps do not use the system clock, so the time from exposure to the app could not be measured."));
    }

    // ---------------------------------------------------------------------------------------------
    // Results
    // ---------------------------------------------------------------------------------------------

    /** Median of each stage per source: {read, haze, views, prepare, npu, trees, total, p90 total, sensor→app, n}. */
    static double[][] summary(List<Run> all) {
        double[][] out = new double[SOURCES.length][];
        for (int s = 0; s < SOURCES.length; s++) {
            List<Run> rs = new ArrayList<>();
            synchronized (all) { for (Run r : all) if (r.source == s) rs.add(r); }
            if (rs.isEmpty()) continue;
            out[s] = new double[]{
                    median(rs, r -> r.readMs), median(rs, r -> r.hazeMs), median(rs, r -> r.viewsMs), median(rs, r -> r.prepareMs),
                    median(rs, r -> r.npuMs), median(rs, r -> r.treesMs), median(rs, r -> r.totalMs), pct(rs, r -> r.totalMs, 0.9),
                    median(rs, r -> r.sensorToAppMs), rs.size()};
        }
        return out;
    }

    interface F { double of(Run r); }

    private static double median(List<Run> rs, F f) { return pct(rs, f, 0.5); }

    private static double pct(List<Run> rs, F f, double q) {
        List<Double> v = new ArrayList<>();
        for (Run r : rs) if (!Double.isNaN(f.of(r))) v.add(f.of(r));
        if (v.isEmpty()) return Double.NaN;
        Collections.sort(v);
        return v.get(Math.min(v.size() - 1, (int) Math.floor(q * (v.size() - 1) + 0.5)));
    }

    private void show() {
        double[][] s = summary(results);
        chart.setData(s);
        table.removeAllViews();
        for (int k = 0; k < SOURCES.length; k++) {
            if (s[k] == null) continue;
            double[] m = s[k];
            TextView v = ui.row(table, SOURCES[k]);
            v.setText(String.format(Locale.US, "%.0f ms (90%%: %.0f)  ·  read %.0f · haze %.0f · views %.0f · prepare %.0f · NPU %.0f · trees %.0f%s",
                    m[6], m[7], m[0], m[1], m[2], m[3], m[4], m[5], Double.isNaN(m[8]) ? "" : String.format(Locale.US, "  ·  exposure → app %.0f ms", m[8])));
        }
    }

    private File save() {
        try {
            File dir = new File(getExternalFilesDir(null), "latency");
            if (!dir.exists() && !dir.mkdirs()) return null;
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new java.util.Date());
            File f = new File(dir, "latency_" + stamp + ".csv");
            try (PrintWriter w = new PrintWriter(f)) {
                w.println("source,power,tta,views,read_ms,haze_ms,views_ms,prepare_ms,npu_ms,trees_ms,total_ms,exposure_to_app_ms");
                synchronized (results) {
                    for (Run r : results)
                        w.println(String.format(Locale.US, "%s,%s,%b,%d,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%.2f,%s", SOURCES[r.source], power, tta, r.views,
                                r.readMs, r.hazeMs, r.viewsMs, r.prepareMs, r.npuMs, r.treesMs, r.totalMs,
                                Double.isNaN(r.sensorToAppMs) ? "" : String.format(Locale.US, "%.2f", r.sensorToAppMs)));
                }
            }
            Log.i(TAG, "saved " + f);
            return f;
        } catch (Exception e) {
            Log.e(TAG, "save", e);
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------

    private TextView chip(LinearLayout row, String label, View.OnClickListener l) {
        TextView t = ui.text(13, R.color.text_main);
        t.setText(label);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(ui.dp(8));
        t.setBackground(g);
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(ui.dp(6));
        row.addView(t, lp);
        return t;
    }

    private void paintChips() {
        boolean[] on = {"burst".equals(power), !"burst".equals(power), tta, !tta};
        TextView[] all = {powerChips[0], powerChips[1], ttaChips[0], ttaChips[1]};
        for (int k = 0; k < 4; k++) {
            ((GradientDrawable) all[k].getBackground()).setColor(on[k] ? getColor(R.color.ios_blue) : getColor(R.color.page_bg));
            all[k].setTextColor(on[k] ? 0xFFFFFFFF : getColor(R.color.text_main));
        }
    }

    private View buildPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(getColor(R.color.page_bg));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(32));
        scroll.addView(page);

        TextView title = ui.text(30, R.color.text_main);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Latency test");
        page.addView(title);
        TextView sub = ui.text(14, R.color.text_muted);
        sub.setText("One reading, from the pictures to the answer: from memory and from the live camera");
        page.addView(sub);

        LinearLayout opts = ui.card(page);
        ((LinearLayout.LayoutParams) ((View) opts.getParent()).getLayoutParams()).topMargin = ui.dp(12);
        LinearLayout r1 = ui.hrow(opts, 0);
        powerChips[0] = chip(r1, "Burst", v -> { power = "burst"; paintChips(); });
        powerChips[1] = chip(r1, "Power saver", v -> { power = "power_saver"; paintChips(); });
        LinearLayout r2 = ui.hrow(opts, 8);
        ttaChips[0] = chip(r2, "4 TTA views", v -> { tta = true; paintChips(); });
        ttaChips[1] = chip(r2, "1 view", v -> { tta = false; paintChips(); });
        paintChips();
        runButton = new MaterialButton(this);
        runButton.setText("Run");
        runButton.setAllCaps(false);
        runButton.setTextSize(16);
        runButton.setCornerRadius(ui.dp(12));
        runButton.setOnClickListener(v -> start());
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52));
        bp.topMargin = ui.dp(10);
        opts.addView(runButton, bp);
        status = ui.text(13, R.color.text_muted);
        status.setPadding(0, ui.dp(6), 0, 0);
        status.setText("Point the camera at a monitor showing a road, then Run");
        opts.addView(status);

        TextView h = ui.text(20, R.color.text_main);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setText("Time per reading (median)");
        h.setPadding(0, ui.dp(20), 0, ui.dp(8));
        page.addView(h);
        LinearLayout c = ui.card(page);
        chart = new LatencyChart(this);
        c.addView(chart, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(LatencyChart.heightDp())));
        table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        c.addView(table);
        cameraNote = ui.text(12, R.color.text_muted);
        cameraNote.setPadding(0, ui.dp(6), 0, 0);
        c.addView(cameraNote);

        MaterialButton home = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        home.setText("Home");
        home.setAllCaps(false);
        home.setTextSize(17);
        home.setOnClickListener(v -> finish());
        page.addView(home);
        return scroll;
    }
}
