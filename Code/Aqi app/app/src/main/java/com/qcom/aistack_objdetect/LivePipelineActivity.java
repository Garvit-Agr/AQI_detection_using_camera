package com.qcom.aistack_objdetect;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import org.opencv.android.OpenCVLoader;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

/**
 * Live pipeline: the camera feed going through every stage, each shown live on its own card.
 * (Stage 3, Change watch: see ChangeWatcher / ChangeGraph. A sudden change in the scene triggers an extra reading.)
 *
 *   1 Camera          the feed (tap the picture to turn it level)
 *   2 Last 5 frames   the frame store: every new frame goes in, the oldest is discarded
 *   3 Frame picking   for each look, the sharpest of the 5 frames that is not blinded by glare
 *   4 NPU             when the next reading is due (Nyquist rule, vehicle speed), looks per reading, time, power mode
 *   5 Sensors         temperature and humidity from the ESP32 on USB (or the internet), PM if fitted
 *   6 Air quality     the reading, how sure it is, the sensor's answer and the last readings
 *   8 Area map        every reading placed by GPS; one estimate per 100 m area; sent to the central server (MapSync)
 *   9 Look rate       how often to look: floor + (ceiling - floor) x headroom x need (DynamicRate)
 *  10 Dataset         save a frame and a row of readings every second
 *
 * The same pipeline code as Drive mode's live camera (DriveSources.Camera + DriveEngine); only the screen differs.
 * adb: am start -n com.qcom.aistack_objdetect/.LivePipelineActivity [--ez test_sensor true] [--ez record true]
 *      [--es source test|camera|usb|clips]   (test = the recorded drive videos; usb = a dashcam in PC-camera mode on
 *      the USB port; clips = a dashcam as a USB drive, its newest clips; camera = the QIDK's camera. Remembered.)
 */
