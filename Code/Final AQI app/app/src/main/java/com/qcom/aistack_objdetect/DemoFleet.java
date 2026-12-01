package com.qcom.aistack_objdetect;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.BatteryManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * The Project demo: a fleet of buses driving across Hyderabad at once, all run on this QIDK.
 *
 * Each bus is a drive made by demo/make_demo_fleet.py from the full TRAQID: real photos, real sensor values and the real
 * speed read from the rear dashcam, laid out along Hyderabad's roads (TRAQID has no GPS). For every bus, like a real unit:
 *   change watch   the 4 scene numbers of the photo on screen (ChangeWatcher): a sudden change asks for a reading
 *   look rate      DynamicRate: floor (Nyquist, speed) .. ceiling (new photos, reading time), x headroom x need
 *   reading        the model on the NPU (Transformer + ML, 4 TTA views) on the raw photo pair behind the video frame
 *   map            the reading goes into one city map (AreaMap, the same filter as the server), which the buses share
 * One NPU serves all buses, one reading at a time. Everything runs on drive time: the videos are a x5 time-lapse, so
 * one second on screen is five seconds of driving, and the map's memory (time scale 335 s) fades within the demo.
 * The demo plays once and stops at the end (no loop).
 */
public class DemoFleet {

    private static final String TAG = "DemoFleet";
    private static final long TICK_MS = 250;
    public static final int[] AQI_COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};
    public static final int[] AQI_TEXT = {0xFF248A3D, 0xFF6B9A1E, 0xFFB58B00, 0xFFD97A00, 0xFFFF3B30, 0xFFA2213E};

    private static DemoFleet current;

    static { System.loadLibrary("objectdetectionYoloNas"); }    // also when the page is opened straight from adb

    /** The running demo (starts one if there is none). */
    public static synchronized DemoFleet get(Context ctx) {
        if (current == null) {
            current = new DemoFleet(ctx.getApplicationContext());
            current.start();
        }
        return current;
    }

    public static synchronized DemoFleet peek() { return current; }

    public static synchronized void stopAll() {
        if (current != null) current.stop();
        current = null;
    }

    /** A new demo from the start. */
    public static synchronized DemoFleet restart(Context ctx) {
        stopAll();
        return get(ctx);
    }

    // ---------------------------------------------------------------------------------------------

    /** One photo of a drive. */
    public static class Row {
        public long videoMs, holdMs;
        public double realS, temp, hum, pm25, pm10, aqi, kmh, routeM, lat, lon;
        public String image, season, cat, clock, createdAt, place;
        public boolean night, stop, inTest;
        public int truth;
    }

    /** One reading of a bus. */
    public static class Reading {
        public double driveS, aqi, sd, conf, truthAqi, mapAqi, mapSd;
        public int cat, truth, bus;
        public int after = -1;                // the bus's own class after its memory (jump guard)
        public int heldJump = -1;             // a big jump the bus is holding back, or -1
        public String reason;                 // null = the look rate's turn
        public String place;
        public AreaMap.Result result;
    }

    /** One second of a bus's own QIDK: what its device reports (recorded on a QIDK, replayed per bus). */
    public static class Telemetry {
        public float npuC, cpuC, gpuC, npuFps, npuBusy, camFps;
        // the look rate this second (DynamicRate): rate = floor + (ceiling - floor) x headroom x need, as y = m.v + c
        public float lookPerS, floor, need, headroom, c, m;
        public String why = "";
        public String profile = "burst";
        public boolean saver() { return profile.startsWith("power"); }
    }

    /** A line for the demo's news feed. */
    public static class News {
        public double driveS;
        public int bus;                       // 0 = the city
        public String text;
        public int color;
    }

    public class Bus {
        public int id;
        public String name, from, to, day, season, dayNight;
        public List<String> via = new ArrayList<>();
        public final List<Row> rows = new ArrayList<>();
        double[] rLat, rLon, rM;
        public long videoMs;                  // its video's length
        public File dir;

        // live
        public volatile int photo;
        public volatile double lat, lon, kmh, routeM, headingDeg;
        public volatile String place = "";
        public volatile boolean done;
        public volatile float frac;           // how far the photo on screen is through its time
        public final ArrayDeque<double[]> track = new ArrayDeque<>();     // {lat, lon}
        public final ChangeWatcher watcher = new ChangeWatcher();
        public final DynamicRate rate = new DynamicRate();
        public volatile DynamicRate.Point ratePoint;
        public volatile double[] lastProbs;
        public volatile Reading last;
        public final List<Reading> readings = Collections.synchronizedList(new ArrayList<>());
        public volatile int triggered;
        public volatile String lastTrigger = "";
        volatile boolean queued;
        volatile double lastAskDriveS = -1e9, readingDriveS = 1;
        volatile long askedAtMs;
        volatile String pendingReason;
        int sceneReads;
        public final AqiSmoother memory = new AqiSmoother();     // the bus's own jump guard
        double lastReadM = Double.NaN;
        public volatile int jumpsHeld;
        final Map<Integer, double[]> haze = new HashMap<>();
        final Map<Integer, Bitmap> thumbs = new HashMap<>();
        int thumbFor = -1;
        public volatile double mapNeed, areaConf;
        public volatile String mapWhy = "";

        public final List<Telemetry> telemetry = new ArrayList<>();
        int nextRead;
        private final List<double[]> outbox = new ArrayList<>();       // readings not sent to the server yet
        public final ArrayDeque<Reading> sent = new ArrayDeque<>();      // the last readings sent, for the screen

        /** This bus's device at this drive second (null without telemetry). */
        public Telemetry telemetryNow(double driveS) {
            if (telemetry.isEmpty()) return null;
            return telemetry.get((int) Math.max(0, Math.min(telemetry.size() - 1, driveS)));
        }

        /** The readings waiting for the server, emptied. */
        public List<double[]> takeOutbox() {
            synchronized (outbox) { List<double[]> out = new ArrayList<>(outbox); outbox.clear(); return out; }
        }

        public Row row() { return rows.get(Math.min(photo, rows.size() - 1)); }
        public Bitmap thumb(int i) { synchronized (thumbs) { return thumbs.get(i); } }
        public File front(String image) { return new File(photos, "front/" + image + ".png"); }
        public File rear(String image) { return new File(photos, "rear/" + image + ".png"); }
        public File frontVideo() { return new File(dir, "front.mp4"); }
        public File rearVideo() { return new File(dir, "rear.mp4"); }
        public int categoryNow() { Reading r = last; return r == null ? -1 : r.cat; }

        /** The point `m` metres along the route. */
        public double[] at(double m) {
            m = Math.max(0, Math.min(rM[rM.length - 1], m));
            int lo = 0, hi = rM.length - 1;
            while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (rM[mid] <= m) lo = mid; else hi = mid; }
            double f = rM[hi] == rM[lo] ? 0 : (m - rM[lo]) / (rM[hi] - rM[lo]);
            return new double[]{rLat[lo] + f * (rLat[hi] - rLat[lo]), rLon[lo] + f * (rLon[hi] - rLon[lo])};
        }
    }

    // ---------------------------------------------------------------------------------------------

    private final Context ctx;
    public final File root, photos;
    public final List<Bus> buses = new ArrayList<>();
    public final AreaMap map = new AreaMap();
    public double lapse = 5, memoryLat, memoryLon;
    public String memorySpot = "";
    public long totalMs;
    public String problem;                    // why the demo cannot run, or null

    private long startUp;
    private volatile boolean running;
    public volatile boolean finished, ready;
    public volatile String status = "Loading the fleet…";
    private Thread tickThread, npuThread;
    public volatile FleetLink link;
    private ExecutorService loader;
    private final LinkedBlockingQueue<Bus> queue = new LinkedBlockingQueue<>();
    private QNNHelper helper;
    private final DriveSensors sensors;

    // the device (shared by all buses)
    public volatile float npuC, cpuC, gpuC;
    public volatile int batteryPct = -1, thermal;
    public volatile boolean charging = true;
    public volatile double watts, npuBusyPct, msPerReading, readingsPerS;
    public volatile String powerMode = "power_saver";
    private volatile String wantMode = "power_saver";
    private long calmSinceMs;
    private final ArrayDeque<long[]> npuSamples = new ArrayDeque<>();      // {wall ms, execNs}
    private final ArrayDeque<Long> doneTimes = new ArrayDeque<>();
    public volatile int readingsTotal, triggeredTotal, held, events, jumpsHeld;

    /** One bus's part in the first minute at the memory spot. */
    public static class Part { public int bus; public double atS; public boolean surprise; }
    public final List<Part> scene = new ArrayList<>();
    /** Drive time when the spot's surprise was held / confirmed (-1 = not yet), and by which bus. */
    public volatile double spotHeldS = -1, spotConfirmedS = -1, sceneSurpriseS = -1;
    public volatile int spotHeldBus, spotConfirmedBus;
    /** The surprise bus's last reading at the spot: how far from what the map expected (in sd), its class, the class before. */
    public volatile double spotCheckSd = Double.NaN;
    public volatile int spotCheckBus, spotCheckClass = -1, spotCheckBefore = -1, spotCheckReads;

    // the memory scene
    public final List<Reading> memoryReadings = Collections.synchronizedList(new ArrayList<>());
    public final List<double[]> memorySeries = Collections.synchronizedList(new ArrayList<>());   // {driveS, aqi, sd}
    public final List<Integer> memoryBusOf = Collections.synchronizedList(new ArrayList<>());
    public final List<News> news = Collections.synchronizedList(new ArrayList<>());

    private DemoFleet(Context ctx) {
        this.ctx = ctx;
        File ext = ctx.getExternalFilesDir(null);
        root = new File(ext, "demo");
        photos = new File(root, "photos");
        sensors = new DriveSensors(ctx);
    }

    // ---------------------------------------------------------------------------------------------
    // Time
    // ---------------------------------------------------------------------------------------------

    /** Position in the videos (ms), the same for every bus; stops at the end. */
    public long videoMs() {
        if (startUp == 0) return 0;
        return Math.min(totalMs, SystemClock.uptimeMillis() - startUp);
    }

    /** Drive time (s): video time x the time-lapse. */
    public double driveS() { return videoMs() / 1000.0 * lapse; }
    public long driveMs() { return (long) (videoMs() * lapse); }

    // ---------------------------------------------------------------------------------------------
    // Start / stop
    // ---------------------------------------------------------------------------------------------

    private void start() {
        running = true;
        loader = Executors.newFixedThreadPool(2);
        new Thread(() -> {
            try {
                load();
            } catch (Exception e) {
                Log.e(TAG, "load failed", e);
                problem = "Could not load the demo fleet from " + root.getAbsolutePath() + ": " + e.getMessage()
                        + "\nMake it with demo/make_demo_fleet.py and push it there.";
                status = problem;
                return;
            }
            status = "Loading the model on the NPU…";
            helper = new QNNHelper((android.app.Application) ctx);
            if (!helper.loadingMODELS("libQnnHtp.so", QNNHelper.TRANSFORMER_ML, "power_saver")) {
                problem = "Could not load the model on the NPU.";
                status = problem;
                helper = null;
                return;
            }
            helper.setTta(true);
            HomeScreenActivity.npuModelChangedElsewhere = true;
            // first photos ready before the clock starts
            for (Bus b : buses) { loadPhoto(b, 0); loadPhoto(b, 1); }
            if (!running) return;
            startUp = SystemClock.uptimeMillis();
            ready = true;
            status = "Running";
            npuThread = new Thread(this::npuLoop, "demo-npu");
            npuThread.start();
            tickThread = new Thread(this::tickLoop, "demo-tick");
            tickThread.start();
        }, "demo-start").start();
    }

    public void stop() {
        running = false;
        if (link != null) link.stop();
        if (tickThread != null) tickThread.interrupt();
        if (npuThread != null) npuThread.interrupt();
        if (loader != null) loader.shutdownNow();
        new Thread(() -> {
            try { if (npuThread != null) npuThread.join(3000); } catch (InterruptedException ignored) { }
            if (helper != null) helper.unloadQNN();
            helper = null;
        }, "demo-stop").start();
    }

    private void load() throws Exception {
        JSONObject f = new JSONObject(read(new File(root, "fleet.json")));
        lapse = f.getDouble("lapse");
        memorySpot = f.optString("memory_spot", "");
        JSONArray ml = f.optJSONArray("memory_latlon");
        if (ml != null) { memoryLat = ml.getDouble(0); memoryLon = ml.getDouble(1); }
        JSONArray mb = f.optJSONArray("memory_buses");
        if (mb != null) for (int i = 0; i < mb.length(); i++) memoryBusOf.add(mb.getInt(i));
        JSONArray sc = f.optJSONArray("scene");
        if (sc != null) for (int i = 0; i < sc.length(); i++) {
            Part p = new Part();
            p.bus = sc.getJSONObject(i).getInt("bus");
            p.atS = sc.getJSONObject(i).getDouble("at_s");
            p.surprise = "surprise".equals(sc.getJSONObject(i).optString("role"));
            scene.add(p);
        }
        JSONArray arr = f.getJSONArray("buses");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Bus b = new Bus();
            b.id = o.getInt("id");
            b.name = o.getString("name");
            b.from = o.getString("from");
            b.to = o.getString("to");
            JSONArray via = o.optJSONArray("via");
            if (via != null) for (int k = 0; k < via.length(); k++) b.via.add(via.getString(k));
            b.day = o.optString("drive_day");
            b.season = o.optString("season");
            b.dayNight = o.optString("day_or_night");
            b.dir = new File(root, String.format(Locale.US, "bus_%02d", b.id));
            readDrive(b, new File(b.dir, "drive.csv"));
            readRoute(b, new File(b.dir, "route.csv"));
            readTelemetry(b, new File(b.dir, "telemetry.csv"));
            Row last = b.rows.get(b.rows.size() - 1);
            b.videoMs = last.videoMs + last.holdMs;
            totalMs = Math.max(totalMs, b.videoMs);
            Row r0 = b.rows.get(0);
            b.lat = r0.lat; b.lon = r0.lon; b.kmh = r0.kmh; b.place = r0.place; b.routeM = r0.routeM;
            buses.add(b);
        }
    }

    private static String read(File f) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private static void readDrive(Bus b, File f) throws Exception {
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            List<String> h = new ArrayList<>();
            for (String s : br.readLine().split(",")) h.add(s.trim());
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] c = line.split(",", -1);
                Row r = new Row();
                r.videoMs = Long.parseLong(c[h.indexOf("video_ms")]);
                r.holdMs = Long.parseLong(c[h.indexOf("hold_ms")]);
                r.realS = Double.parseDouble(c[h.indexOf("real_s")]);
                r.createdAt = c[h.indexOf("created_at")];
                r.image = c[h.indexOf("image")];
                r.temp = Double.parseDouble(c[h.indexOf("temperature")]);
                r.hum = Double.parseDouble(c[h.indexOf("humidity")]);
                r.season = c[h.indexOf("season")];
                r.night = c[h.indexOf("day_or_night")].trim().equalsIgnoreCase("Night");
                r.pm25 = Double.parseDouble(c[h.indexOf("pm25")]);
                r.pm10 = Double.parseDouble(c[h.indexOf("pm10")]);
                r.aqi = Double.parseDouble(c[h.indexOf("aqi")]);
                r.cat = c[h.indexOf("aqi_cat")];
                r.truth = DriveSources.classOf(r.cat);
                r.inTest = c[h.indexOf("in_test")].trim().equals("1");
                r.clock = c[h.indexOf("dashcam_time")];
                r.kmh = Double.parseDouble(c[h.indexOf("speed_kmh")]);
                r.stop = c[h.indexOf("stop")].trim().equals("1");
                r.routeM = Double.parseDouble(c[h.indexOf("route_m")]);
                r.lat = Double.parseDouble(c[h.indexOf("lat")]);
                r.lon = Double.parseDouble(c[h.indexOf("lon")]);
                r.place = c[h.indexOf("place")];
                b.rows.add(r);
            }
        }
    }

    private static void readTelemetry(Bus b, File f) {
        if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            List<String> h = Arrays.asList(br.readLine().split(","));
            String line;
            while ((line = br.readLine()) != null) {
                String[] c = csvFields(line);
                Telemetry t = new Telemetry();
                t.npuC = Float.parseFloat(c[h.indexOf("npu_c")]);
                t.cpuC = Float.parseFloat(c[h.indexOf("cpu_c")]);
                t.gpuC = Float.parseFloat(c[h.indexOf("gpu_c")]);
                t.profile = c[h.indexOf("profile")];
                t.npuFps = Float.parseFloat(c[h.indexOf("npu_fps")]);
                t.npuBusy = Float.parseFloat(c[h.indexOf("npu_busy")]);
                t.camFps = Float.parseFloat(c[h.indexOf("cam_fps")]);
                if (h.contains("look_per_s")) {
                    t.lookPerS = Float.parseFloat(c[h.indexOf("look_per_s")]);
                    t.floor = Float.parseFloat(c[h.indexOf("floor")]);
                    t.need = Float.parseFloat(c[h.indexOf("need")]);
                    t.headroom = Float.parseFloat(c[h.indexOf("headroom")]);
                    t.c = Float.parseFloat(c[h.indexOf("c")]);
                    t.m = Float.parseFloat(c[h.indexOf("m")]);
                    t.why = c[h.indexOf("why")];
                }
                b.telemetry.add(t);
            }
        } catch (Exception e) {
            Log.w(TAG, "telemetry " + f, e);
        }
    }

    private static String[] csvFields(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') { field.append('"'); i++; }
                else quoted = !quoted;
            } else if (ch == ',' && !quoted) { fields.add(field.toString()); field.setLength(0); }
            else field.append(ch);
        }
        fields.add(field.toString());
        return fields.toArray(new String[0]);
    }

    private static void readRoute(Bus b, File f) throws Exception {
        List<double[]> pts = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            br.readLine();
            String line;
            while ((line = br.readLine()) != null) {
                String[] c = line.split(",");
                if (c.length >= 3) pts.add(new double[]{Double.parseDouble(c[0]), Double.parseDouble(c[1]), Double.parseDouble(c[2])});
            }
        }
        b.rLat = new double[pts.size()]; b.rLon = new double[pts.size()]; b.rM = new double[pts.size()];
        for (int i = 0; i < pts.size(); i++) { b.rLat[i] = pts.get(i)[0]; b.rLon[i] = pts.get(i)[1]; b.rM[i] = pts.get(i)[2]; }
    }

    // ---------------------------------------------------------------------------------------------
    // Photos: a small picture for the screen and the 4 scene numbers for the change watch
    // ---------------------------------------------------------------------------------------------

    private void loadPhoto(Bus b, int i) {
        if (i >= b.rows.size()) return;
        synchronized (b.thumbs) { if (b.thumbs.containsKey(i)) return; }
        String image = b.rows.get(i).image;
        Bitmap full = BitmapFactory.decodeFile(b.front(image).getAbsolutePath());
        if (full == null) return;
        double[] h = null;
        try {
            Mat m = new Mat();
            Utils.bitmapToMat(full, m);
            h = HazeFeatures.of(m);
            m.release();
        } catch (Exception e) { Log.w(TAG, "haze failed", e); }
        Bitmap small = Bitmap.createScaledBitmap(full, full.getWidth() / 2, full.getHeight() / 2, true);
        full.recycle();
        synchronized (b.thumbs) {
            b.thumbs.put(i, small);
            if (h != null) b.haze.put(i, h);
            // keep the last 5 photos and the next one
            List<Integer> old = new ArrayList<>();
            for (Integer k : b.thumbs.keySet()) if (k < i - 5 || k > i + 1) old.add(k);
            for (Integer k : old) { b.thumbs.remove(k); b.haze.remove(k); }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Tick: 4 times a second, move every bus and decide its readings
    // ---------------------------------------------------------------------------------------------

    private void tickLoop() {
        long lastSecond = 0;
        while (running) {
            long t0 = SystemClock.uptimeMillis();
            try {
                long v = videoMs();
                double driveS = v / 1000.0 * lapse;
                boolean second = t0 - lastSecond >= 1000;
                if (second) { lastSecond = t0; readDevice(); }
                for (Bus b : buses) step(b, v, driveS, second);
                recordMemory(driveS);
                if (v >= totalMs && !finished) {
                    finished = true;
                    status = "Finished";
                    news(driveS, 0, String.format(Locale.US, "All buses reached the end of their drive: %,d readings, %,d areas read", readingsTotal, map.cellsRead()), 0xFF007AFF);
                }
            } catch (Exception e) {
                Log.e(TAG, "tick failed", e);
            }
            try { Thread.sleep(Math.max(20, TICK_MS - (SystemClock.uptimeMillis() - t0))); } catch (InterruptedException e) { return; }
        }
    }

    private void step(Bus b, long v, double driveS, boolean second) {
        if (b.done) return;
        if (v >= b.videoMs) { b.done = true; b.kmh = 0; return; }
        // where the video is: the photo on screen and how far through it
        int i = b.photo;
        while (i + 1 < b.rows.size() && b.rows.get(i + 1).videoMs <= v) i++;
        Row r = b.rows.get(i);
        float frac = (float) Math.max(0, Math.min(1, (v - r.videoMs) / (double) Math.max(1, r.holdMs)));
        double next = i + 1 < b.rows.size() ? b.rows.get(i + 1).routeM : r.routeM + (r.stop ? 0 : r.kmh / 3.6 * r.realS);
        double m = r.routeM + frac * (next - r.routeM);
        double[] ll = b.at(m);
        double[] ahead = b.at(m + 25);
        b.headingDeg = Math.toDegrees(Math.atan2((ahead[1] - ll[1]) * Math.cos(Math.toRadians(ll[0])), ahead[0] - ll[0]));
        b.lat = ll[0]; b.lon = ll[1]; b.routeM = m; b.frac = frac;
        b.kmh = r.stop ? 0 : r.kmh;
        b.place = r.place;
        synchronized (b.track) {
            double[] last = b.track.peekLast();
            if (last == null || Math.abs(last[0] - ll[0]) + Math.abs(last[1] - ll[1]) > 0.0002) {
                b.track.addLast(ll);
                while (b.track.size() > 400) b.track.removeFirst();
            }
        }
        if (i != b.photo || b.thumbFor != i) {
            b.photo = i;
            b.thumbFor = i;
            final int k = i;
            loader.execute(() -> { loadPhoto(b, k); loadPhoto(b, k + 1); });
        }
        long driveMs = (long) (driveS * 1000);

        // The staged first minute at the memory spot: the scene's buses read the spot a few times as they pass it
        // (it is a junction: a bus slows and stops there). Their other readings wait until they have left it, so
        // the story is not muddled: the first buses make the map sure, then the surprise is held, then confirmed.
        Part part = partOf(b.id);
        double toSpot = metres(b.lat, b.lon, memoryLat, memoryLon);
        boolean atSpot = part != null && toSpot < 90 && sameCell(b.lat, b.lon, memoryLat, memoryLon);   // inside the spot's own area
        // ...and within 300 m of it (the reach of one reading) they take no other reading during the first minute
        boolean quiet = part != null && toSpot < 300 && v < DemoTimeline.END_S * 1000;
        if (atSpot && !finished) {
            double gapS = driveS - b.lastAskDriveS;
            double vs = v / 1000.0, surpriseAt = 1e9;
            for (Part q : scene) if (q.surprise) surpriseAt = q.atS;
            if (!part.surprise && vs >= part.atS - 1.5 && vs < surpriseAt - 1 && b.sceneReads < 3 && gapS >= lapse * 1.0) {
                b.sceneReads++;
                ask(b, driveS, "at " + memorySpot);
            } else if (part.surprise && vs >= part.atS - 0.5 && spotConfirmedS < 0 && b.sceneReads < 3 && gapS >= lapse * 1.5) {
                if (sceneSurpriseS < 0) sceneSurpriseS = driveS;
                b.sceneReads++;
                ask(b, driveS, "at " + memorySpot);
            }
        }

        // change watch: the scene numbers of the photo on screen
        double[] h;
        synchronized (b.thumbs) { h = b.haze.get(i); }
        if (h != null) {
            long lastMs = (long) (Math.max(b.lastAskDriveS, -1e6) * 1000);
            String why = b.watcher.add(h, driveMs, lastMs);
            if (why != null && !quiet) ask(b, driveS, why);
        }

        // look rate, once a second
        if (second) {
            DynamicRate.Inputs in = new DynamicRate.Inputs();
            in.speedKmh = b.kmh;
            in.cameraFps = 1 / Math.max(1, r.realS);                 // a new photo every ~5 s
            in.readingS = b.readingDriveS;
            in.npuC = npuC; in.cpuC = cpuC; in.charging = charging; in.batteryPct = batteryPct;
            ChangeWatcher.Point cp = b.watcher.last();
            in.changeScore = cp == null ? 0 : cp.score;
            double[] p = b.lastProbs;
            in.confidence = p == null ? -1 : max(p);
            mapNeed(b, driveS);
            in.mapNeed = b.mapNeed;
            in.areaConf = b.areaConf;
            in.mapWhy = b.mapWhy;
            List<Double> stale = new ArrayList<>();
            for (AreaMap.Cell c : map.near(b.lat, b.lon, 300)) if (c.n >= 10) stale.add(c.staleS());
            if (stale.size() >= 5) { Collections.sort(stale); in.localStaleS = stale.get(stale.size() / 2); }
            b.ratePoint = b.rate.update(in, driveMs);
        }
        DynamicRate.Point rp = b.ratePoint;
        if (rp != null && !quiet && driveS - b.lastAskDriveS >= 1 / Math.max(0.01, rp.rate)) ask(b, driveS, null);
    }

    /** What a reading is worth to the map here and 100-300 m ahead on the route (as on the Live pipeline page). */
    private void mapNeed(Bus b, double nowS) {
        double sum = 0, worst = -1, confHere = 0;
        String why = "";
        int steps = b.kmh >= 3 ? 3 : 0;
        for (int s = 0; s <= steps; s++) {
            double[] ll = b.at(b.routeM + 100 * s);
            AreaMap.Cell c = map.copyAt(ll[0], ll[1]);
            double conf = 0, aqi = Double.NaN, age = Double.NaN;
            if (c != null && c.known) { conf = c.confAt(nowS); aqi = c.aqi(); age = nowS - c.t; }
            if (s == 0) confHere = conf;
            double importance = Double.isNaN(aqi) ? 1 : Math.max(0.6, Math.min(1.5, aqi / 150));
            double v = Math.min(1, (1 - conf) * importance);
            sum += v;
            if (v > worst) {
                worst = v;
                String where = s == 0 ? "this area" : "the area " + (100 * s) + " m ahead";
                why = Double.isNaN(aqi) ? where + " has never been read"
                        : importance > 1.2 ? String.format(Locale.US, "%s is %s and %.0f%% sure", where, AqiSmoother.NAMES[AreaMap.category(aqi)], 100 * conf)
                        : String.format(Locale.US, "%s is %.0f%% sure, last read %s ago", where, 100 * conf, span(age));
            }
        }
        b.mapNeed = sum / (steps + 1);
        b.areaConf = confHere;
        b.mapWhy = why;
    }

    static boolean sameCell(double lat1, double lon1, double lat2, double lon2) {
        double[] a = AreaMap.toXy(lat1, lon1), c = AreaMap.toXy(lat2, lon2);
        return Math.floor(a[0] / AreaMap.CELL_M) == Math.floor(c[0] / AreaMap.CELL_M) && Math.floor(a[1] / AreaMap.CELL_M) == Math.floor(c[1] / AreaMap.CELL_M);
    }

    public Part partOf(int bus) {
        for (Part p : scene) if (p.bus == bus) return p;
        return null;
    }

    private void ask(Bus b, double driveS, String reason) {
        if (b.queued || finished) return;
        b.queued = true;
        b.pendingReason = reason;
        b.lastAskDriveS = driveS;
        b.askedAtMs = SystemClock.uptimeMillis();
        queue.offer(b);
    }

    // ---------------------------------------------------------------------------------------------
    // NPU: one reading at a time, for whichever bus asked first
    // ---------------------------------------------------------------------------------------------

    private void npuLoop() {
        while (running) {
            Bus b;
            try { b = queue.poll(200, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { return; }
            applyMode();
            if (b == null) continue;
            try {
                reading(b);
            } catch (Exception e) {
                Log.e(TAG, "reading failed", e);
            } finally {
                b.queued = false;
            }
        }
    }

    /** Burst while readings are waiting, back to power saver once the queue has been short for 10 s. */
    private void applyMode() {
        long now = SystemClock.uptimeMillis();
        int waiting = queue.size();
        if (waiting >= 4) { wantMode = "burst"; calmSinceMs = 0; }
        else if (waiting <= 1) { if (calmSinceMs == 0) calmSinceMs = now; if (now - calmSinceMs > 10_000) wantMode = "power_saver"; }
        if (helper != null && !wantMode.equals(powerMode) && helper.setPerfProfile(wantMode)) powerMode = wantMode;
    }

    private void reading(Bus b) {
        if (helper == null) return;
        int i = b.photo;
        Row r = b.rows.get(i);
        double lat = b.lat, lon = b.lon;
        long t0 = SystemClock.uptimeMillis(), d0 = System.nanoTime();
        Bitmap fb = BitmapFactory.decodeFile(b.front(r.image).getAbsolutePath());
        Bitmap rb = BitmapFactory.decodeFile(b.rear(r.image).getAbsolutePath());
        if (fb == null || rb == null) return;
        Mat front = new Mat(), rear = new Mat();
        Utils.bitmapToMat(fb, front);
        Utils.bitmapToMat(rb, rear);
        fb.recycle(); rb.recycle();
        float[] logits;
        QNNHelper.Timing timing = new QNNHelper.Timing();
        long i0 = System.nanoTime();
        try {
            logits = helper.inferAQITimed(QNNHelper.MAIN, front, rear, DriveSources.weather(r.temp, r.hum, r.season, r.night), timing);
        } finally {
            front.release(); rear.release();
        }
        if (logits == null || logits.length != 6) return;
        double[] p = softmax(logits);
        QidkStats.FLEET.reading(i0 - d0, System.nanoTime() - i0, timing, p);
        QidkStats.FLEET.saver("power_saver".equals(powerMode));
        QidkStats.FLEET.mode("Transformer + ML  ·  NPU  ·  " + buses.size() + " buses");
        record(b, p, driveS(), lat, lon, r, b.pendingReason, t0, SystemClock.uptimeMillis());
    }

    /** One reading of a bus from the NPU: into the map, the bus's memory, the feed. */
    private void record(Bus b, double[] p, double driveS, double lat, double lon, Row r, String reason, long t0, long done) {
        double[] v = AreaMap.valueOf(p);
        // the surprise check at the memory spot, for the screen: how far this reading is from what the map expected,
        // in units of their combined uncertainty (AreaMap holds it back beyond SURPRISE_SD)
        AreaMap.Cell before = map.copyAt(lat, lon);
        double far = Double.NaN;
        if (before != null && before.known) {
            double R = (v[1] / v[0]) * (v[1] / v[0]);
            far = Math.abs(Math.log(v[0]) - before.m) / Math.sqrt(before.varAt(driveS) + R);
        }
        int beforeCat = before != null && before.known ? AreaMap.category(before.aqi()) : -1;
        AreaMap.Result res = map.add(driveS, lat, lon, v[0], v[1]);
        AreaMap.Cell c = map.copyAt(lat, lon);

        Reading rd = new Reading();
        rd.driveS = driveS;
        rd.bus = b.id;
        rd.aqi = v[0]; rd.sd = v[1];
        rd.cat = argmax(p);
        rd.conf = max(p);
        rd.truth = r.truth;
        rd.truthAqi = r.aqi;
        rd.reason = reason;
        rd.place = r.place;
        rd.result = res;
        if (c != null && c.known) { rd.mapAqi = c.aqi(); rd.mapSd = c.sdAt(driveS); }
        // the bus's own memory: a jump of 2+ classes waits for its next reading to agree
        double moved = Double.isNaN(b.lastReadM) ? 0 : Math.abs(b.routeM - b.lastReadM);
        b.lastReadM = b.routeM;
        int wasHeld = b.memory.held();
        b.memory.update(p, (long) (driveS * 1000), moved);
        rd.after = b.memory.best();
        rd.heldJump = b.memory.held();
        if (rd.heldJump >= 0 && wasHeld < 0) {
            b.jumpsHeld++; jumpsHeld++;
            news(driveS, b.id, String.format(Locale.US, "%s's own memory: %s right after %s is a jump of 2+ classes, so the bus keeps showing %s until its next reading agrees",
                    b.name, AqiSmoother.NAMES[rd.cat], AqiSmoother.NAMES[rd.after], AqiSmoother.NAMES[rd.after]), 0xFFAF52DE);
        } else if (wasHeld >= 0 && rd.heldJump < 0 && rd.after == rd.cat && Math.abs(rd.cat - wasHeld) < 2) {
            news(driveS, b.id, String.format(Locale.US, "%s's next reading agreed: it now shows %s", b.name, AqiSmoother.NAMES[rd.after]), 0xFFAF52DE);
        } else if (wasHeld >= 0 && rd.heldJump < 0) {
            news(driveS, b.id, String.format(Locale.US, "%s's next reading said %s again: the %s was a one-off (glare), never shown",
                    b.name, AqiSmoother.NAMES[rd.after], AqiSmoother.NAMES[wasHeld]), 0xFFAF52DE);
        }
        b.lastProbs = p;
        b.last = rd;
        b.readings.add(rd);
        // the last number is when it was taken, so the server can stamp it with its own time, not the time it arrived
        synchronized (b.outbox) { b.outbox.add(new double[]{v[0], v[1], lat, lon, rd.conf, SystemClock.elapsedRealtime()}); }
        synchronized (b.sent) { b.sent.addFirst(rd); while (b.sent.size() > 6) b.sent.removeLast(); }
        b.watcher.addReading((long) (driveS * 1000), rd.reason, 0);
        if (rd.reason != null && !rd.reason.startsWith("at ")) { b.triggered++; triggeredTotal++; b.lastTrigger = rd.reason; }
        double took = (done - b.askedAtMs) / 1000.0 * lapse;           // asked to answered, in drive time
        b.readingDriveS = 0.8 * b.readingDriveS + 0.2 * Math.max(0.05, took);
        msPerReading = msPerReading == 0 ? done - t0 : 0.9 * msPerReading + 0.1 * (done - t0);
        readingsTotal++;
        synchronized (doneTimes) {
            doneTimes.addLast(done);
            while (!doneTimes.isEmpty() && done - doneTimes.peekFirst() > 5000) doneTimes.removeFirst();
        }

        String name = AqiSmoother.NAMES[rd.cat];
        if (res == AreaMap.Result.HELD) {
            held++;
            news(driveS, b.id, String.format(Locale.US, "%s read %s near %s: a surprise for that area, held until a second reading agrees", b.name, name, r.place), 0xFFFF9500);
        } else if (res == AreaMap.Result.EVENT) {
            events++;
            news(driveS, b.id, String.format(Locale.US, "%s confirmed a sudden change near %s: the area jumped to %s", b.name, r.place, AqiSmoother.NAMES[AreaMap.category(rd.mapAqi)]), 0xFFFF3B30);
        } else if (rd.reason != null && !rd.reason.startsWith("at ")) {
            news(driveS, b.id, String.format(Locale.US, "%s: the scene changed (%s), extra reading: %s", b.name, rd.reason, name), 0xFF30B0C7);
        }
        AreaMap.Cell spot = map.copyAt(memoryLat, memoryLon);
        if (spot != null && c != null && spot.ix == c.ix && spot.iy == c.iy) {          // a reading in the memory spot's area
            memoryReadings.add(rd);
            if (rd.reason != null && partOf(b.id) != null && partOf(b.id).surprise) {
                spotCheckSd = far; spotCheckBus = b.id; spotCheckClass = rd.cat; spotCheckBefore = beforeCat; spotCheckReads++;
            }
            if (res == AreaMap.Result.HELD && spotHeldS < 0) { spotHeldS = driveS; spotHeldBus = b.id; }
            if (res == AreaMap.Result.EVENT && spotConfirmedS < 0) { spotConfirmedS = driveS; spotConfirmedBus = b.id; }
            if (res == AreaMap.Result.OK) news(driveS, b.id, String.format(Locale.US, "%s read %s (%.0f%% sure) at %s: the map there is now %s from %d reading%s",
                    b.name, name, 100 * rd.conf, memorySpot, c == null ? "–" : mapClass(c, driveS), c == null ? 0 : c.n, c != null && c.n == 1 ? "" : "s"), 0xFF5856D6);
        }
    }

    private void recordMemory(double driveS) {
        AreaMap.Cell c = map.copyAt(memoryLat, memoryLon);
        if (c == null || !c.known) return;
        synchronized (memorySeries) {
            double[] last = memorySeries.isEmpty() ? null : memorySeries.get(memorySeries.size() - 1);
            if (last == null || driveS - last[0] >= 2) memorySeries.add(new double[]{driveS, c.aqi(), c.sdAt(driveS), c.n});
        }
    }

    private void news(double driveS, int bus, String text, int color) {
        News n = new News();
        n.driveS = driveS; n.bus = bus; n.text = text; n.color = color;
        synchronized (news) {
            news.add(n);
            while (news.size() > 60) news.remove(0);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The device
    // ---------------------------------------------------------------------------------------------

    private void readDevice() {
        AutoController.Inputs in = new AutoController.Inputs();
        sensors.read(in);
        npuC = in.npuC; cpuC = in.cpuC; batteryPct = in.batteryPct; charging = in.charging; thermal = in.thermalStatus;
        gpuC = DriveSensors.gpuTemp();
        try {
            BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
            long microAmps = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            Intent st = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int mv = st != null ? st.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) : 0;
            watts = microAmps == Long.MIN_VALUE || mv <= 0 ? 0 : Math.abs(microAmps) / 1e6 * mv / 1e3;
        } catch (Exception ignored) { }
        long now = SystemClock.uptimeMillis();
        if (helper != null) {
            npuSamples.addLast(new long[]{now, helper.execNs(QNNHelper.MAIN)});
            while (npuSamples.size() > 2 && now - npuSamples.peekFirst()[0] > 5000) npuSamples.removeFirst();
            long[] a = npuSamples.peekFirst(), z = npuSamples.peekLast();
            npuBusyPct = npuSamples.size() < 2 ? 0 : Math.min(100, 100.0 * (z[1] - a[1]) / 1e6 / Math.max(1, z[0] - a[0]));
        }
        synchronized (doneTimes) {
            while (!doneTimes.isEmpty() && now - doneTimes.peekFirst() > 5000) doneTimes.removeFirst();
            readingsPerS = doneTimes.size() / Math.min(5.0, Math.max(1, (now - startUp) / 1000.0));
        }
    }

    public int waiting() { return queue.size(); }

    // ---------------------------------------------------------------------------------------------

    public static double metres(double lat1, double lon1, double lat2, double lon2) {
        double k = Math.cos(Math.toRadians(lat1));
        return Math.hypot((lat2 - lat1) * 111_320, (lon2 - lon1) * 111_320 * k);
    }

    static double max(double[] a) { double m = 0; for (double v : a) m = Math.max(m, v); return m; }

    static int argmax(double[] a) { int k = 0; for (int i = 1; i < a.length; i++) if (a[i] > a[k]) k = i; return k; }

    static double[] softmax(float[] z) {
        double mx = Double.NEGATIVE_INFINITY, tot = 0;
        for (float v : z) mx = Math.max(mx, v);
        double[] e = new double[z.length];
        for (int i = 0; i < z.length; i++) { e[i] = Math.exp(z[i] - mx); tot += e[i]; }
        for (int i = 0; i < z.length; i++) e[i] /= tot;
        return e;
    }

    /** What the map says about an area, in classes: "Poor · 82% sure". */
    public static String mapClass(AreaMap.Cell c, double now) {
        return String.format(Locale.US, "%s · %.0f%% sure", AqiSmoother.NAMES[AreaMap.category(c.aqi())], 100 * c.confAt(now));
    }

    public static String span(double s) {
        return s < 90 ? String.format(Locale.US, "%.0f s", s) : s < 5400 ? String.format(Locale.US, "%.0f min", s / 60) : String.format(Locale.US, "%.1f h", s / 3600);
    }

    /** m:ss */
    public static String clock(double s) {
        int t = (int) Math.max(0, s);
        return String.format(Locale.US, "%d:%02d", t / 60, t % 60);
    }
}