public class LivePipelineActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 11, REQ_FOLDER = 12;
    /** The picture sources, as on the page: the QIDK's camera, a dashcam live on USB, a dashcam's clips on USB. */
    private static final String[] SOURCES = {"camera", "usb", "clips"};
    private static final String[] SOURCE_NAMES = {"QIDK camera", "USB dashcam", "Dashcam clips"};
    private String source = "camera";
    private boolean shutDown;
    private static final int[] AQI_COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};
    private static final int[] AQI_TEXT = {0xFF248A3D, 0xFF6B9A1E, 0xFFB58B00, 0xFFD97A00, 0xFFFF3B30, 0xFFA2213E};
    private static final int STRIP = 20;

    private DriveSensors sensors;
    private DriveSources.Camera cam;
    private DriveEngine engine;
    private volatile DriveEngine.State latest;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean running;

    // 1 camera
    private ImageView preview;
    private TextView camLine, status;
    // 2 frame store
    private final ImageView[] slotViews = new ImageView[DriveSources.Camera.KEEP];
    private final TextView[] slotLabels = new TextView[DriveSources.Camera.KEEP];
    private final FrameLayout[] slotBoxes = new FrameLayout[DriveSources.Camera.KEEP];
    private TextView storeLine, memLine;
    // 3 change watch
    private final ChangeWatcher watcher = new ChangeWatcher();
    private ChangeGraph changeGraph;
    private TextView changeLine, triggerLine;
    private Thread watchThread;
    private volatile long requestedAtMs;
    private String lastTrigger = "";
    // 4 frame picking
    private TextView pickLine;
    private LinearLayout pickBars;
    // 5 NPU
    private TextView ruleValue, speedValue, nextValue, looksValue, timeValue, busyValue, modeValue, tempValue;
    // 6 sensors
    private TextView sensorTitle, sensorLine;
    // 7 result
    private TextView aqiName, aqiSure, aqiActual;
    private View aqiBar;
    private LinearLayout strip;
    private final ArrayDeque<int[]> readings = new ArrayDeque<>();    // {category, confidence %}
    private int lastEvals = -1;
    // 8 area map
    private final AreaMap areaMap = new AreaMap();
    private MapSync sync;
    private AreaMapView areaView;
    private TextView areaBig, areaLine, areaNote, placeLine, syncLine;
    private final ArrayDeque<double[]> track = new ArrayDeque<>();       // {x, y} metres: where the unit has been
    private Thread routeThread;
    private String lastAreaNote = "";
    private long lastAreaDrawMs;
    // 9 look rate
    private final DynamicRate dynamic = new DynamicRate();
    private RateGraph rateGraph;
    private TextView rateBig, rateFormula, rateFloor, rateCeiling, rateHeadroom, rateNeed;
    private long lastRateMs;
    // 10 dataset
    private TextView dataLine;
    private MaterialButton saveButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        HomeScreenActivity.npuModelChangedElsewhere = true;      // we load our own model on the NPU

        sensors = new DriveSensors(this);
        sensors.start();
        android.content.Intent in = getIntent();
        source = in != null && in.hasExtra("source") ? in.getStringExtra("source") : prefs().getString("source", "camera");
        String folder = prefs().getString("clips_folder", null);
        if ("test".equals(source)) cam = new DriveSources.Camera(new java.io.File(getExternalFilesDir(null), "drive"));   // the recorded drive as a camera
        else if ("usb".equals(source)) cam = DriveSources.Camera.usbDashcam();
        else if ("clips".equals(source) && folder != null) cam = DriveSources.Camera.dashcamClips(android.net.Uri.parse(folder));
        else { source = "camera"; cam = new DriveSources.Camera(); }
        cam.sensors = sensors;
        cam.turns = prefs().getInt("turns", 0);
        setContentView(buildPage());

        java.util.List<String> need = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (need.isEmpty()) start();
        else requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) sensors.startGps();
        start();
    }

    private SharedPreferences prefs() { return getSharedPreferences("live_camera", MODE_PRIVATE); }

    private void start() {
        if (engine != null) return;
        engine = new DriveEngine(this, sensors, cam, s -> latest = s);
        engine.setRule(AutoController.NYQUIST_RULE);
        engine.setPowerMode(null);                              // Auto
        engine.start();
        running = true;
        ui.post(refresh);
        watchThread = new Thread(this::watch, "change-watch");
        watchThread.start();
        String id = android.provider.Settings.Secure.getString(getContentResolver(), android.provider.Settings.Secure.ANDROID_ID);
        sync = new MapSync(prefs().getString("server", "http://localhost:8765"),
                "QIDK-" + (id == null || id.length() < 4 ? "0000" : id.substring(id.length() - 4).toUpperCase(Locale.US)));
        sync.start();
        applyIntent(getIntent());
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        applyIntent(intent);
    }

    /**
     * adb: --ez test_sensor true (test sensor values without an ESP32), --ez record true|false,
     *      --es server http://192.168.1.5:8765 (the map server; remembered),
     *      --es test_gps "17.4455,78.3489" (a fixed test position), --ez test_route true (a test route from IIIT
     *      to Jubilee Hills and back at 30 km/h). Readings placed with a test position are marked as tests.
     */
    private void applyIntent(android.content.Intent i) {
        if (i == null || cam == null) return;
        if (i.hasExtra("test_sensor")) cam.sensorLink.setTestValues(i.getBooleanExtra("test_sensor", false));
        if (i.hasExtra("record")) setSaving(i.getBooleanExtra("record", false));
        if (i.hasExtra("server") && sync != null) {
            sync.setServer(i.getStringExtra("server"));
            prefs().edit().putString("server", sync.server()).apply();
        }
        if (i.hasExtra("test_gps")) {
            try {
                String[] p = i.getStringExtra("test_gps").split(",");
                stopTestRoute();
                sensors.setTestFix(new double[]{Double.parseDouble(p[0].trim()), Double.parseDouble(p[1].trim()), 0});
            } catch (Exception e) {
                Toast.makeText(this, "test_gps must be \"lat,lon\"", Toast.LENGTH_LONG).show();
            }
        }
        if (i.hasExtra("test_route")) {
            stopTestRoute();
            if (i.getBooleanExtra("test_route", false)) startTestRoute(); else sensors.setTestFix(null);
        }
    }

    private void stopTestRoute() {
        if (routeThread != null) routeThread.interrupt();
        routeThread = null;
    }

    /** A test route: IIIT, Gachibowli, Hitec City, Madhapur, Jubilee Hills and back, at 30 km/h. */
    private void startTestRoute() {
        final double[][] stops = {{17.4455, 78.3489}, {17.4401, 78.3489}, {17.4504, 78.3810}, {17.4483, 78.3915}, {17.4326, 78.4071}};
        routeThread = new Thread(() -> {
            double[][] xy = new double[stops.length][];
            for (int k = 0; k < stops.length; k++) xy[k] = AreaMap.toXy(stops[k][0], stops[k][1]);
            double pos = 0, dir = 1, total = 0, kmh = 30;
            for (int k = 1; k < xy.length; k++) total += Math.hypot(xy[k][0] - xy[k - 1][0], xy[k][1] - xy[k - 1][1]);
            while (!Thread.currentThread().isInterrupted()) {
                pos += dir * kmh / 3.6 * 0.5;
                if (pos <= 0 || pos >= total) { dir = -dir; pos = Math.max(0, Math.min(total, pos)); }
                double left = pos;
                double[] at = xy[xy.length - 1];
                for (int k = 1; k < xy.length; k++) {
                    double leg = Math.hypot(xy[k][0] - xy[k - 1][0], xy[k][1] - xy[k - 1][1]);
                    if (left <= leg) { at = new double[]{xy[k - 1][0] + (xy[k][0] - xy[k - 1][0]) * left / leg, xy[k - 1][1] + (xy[k][1] - xy[k - 1][1]) * left / leg}; break; }
                    left -= leg;
                }
                double[] ll = AreaMap.toLatLon(at[0], at[1]);
                sensors.setTestFix(new double[]{ll[0], ll[1], kmh});
                try { Thread.sleep(500); } catch (InterruptedException e) { return; }
            }
        }, "test-route");
        routeThread.start();
    }

    /** Change watch: 4 checks a second on the newest frame; a sudden change asks the engine for a reading now. */
    private void watch() {
        while (running) {
            long t0 = System.currentTimeMillis();
            FrameRing.Slot slot = cam.ring.newest();
            if (slot != null) {
                try {
                    double[] h = HazeFeatures.of(slot.front);
                    DriveEngine.State s = latest;
                    long lastReading = Math.max(s == null ? 0 : s.lastEvalAtMs, requestedAtMs);
                    String reason = watcher.add(h, t0, lastReading);
                    if (reason != null && engine != null) {
                        requestedAtMs = t0;
                        engine.requestReading(reason);
                    }
                } catch (Exception ignored) {
                } finally {
                    slot.release();
                }
            }
            try { Thread.sleep(Math.max(20, ChangeWatcher.PERIOD_MS - (System.currentTimeMillis() - t0))); } catch (InterruptedException e) { return; }
        }
    }

    /** Opens the page again with another picture source (the engine, camera and threads of this one are closed first). */
    private void switchSource(String key) {
        if (key.equals(source)) return;
        prefs().edit().putString("source", key).apply();
        shutDown();
        finish();
        startActivity(new android.content.Intent(this, LivePipelineActivity.class).putExtra("source", key));
        overridePendingTransition(0, 0);
    }

    /** Lets the user pick the dashcam's video folder (on the dashcam, connected as a USB drive). */
    private void pickClipsFolder() {
        try {
            startActivityForResult(new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker on this device", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        android.net.Uri uri = data.getData();
        try { getContentResolver().takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) { }
        prefs().edit().putString("clips_folder", uri.toString()).apply();
        source = "";                                              // force the switch even if clips was on
        switchSource("clips");
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        shutDown();
    }

    private void shutDown() {
        if (shutDown) return;
        shutDown = true;
        running = false;
        if (watchThread != null) watchThread.interrupt();
        stopTestRoute();
        if (sync != null) sync.stop();
        ui.removeCallbacksAndMessages(null);
        if (engine != null) engine.stop();                     // closes the camera, the ESP32 link and the recorder
        if (sensors != null) sensors.stop();
    }

    // ---------------------------------------------------------------------------------------------
    // Refresh: four times a second
    // ---------------------------------------------------------------------------------------------

    private long lastPictureMs;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try { render(); } catch (Exception ignored) { }
            ui.postDelayed(this, 250);
        }
    };

    private void render() {
        DriveEngine.State s = latest;
        long now = SystemClock.uptimeMillis();
        if (now - lastPictureMs >= 250) {
            lastPictureMs = now;
            Bitmap[] b = cam.previews(480);
            if (b != null) preview.setImageBitmap(b[0]);
            renderStore();
        }
        if (s == null) return;
        status.setText(s.ready ? "Running" : s.status);
        status.setTextColor(getColor(s.ready ? R.color.ok_green : s.status.startsWith("Error") || s.status.startsWith("No camera") ? R.color.ios_red : R.color.text_muted));

        // 1 camera
        int cams = cam.cameras();
        String from = cam.sourceStatus();
        boolean frames = cam.ring.received() > 0;
        camLine.setText(!from.isEmpty() && !frames ? from
                : cams == 0 ? "Waiting for the camera"
                : (from.isEmpty() ? "" : from + "\n") + String.format(Locale.US, "%.0f fps  ·  %s  ·  %s",
                s.sourceFps, cams == 2 ? "front + rear" : "1 view (used for front and rear)", sizeText()));

        // 4 frame picking
        renderPick();

        // 5 NPU
        double rate = Math.max(0.01, s.rateHz);
        ruleValue.setText(String.format(Locale.US, "%.2f readings/s  (one every %.0f s)", rate, 1 / rate));
        speedValue.setText(String.format(Locale.US, "%.0f km/h  ·  %s", s.vehicleKmh, s.vehicleSource == null ? "" : s.vehicleSource));
        if (s.lastEvalAtMs > 0) {
            double left = (s.lastEvalAtMs + 1000.0 / rate - System.currentTimeMillis()) / 1000.0;
            nextValue.setText(left > 0.05 ? String.format(Locale.US, "in %.1f s", left) : "now");
        } else nextValue.setText("first reading starting");
        looksValue.setText(s.liveLooks == 0 ? "–" : s.liveLooks + (s.liveLooks > 3 ? "  (unsure, looked again)" : "  (sure after 3)"));
        timeValue.setText(s.liveLooks == 0 ? "–" : String.format(Locale.US, "%.0f ms per look  ·  %.0f ms per reading",
                s.lastEvalMs / s.liveLooks, s.lastEvalMs));
        busyValue.setText(String.format(Locale.US, "%.1f %%", s.npuBusyPct));
        modeValue.setText("Auto  ·  now " + ("burst".equals(s.profile) ? "Burst" : "power_saver".equals(s.profile) ? "Power saver" : s.profile));
        tempValue.setText(String.format(Locale.US, "NPU %.1f °C  ·  CPU %.1f °C", s.in.npuC, s.in.cpuC));

        // 6 sensors
        SensorLink.Reading r = cam.sensorLink.fresh();
        DriveSources.Camera.Weather w = cam.weatherNow();
        if (r != null) {
            sensorTitle.setText(cam.sensorLink.isTestValues() ? "Test values (no ESP32)" : "ESP32 on USB");
            sensorLine.setText(String.format(Locale.US, "%.1f °C  ·  %.0f %% humidity", r.tempC, r.humPct)
                    + (r.hasPm() ? String.format(Locale.US, "\nPM2.5 %.0f  ·  PM10 %.0f µg/m³  ·  %s", r.pm25, r.pm10, AqiSmoother.NAMES[AreaMap.category(r.aqi())]) : "\nno PM sensor"));
        } else {
            sensorTitle.setText(cam.sensorLink.status());
            sensorLine.setText("internet".equals(w.source)
                    ? String.format(Locale.US, "Weather from the internet: %.1f °C  ·  %.0f %%", w.tempC, w.humPct)
                    : "No weather yet: using 28 °C, 50 %");
        }
        sensorLine.append(String.format(Locale.US, "\n%s  ·  %s (from the clock)", w.season, w.night ? "Night" : "Day"));

        // 7 result
        cam.predCat = s.smooth;
        cam.predConf = s.confidence;
        if (s.smooth >= 0) {
            aqiName.setText(AqiSmoother.NAMES[s.smooth]);
            aqiName.setTextColor(AQI_TEXT[s.smooth]);
            ((GradientDrawable) aqiBar.getBackground()).setColor(AQI_COLORS[s.smooth]);
            aqiSure.setText(String.format(Locale.US, "%.0f%% sure  ·  %s", 100 * s.confidence, AqiSmoother.RANGES[s.smooth]));
        }
        aqiActual.setText(s.truth >= 0 ? "Sensor says: " + AqiSmoother.NAMES[s.truth] + (s.truth == s.smooth ? "  ✓" : "  ✗") : "No PM sensor to compare");
        if (s.evals != lastEvals && s.evals > 0) {
            placeReading(s);
            watcher.addReading(s.lastEvalAtMs, s.lastReason, 0);
            if (s.lastReason != null) lastTrigger = s.lastReason + "  at " + new java.text.SimpleDateFormat("HH:mm:ss", Locale.US).format(new java.util.Date(s.lastEvalAtMs));
        }
        renderChange();
        if (s.evals != lastEvals && s.smooth >= 0) {
            if (lastEvals >= 0) {
                readings.addLast(new int[]{s.smooth, (int) Math.round(100 * s.confidence)});
                while (readings.size() > STRIP) readings.removeFirst();
                renderStrip();
            }
            lastEvals = s.evals;
        }

        // 8 area map
        renderArea();

        // 9 look rate
        updateRate(s);

        // 10 dataset
        renderDataset();
    }

    /** Once a second: decide the look rate from everything above (DynamicRate) and hand it to the engine. */
    private void updateRate(DriveEngine.State s) {
        long nowUp = SystemClock.uptimeMillis();
        if (nowUp - lastRateMs < 1000) return;
        lastRateMs = nowUp;
        double nowS = System.currentTimeMillis() / 1000.0;
        DynamicRate.Inputs in = new DynamicRate.Inputs();
        in.speedKmh = s.vehicleKmh;
        in.cameraFps = s.sourceFps;
        in.readingS = s.readingWallMs > 0 ? s.readingWallMs / 1000.0 : 1.0;
        in.npuC = s.in.npuC;
        in.cpuC = s.in.cpuC;
        in.charging = s.in.charging;
        in.batteryPct = s.in.batteryPct;
        ChangeWatcher.Point cp = watcher.last();
        in.changeScore = cp == null ? 0 : cp.score;
        in.confidence = s.evals == 0 ? -1 : max(s.rawProbs);
        double[] fix = sensors.gpsFix();
        if (fix != null) {
            double[] need = mapNeed(fix, nowS);
            in.mapNeed = need[0];
            in.areaConf = need[1];
            in.mapWhy = mapWhy;
            List<Double> stale = new java.util.ArrayList<>();          // how fast the areas around here go stale (learned)
            // only areas with at least 10 readings count, and at least 5 of them: the floor must not move on thin evidence
            for (AreaMap.Cell c : areaMap.near(fix[0], fix[1], 300)) if (c.n >= 10) stale.add(c.staleS());
            if (sync != null) for (MapSync.ServerCell c : sync.cells()) if (c.n >= 10 && !Double.isNaN(c.staleS)) stale.add(c.staleS);
            if (stale.size() >= 5) { java.util.Collections.sort(stale); in.localStaleS = stale.get(stale.size() / 2); }
        }
        DynamicRate.Point p = dynamic.update(in, System.currentTimeMillis());
        if (engine != null) engine.setRate(p.rate);

        rateGraph.setData(dynamic.history(), watcher.readings(), System.currentTimeMillis());
        rateBig.setText(String.format(Locale.US, "%.2f readings/s  ·  one every %.1f s", p.rate, 1 / p.rate));
        rateFormula.setText(String.format(Locale.US, "= floor %.2f + (ceiling %.2f − floor %.2f) × headroom %.2f × need %.2f",
                p.floor, p.ceiling, p.floor, p.headroom, p.need));
        rateFloor.setText(String.format(Locale.US, "%.2f /s  ·  %s", p.floor, p.floorWhy));
        rateCeiling.setText(String.format(Locale.US, "%.2f /s  ·  one reading takes %.1f s (camera %.0f fps)", p.ceiling, in.readingS, in.cameraFps));
        rateHeadroom.setText(String.format(Locale.US, "%.2f  ·  %s", p.headroom, p.headroomWhy));
        rateNeed.setText(String.format(Locale.US, "%.2f  ·  %s\nchange %.2f  ·  unsure %.2f  ·  map %s", p.need, p.needWhy,
                p.needChange, p.needUnsure, fix == null ? "no position" : String.format(Locale.US, "%.2f", p.needMap)));
    }

    private static double max(double[] a) { double m = 0; if (a != null) for (double v : a) m = Math.max(m, v); return m; }

    private String mapWhy = "";

    /**
     * What a reading is worth for the map, 0..1: how uncertain the area here and the areas 100, 200 and 300 m ahead
     * are (never read = fully uncertain), counted more where the AQI is high. Uses the server's cells (all buses)
     * when connected, the unit's own otherwise.
     */
    private double[] mapNeed(double[] fix, double nowS) {
        double[] here = AreaMap.toXy(fix[0], fix[1]);
        double hx = 0, hy = 0;                                        // heading from the track
        boolean moving = fix[2] >= 3 && track.size() >= 2;
        if (moving) {
            double[] back = null;
            for (java.util.Iterator<double[]> it = track.descendingIterator(); it.hasNext(); ) {
                double[] t = it.next();
                if (Math.hypot(here[0] - t[0], here[1] - t[1]) >= 30) { back = t; break; }
            }
            if (back == null) moving = false;
            else { double l = Math.hypot(here[0] - back[0], here[1] - back[1]); hx = (here[0] - back[0]) / l; hy = (here[1] - back[1]) / l; }
        }
        List<MapSync.ServerCell> remote = sync == null ? new java.util.ArrayList<>() : sync.cells();
        double sum = 0, worst = -1, confHere = 0;
        int count = 0;
        String why = "";
        for (int step = 0; step <= (moving ? 3 : 0); step++) {
            double x = here[0] + hx * 100 * step, y = here[1] + hy * 100 * step;
            double conf = 0, aqi = Double.NaN, age = Double.NaN;
            if (!remote.isEmpty()) {
                for (MapSync.ServerCell c : remote) {
                    double[] sw = AreaMap.toXy(c.swLat, c.swLon), ne = AreaMap.toXy(c.neLat, c.neLon);
                    if (x >= sw[0] && x < ne[0] && y >= sw[1] && y < ne[1]) { conf = c.conf; aqi = c.aqi; age = c.ageS; break; }
                }
            } else {
                double[] ll = AreaMap.toLatLon(x, y);
                AreaMap.Cell c = areaMap.cellAt(ll[0], ll[1]);
                if (c != null && c.known) { conf = c.confAt(nowS); aqi = c.aqi(); age = nowS - c.t; }
            }
            if (step == 0) confHere = conf;
            double importance = Double.isNaN(aqi) ? 1 : Math.max(0.6, Math.min(1.5, aqi / 150));
            double v = Math.min(1, (1 - conf) * importance);
            sum += v;
            count++;
            if (v > worst) {
                worst = v;
                String where = step == 0 ? "this area" : "the area " + (100 * step) + " m ahead";
                why = Double.isNaN(aqi) ? where + " has never been read"
                        : importance > 1.2 ? String.format(Locale.US, "%s is %s and %.0f%% sure", where, AqiSmoother.NAMES[AreaMap.category(aqi)], 100 * conf)
                        : String.format(Locale.US, "%s is %.0f%% sure, last updated %s ago", where, 100 * conf, span(age));
            }
        }
        mapWhy = why;
        return new double[]{sum / count, confHere};
    }

    /** Puts a new reading on the map (the unit's own and, through the sync, the server's), if the position is known. */
    private void placeReading(DriveEngine.State s) {
        double[] fix = sensors.gpsFix();
        if (fix == null || s.rawProbs == null) { lastAreaNote = "The last reading had no position, so it is not on the map"; return; }
        double[] v = AreaMap.valueOf(s.rawProbs);
        double t = s.lastEvalAtMs / 1000.0;
        AreaMap.Result r = areaMap.add(t, fix[0], fix[1], v[0], v[1]);
        if (sync != null) { sync.setTest(sensors.isTestFix()); sync.add(t, fix[0], fix[1], v[0], v[1], fix[2]); }
        lastAreaNote = String.format(Locale.US, "Last reading: %s, %.0f%% sure", AqiSmoother.NAMES[DemoFleet.argmax(s.rawProbs)], 100 * DemoFleet.max(s.rawProbs))
                + (r == AreaMap.Result.HELD ? "  ·  a surprise for this area: held until a second reading agrees"
                : r == AreaMap.Result.EVENT ? "  ·  a second reading agreed: sudden change, the area jumped to it" : "");
    }

    private void renderArea() {
        long nowUp = SystemClock.uptimeMillis();
        if (nowUp - lastAreaDrawMs < 1000) return;                    // once a second is plenty
        lastAreaDrawMs = nowUp;
        double now = System.currentTimeMillis() / 1000.0;
        double[] fix = sensors.gpsFix();
        syncLine.setText(sync == null ? "" : String.format(Locale.US, "Server %s  ·  %s\n%s  ·  %,d readings sent  ·  %d waiting  (tap to change the address)",
                sync.server().isEmpty() ? "not set" : sync.server(), sync.status(), sync.bus(), sync.sent(), sync.waiting()));
        areaNote.setText(lastAreaNote);
        if (fix == null) {
            areaView.setData(false, 0, 0, new java.util.ArrayList<>(), new java.util.ArrayList<>(), "");
            areaBig.setText("No position");
            areaBig.setTextColor(getColor(R.color.text_muted));
            areaLine.setText("Readings are taken, but cannot be placed on the map without GPS.");
            placeLine.setText("Waiting for a GPS fix (it needs a view of the sky)");
            return;
        }
        double[] xy = AreaMap.toXy(fix[0], fix[1]);
        if (track.isEmpty() || Math.hypot(track.peekLast()[0] - xy[0], track.peekLast()[1] - xy[1]) > 5) {
            track.addLast(xy);
            while (track.size() > 300) track.removeFirst();
        }
        if (sync != null) { sync.setPlace(fix[0], fix[1]); sync.setTest(sensors.isTestFix()); }
        List<MapSync.ServerCell> remote = sync == null ? new java.util.ArrayList<>() : sync.cells();
        List<AreaMapView.Box> boxes = new java.util.ArrayList<>();
        boolean fromServer = !remote.isEmpty();
        MapSync.ServerCell hereRemote = null;
        if (fromServer) {
            for (MapSync.ServerCell c : remote) {
                AreaMapView.Box b = new AreaMapView.Box();
                double[] sw = AreaMap.toXy(c.swLat, c.swLon), ne = AreaMap.toXy(c.neLat, c.neLon);
                b.x0 = sw[0]; b.y0 = sw[1]; b.x1 = ne[0]; b.y1 = ne[1]; b.cat = c.cat; b.conf = c.conf;
                boxes.add(b);
                if (xy[0] >= sw[0] && xy[0] < ne[0] && xy[1] >= sw[1] && xy[1] < ne[1]) hereRemote = c;
            }
        } else {
            for (AreaMap.Cell c : areaMap.near(fix[0], fix[1], AreaMapView.HALF_M * 1.5)) {
                AreaMapView.Box b = new AreaMapView.Box();
                b.x0 = c.ix * AreaMap.CELL_M; b.y0 = c.iy * AreaMap.CELL_M; b.x1 = b.x0 + AreaMap.CELL_M; b.y1 = b.y0 + AreaMap.CELL_M;
                b.cat = AreaMap.category(c.aqi()); b.conf = c.confAt(now);
                boxes.add(b);
            }
        }
        areaView.setData(true, xy[0], xy[1], boxes, new java.util.ArrayList<>(track), fromServer ? "all buses (server)" : "this unit only");
        AreaMap.Cell mine = areaMap.cellAt(fix[0], fix[1]);
        if (hereRemote != null) {
            areaBig.setText(String.format(Locale.US, "%s  ·  %.0f%% sure", AqiSmoother.NAMES[hereRemote.cat], 100 * hereRemote.conf));
            areaBig.setTextColor(AQI_TEXT[hereRemote.cat]);
            areaLine.setText((hereRemote.n == 0 ? "All buses: no reading in this area itself yet, estimated from readings nearby  ·  updated " + span(hereRemote.ageS) + " ago"
                    : String.format(Locale.US, "All buses: %d reading%s here from %d bus%s  ·  updated %s ago", hereRemote.n, hereRemote.n == 1 ? "" : "s",
                    hereRemote.buses, hereRemote.buses == 1 ? "" : "es", span(hereRemote.ageS)))
                    + (mine != null && mine.known ? String.format(Locale.US, "\nThis unit alone: %s from %d reading%s here", DemoFleet.mapClass(mine, now), mine.n, mine.n == 1 ? "" : "s") : ""));
        } else if (mine != null && mine.known) {
            int cat = AreaMap.category(mine.aqi());
            areaBig.setText(DemoFleet.mapClass(mine, now));
            areaBig.setTextColor(AQI_TEXT[cat]);
            areaLine.setText(String.format(Locale.US, "This unit alone: %d reading%s here  ·  updated %s ago  ·  goes stale in about %s (learned)",
                    mine.n, mine.n == 1 ? "" : "s", span(now - mine.t), span(mine.staleS())));
        } else {
            areaBig.setText("Nothing known here yet");
            areaBig.setTextColor(getColor(R.color.text_muted));
            areaLine.setText("The next reading will start this area's estimate.");
        }
        placeLine.setText(String.format(Locale.US, "%.5f, %.5f  ·  %s  ·  %,d areas read by this unit", fix[0], fix[1],
                sensors.isTestFix() ? "test position (readings marked as tests)" : "GPS", areaMap.cellsRead()));
    }

    private static String span(double s) {
        return s < 90 ? String.format(Locale.US, "%.0f s", s) : s < 5400 ? String.format(Locale.US, "%.0f min", s / 60) : String.format(Locale.US, "%.1f h", s / 3600);
    }

    private void editServer() {
        android.widget.EditText box = new android.widget.EditText(this);
        box.setText(sync.server());
        box.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        box.setHint("http://192.168.1.5:8765");
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("Map server address")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    sync.setServer(box.getText().toString());
                    prefs().edit().putString("server", sync.server()).apply();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private String sizeText() {
        String size = cam.frameSize;
        return size.isEmpty() ? "" : size + (size.indexOf(" × ") > 0 && Integer.parseInt(size.split(" × ")[0]) < Integer.parseInt(size.split(" × ")[1]) ? "  ·  taller than wide: tap to turn" : "");
    }

    private void renderStore() {
        List<FrameRing.Thumb> thumbs = cam.ring.thumbnails(160);
        DriveSources.Camera.Pick pick = cam.lastPick;
        for (int i = 0; i < slotViews.length; i++) {
            FrameRing.Thumb t = i < thumbs.size() ? thumbs.get(i) : null;
            slotViews[i].setImageBitmap(t == null ? null : t.bitmap);
            slotLabels[i].setText(t == null ? "empty" : "#" + t.number);
            boolean chosen = t != null && pick != null && pick.chosen == t.number && System.currentTimeMillis() - pick.atMs < 4000;
            GradientDrawable g = (GradientDrawable) slotBoxes[i].getBackground();
            g.setStroke(dp(chosen ? 3 : 1), chosen ? getColor(R.color.ios_green) : getColor(R.color.separator));
        }
        storeLine.setText(String.format(Locale.US, "%,d received  ·  %d kept  ·  %,d discarded",
                cam.ring.received(), cam.ring.size(), cam.ring.discarded()));
        long pssKb = android.os.Debug.getPss();
        memLine.setText(String.format(Locale.US, "Oldest on the left, newest on the right  ·  app memory %,d MB (stays flat)", pssKb / 1024));
    }

    private void renderChange() {
        changeGraph.setData(watcher.history(), watcher.readings(), System.currentTimeMillis());
        ChangeWatcher.Point p = watcher.last();
        String now = p == null ? "Waiting for frames" : String.format(Locale.US, "Now: haze %.1f×  ·  visibility %.1f×  ·  brightness %.1f×  ·  colour %.1f×  (trigger at 3×)",
                p.change[0], p.change[1], p.change[2], p.change[3]);
        changeLine.setText(now + String.format(Locale.US, "\nReadings: %d by the rule  ·  %d triggered by a change", watcher.ruleCount(), watcher.triggeredCount()));
        triggerLine.setText(lastTrigger.isEmpty() ? "No trigger yet" : "Last trigger: " + lastTrigger);    // always shown: no layout jump
    }

    private void renderPick() {
        DriveSources.Camera.Pick pick = cam.lastPick;
        if (pick == null) { pickLine.setText("Waiting for the first reading"); return; }
        double max = 1e-9;
        for (double q : pick.quality) max = Math.max(max, q);
        pickBars.removeAllViews();
        for (int i = pick.numbers.length - 1; i >= 0; i--) {         // oldest first, like the store above
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = text(13, R.color.text_main);
            n.setText("#" + pick.numbers[i]);
            n.setMinWidth(dp(70));
            View bar = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(3));
            boolean chosen = pick.numbers[i] == pick.chosen;
            g.setColor(getColor(chosen ? R.color.ios_green : R.color.ios_fill));
            bar.setBackground(g);
            int w = (int) Math.round(dp(170) * pick.quality[i] / max);
            TextView v = text(12, chosen ? R.color.ok_green : R.color.text_muted);
            v.setText(String.format(Locale.US, "  %.1f%s", pick.quality[i], chosen ? "  picked" : pick.quality[i] == 0 ? "  black / blinded" : ""));
            row.addView(n);
            row.addView(bar, new LinearLayout.LayoutParams(Math.max(dp(2), w), dp(12)));
            row.addView(v);
            row.setPadding(0, dp(3), 0, dp(3));
            pickBars.addView(row);
        }
        long ago = (System.currentTimeMillis() - pick.atMs) / 1000;
        pickLine.setText(String.format(Locale.US, "Last look %d s ago: frame #%d picked as the sharpest (score = sharpness, cut by glare)",
                ago, pick.chosen));
    }

    private void renderStrip() {
        strip.removeAllViews();
        for (int[] r : readings) {
            View v = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(3));
            g.setColor(AQI_COLORS[r[0]]);
            v.setBackground(g);
            v.setAlpha(0.35f + 0.65f * Math.min(1, r[1] / 100f));      // paler when less sure
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(22), 1);
            lp.setMarginEnd(dp(3));
            strip.addView(v, lp);
        }
    }

    private void renderDataset() {
        DriveRecorder rec = cam.recorder;
        java.io.File dir = getExternalFilesDir(null);
        double freeGb = dir == null ? 0 : dir.getUsableSpace() / 1e9;
        if (rec.isOn()) {
            dataLine.setText(String.format(Locale.US, "Saving: %,d frames  ·  %s\nOne frame + one row of readings per second  ·  %.1f GB free",
                    rec.saved(), rec.folder(), freeGb));
        } else {
            String note = rec.note();
            dataLine.setText((!note.isEmpty() ? note : rec.saved() > 0 ? String.format(Locale.US, "Saved %,d frames in %s", rec.saved(), rec.folder())
                    : "Not saving") + String.format(Locale.US, "\n%.1f GB free  ·  about 0.7 GB per hour with one camera", freeGb));
        }
        showSaving();
    }

    private void setSaving(boolean on) {
        if (on) {
            String problem = cam.recorder.start(this);
            if (problem != null) Toast.makeText(this, problem, Toast.LENGTH_LONG).show();
        } else {
            cam.recorder.stop();
        }
        showSaving();
    }

    private void showSaving() {
        boolean on = cam.recorder.isOn();
        saveButton.setText(on ? "Stop saving" : "Save dataset");
        saveButton.setBackgroundTintList(ColorStateList.valueOf(getColor(on ? R.color.ios_red : R.color.ios_blue)));
    }

    // ---------------------------------------------------------------------------------------------
    // Page
    // ---------------------------------------------------------------------------------------------

    private View buildPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);  // don't jump to a focused button
        scroll.setBackgroundColor(getColor(R.color.page_bg));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(24), dp(16), dp(32));
        scroll.addView(page);

        TextView title = text(34, R.color.text_main);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Live pipeline");
        page.addView(title);
        TextView sub = text(15, R.color.text_muted);
        sub.setText("Camera → last 5 frames → best frame → NPU → air quality, live on the QIDK");
        page.addView(sub);
        status = text(15, R.color.text_muted);
        status.setText("Starting…");
        status.setPadding(0, dp(4), 0, 0);
        page.addView(status);

        // 1 camera
        LinearLayout c1 = stage(page, "1", "Camera", "The live feed: the QIDK's camera, or the car's dashcam on USB (live in PC-camera mode, or its recorded clips as a USB drive). The model was trained on dashcam pictures: keep it level and wider than tall.");
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (int k = 0; k < SOURCES.length; k++) {
            final String key = SOURCES[k];
            TextView chip = text(13, R.color.text_main);
            chip.setText(SOURCE_NAMES[k]);
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setPadding(dp(6), dp(8), dp(6), dp(8));
            boolean on = key.equals(source);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(8));
            g.setColor(getColor(on ? R.color.ios_blue : R.color.page_bg));
            chip.setBackground(g);
            chip.setTextColor(on ? 0xFFFFFFFF : getColor(R.color.text_main));
            chip.setOnClickListener(v -> {
                if ("clips".equals(key) && prefs().getString("clips_folder", null) == null) pickClipsFolder();
                else switchSource(key);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (k > 0) lp.setMarginStart(dp(6));
            chips.addView(chip, lp);
        }
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chp.bottomMargin = dp(10);
        c1.addView(chips, chp);
        if ("clips".equals(source)) {
            TextView change = text(13, R.color.ios_blue);
            change.setText("Pick another dashcam folder");
            change.setPadding(0, 0, 0, dp(8));
            change.setOnClickListener(v -> pickClipsFolder());
            c1.addView(change);
        }
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(0xFF000000);
        preview.setOnClickListener(v -> {
            cam.turns = (cam.turns + 1) % 4;
            prefs().edit().putInt("turns", cam.turns).apply();
        });
        c1.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)));
        TextView hint = text(12, R.color.text_muted);
        hint.setText("Tap the picture to turn it");
        hint.setPadding(0, dp(4), 0, 0);
        c1.addView(hint);
        camLine = line(c1);

        // 2 frame store
        LinearLayout c2 = stage(page, "2", "Last 5 frames", "Every new camera frame goes into a slot; the oldest one is thrown away. Memory never grows.");
        LinearLayout slots = new LinearLayout(this);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < slotViews.length; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout box = new FrameLayout(this);
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xFF000000);
            g.setCornerRadius(dp(6));
            g.setStroke(dp(1), getColor(R.color.separator));
            box.setBackground(g);
            box.setPadding(dp(3), dp(3), dp(3), dp(3));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(iv, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            col.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(64)));
            TextView lbl = text(11, R.color.text_muted);
            lbl.setGravity(Gravity.CENTER);
            col.addView(lbl);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) lp.setMarginStart(dp(6));
            slots.addView(col, lp);
            slotViews[i] = iv; slotLabels[i] = lbl; slotBoxes[i] = box;
        }
        c2.addView(slots);
        storeLine = line(c2);
        storeLine.setTypeface(Typeface.DEFAULT_BOLD);
        memLine = line(c2);
        memLine.setTextSize(12);
        memLine.setTextColor(getColor(R.color.text_muted));

        // 3 change watch
        LinearLayout c3w = stage(page, "3", "Change watch", "Between readings the CPU checks the newest frame 4 times a second: haze, visibility, brightness, colour. If one jumps above 3× its usual wobble for half a second, a reading is taken at once instead of waiting for the rule.");
        changeGraph = new ChangeGraph(this);
        c3w.addView(changeGraph, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ChangeGraph.heightDp())));
        changeLine = line(c3w);
        changeLine.setTextSize(13);
        triggerLine = line(c3w);
        triggerLine.setTypeface(Typeface.DEFAULT_BOLD);
        triggerLine.setTextColor(getColor(R.color.ios_red));

        // 4 frame picking
        LinearLayout c3 = stage(page, "4", "Frame picking", "Each look uses the sharpest of the 5 frames, skipping ones blurred by a bump or blinded by headlights. Green frame above = the one picked.");
        pickBars = new LinearLayout(this);
        pickBars.setOrientation(LinearLayout.VERTICAL);
        pickBars.setPadding(0, dp(4), 0, 0);
        c3.addView(pickBars);
        pickLine = line(c3);
        pickLine.setTextSize(13);

        // 5 NPU
        LinearLayout c4 = stage(page, "5", "NPU", "Transformer + ML on the Hexagon NPU, 4 TTA views per look. One reading = 3 looks 0.4 s apart, averaged; up to 5 if still unsure.");
        ruleValue = row(c4, "Look rate now (decided in stage 9)");
        speedValue = row(c4, "Vehicle speed");
        nextValue = row(c4, "Next reading");
        looksValue = row(c4, "Looks in the last reading");
        timeValue = row(c4, "NPU time");
        busyValue = row(c4, "NPU busy");
        modeValue = row(c4, "Power mode");
        tempValue = row(c4, "Temperature");

        // 6 sensors
        LinearLayout c5 = stage(page, "6", "Sensors", "Temperature and humidity go into the model with the pictures. They come from the ESP32 on USB, else from the internet.");
        sensorTitle = line(c5);
        sensorTitle.setTypeface(Typeface.DEFAULT_BOLD);
        sensorLine = line(c5);

        // 7 air quality
        LinearLayout c6 = stage(page, "7", "Air quality", "The reading after the memory (a jump of 2+ categories needs a second reading to agree).");
        LinearLayout res = new LinearLayout(this);
        res.setOrientation(LinearLayout.HORIZONTAL);
        aqiBar = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(3));
        bg.setColor(getColor(R.color.ios_gray));
        aqiBar.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(6), LinearLayout.LayoutParams.MATCH_PARENT);
        bp.setMarginEnd(dp(12));
        res.addView(aqiBar, bp);
        LinearLayout rv = new LinearLayout(this);
        rv.setOrientation(LinearLayout.VERTICAL);
        aqiName = text(30, R.color.text_main);
        aqiName.setTypeface(Typeface.DEFAULT_BOLD);
        aqiName.setText("Waiting");
        aqiSure = text(14, R.color.text_muted);
        aqiActual = text(14, R.color.text_main);
        rv.addView(aqiName); rv.addView(aqiSure); rv.addView(aqiActual);
        res.addView(rv);
        c6.addView(res);
        TextView sl = text(12, R.color.text_muted);
        sl.setText("Last readings (paler = less sure)");
        sl.setPadding(0, dp(12), 0, dp(4));
        c6.addView(sl);
        strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        c6.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(22)));

        // 8 area map
        LinearLayout c8 = stage(page, "8", "Area map", "Every reading is placed on the map by GPS. Each 100 m area gets one estimate from all the readings taken there, with an uncertainty that grows as the readings get old. Readings go to the central server; its map of the roads around comes back.");
        areaBig = text(22, R.color.text_muted);
        areaBig.setTypeface(Typeface.DEFAULT_BOLD);
        areaBig.setText("No position");
        c8.addView(areaBig);
        areaLine = line(c8);
        areaLine.setPadding(0, dp(2), 0, dp(8));
        areaView = new AreaMapView(this);
        c8.addView(areaView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(280)));
        areaNote = line(c8);
        areaNote.setTextSize(13);
        placeLine = line(c8);
        placeLine.setTextSize(13);
        placeLine.setTextColor(getColor(R.color.text_muted));
        syncLine = line(c8);
        syncLine.setTextSize(13);
        syncLine.setTextColor(getColor(R.color.ios_blue));
        syncLine.setOnClickListener(v -> { if (sync != null) editServer(); });

        // 9 look rate
        LinearLayout c9 = stage(page, "9", "Look rate", "How often to take a reading, decided every second: never slower than the Nyquist floor, never faster than the unit can go, and in between as fast as it can afford (headroom) and as a reading is worth (need).");
        rateBig = text(22, R.color.ios_blue);
        rateBig.setTypeface(Typeface.DEFAULT_BOLD);
        rateBig.setText("–");
        c9.addView(rateBig);
        rateFormula = line(c9);
        rateFormula.setTextSize(13);
        rateFormula.setPadding(0, dp(2), 0, dp(8));
        rateGraph = new RateGraph(this);
        c9.addView(rateGraph, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(RateGraph.heightDp())));
        rateFloor = row(c9, "Floor");
        rateCeiling = row(c9, "Ceiling");
        rateHeadroom = row(c9, "Headroom");
        rateNeed = row(c9, "Need");

        // 10 dataset
        LinearLayout c7 = stage(page, "10", "Dataset", "Saves the newest frame(s) and one row of readings every second: time, GPS, speed, weather, PM, AQI, the prediction.");
        dataLine = line(c7);
        saveButton = new MaterialButton(this);
        saveButton.setAllCaps(false);
        saveButton.setTextSize(16);
        saveButton.setCornerRadius(dp(12));
        saveButton.setOnClickListener(v -> setSaving(!cam.recorder.isOn()));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        sp.topMargin = dp(10);
        c7.addView(saveButton, sp);
        saveButton.setText("Save dataset");

        MaterialButton home = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        home.setText("Home");
        home.setAllCaps(false);
        home.setTextSize(17);
        home.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(16);
        page.addView(home, hp);
        return scroll;
    }

    /** A numbered stage: header line, a grey explanation, and a white card for its content. */
    private LinearLayout stage(LinearLayout page, String number, String name, String what) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, dp(22), 0, dp(4));
        TextView num = text(13, R.color.text_main);
        num.setText(number);
        num.setTextColor(0xFFFFFFFF);
        num.setTypeface(Typeface.DEFAULT_BOLD);
        num.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(getColor(R.color.ios_blue));
        num.setBackground(g);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(dp(24), dp(24));
        np.setMarginEnd(dp(10));
        head.addView(num, np);
        TextView t = text(20, R.color.text_main);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText(name);
        head.addView(t);
        page.addView(head);
        TextView w = text(13, R.color.text_muted);
        w.setText(what);
        w.setPadding(dp(34), 0, 0, dp(8));
        page.addView(w);
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getColor(R.color.card_bg));
        card.setRadius(dp(14));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.addView(box);
        page.addView(card);
        return box;
    }

    private TextView row(LinearLayout parent, String label) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));
        TextView k = text(13, R.color.text_muted);
        k.setText(label);
        TextView v = text(16, R.color.text_main);
        v.setText("–");
        r.addView(k);
        r.addView(v);
        if (parent.getChildCount() > 0) {
            View sep = new View(this);
            sep.setBackgroundColor(getColor(R.color.separator));
            parent.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, getResources().getDimensionPixelSize(R.dimen.hairline)));
        }
        parent.addView(r);
        return v;
    }

    private TextView line(LinearLayout parent) {
        TextView t = text(14, R.color.text_main);
        t.setPadding(0, dp(8), 0, 0);
        parent.addView(t);
        return t;
    }

    private TextView text(float sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(getColor(color));
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
