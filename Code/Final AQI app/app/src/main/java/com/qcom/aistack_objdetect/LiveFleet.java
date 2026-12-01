package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The City demo, evaluated for real: 15 buses, each playing its own front + rear footage of our 19 Nov evening drive,
 * all read by this QIDK's NPU (Transformer + ML, 4 TTA views), the same way the Drive page reads its dashcam.
 *
 *   look rate   each bus's own f(v) = m·v + c (DynamicRate), decided once a second and held for that second; the bus
 *               takes f(v) rounded up looks in that second (0.6 -> 1), spread evenly. One NPU serves every bus, the bus
 *               whose next look is due first goes first; looks not taken by the end of the second are dropped
 *   reading     the frames at that moment + the weather of that second -> 6 probabilities. The frames come from the
 *               whole drive's full-size video (files/recorded/evening, the one Drive reads) at the bus's own place in
 *               it ("offset_s"); the bus's small clip is only what the page plays
 *   jump guard  each bus's AqiSmoother: a change of 2+ classes waits for the next reading to agree
 *   truth       the Air Node's measured class of that second (bus_NN/plan.csv, made by tools/make_live_run.py)
 *   map         every reading goes into one shared AreaMap (for the look rate) and to the laptop server (FleetLink)
 *
 * Data in files/demo/: fleet.json and bus_NN/{front.mp4, rear.mp4, plan.csv}. The run plays once (run_s seconds).
 */
final class LiveFleet {

    private static final String TAG = "LiveFleet";
    static final float LIMIT_MIN = 50;
    private static final float AUTO_BACK = 0.95f;

    private static LiveFleet current;

    static { System.loadLibrary("objectdetectionYoloNas"); }

    /** The running fleet (starts one if there is none). */
    static synchronized LiveFleet get(Context ctx) {
        if (current == null) { current = new LiveFleet(ctx.getApplicationContext()); current.start(); }
        return current;
    }

    static synchronized LiveFleet restart(Context ctx) {
        stopAll();
        return get(ctx);
    }

    static synchronized void stopAll() {
        if (current != null) current.stop();
        current = null;
    }

    /** One bus: its footage, what the Air Node measured, and what its unit has read so far. */
    static final class Bus {
        int id;
        String name;
        File dir;
        int offsetS = -1;                                     // where its footage starts in the whole drive, -1 = unknown
        // one entry per second of its footage
        int n;
        int[] truth, pred;
        double[] lat, lon, temp, hum, speed;
        String[] season, place;
        boolean[] night;

        // now (written by the NPU thread, read by the page and the link)
        volatile double latNow, lonNow, kmh;
        volatile String placeNow = "";
        final DynamicRate rate = new DynamicRate();
        volatile DynamicRate.Point ratePoint;
        volatile double requestedHz = 1, rateSpeed;
        volatile int looksThisSecond = 1;              // f(v) rounded up: the looks this bus takes in this second
        volatile int shown = -1, held = -1;
        volatile double shownConf, lastConf = -1;
        volatile int reads, right, near, readings, heldCount;
        final List<int[]> steps = new ArrayList<>();          // the jump guard: {said, shown, held, confirmed}
        private final List<Long> readTimes = new ArrayList<>();
        private final List<double[]> outbox = new ArrayList<>();

        private final AqiSmoother memory = new AqiSmoother();
        private int memorySecond = -1;
        private long nextDueMs, secondStartMs, lastReadMs;
        private int looksDone;
        private MediaMetadataRetriever front, rear;

        File frontVideo() { return new File(dir, "front.mp4"); }
        File rearVideo() { return new File(dir, "rear.mp4"); }

        /** Readings in the last second. */
        synchronized int perSecond() { return (int) Math.round(perSecond(1000)); }

        /** Readings per second over the last windowMs (up to 10 s). */
        synchronized double perSecond(long windowMs) {
            long now = SystemClock.elapsedRealtime();
            while (!readTimes.isEmpty() && now - readTimes.get(0) > 10_000) readTimes.remove(0);
            int k = 0;
            for (long t : readTimes) if (now - t <= windowMs) k++;
            return k * 1000.0 / windowMs;
        }

        synchronized List<int[]> lastSteps(int k) { return new ArrayList<>(steps.subList(Math.max(0, steps.size() - k), steps.size())); }

        /** The readings not sent to the server yet, emptied. Each: {aqi, sd, lat, lon, conf, taken at (elapsedRealtime ms)}. */
        synchronized List<double[]> takeOutbox() { List<double[]> out = new ArrayList<>(outbox); outbox.clear(); return out; }

        synchronized int[] predCopy() { return pred.clone(); }
    }

    final List<Bus> buses = new ArrayList<>();
    final AreaMap map = new AreaMap();
    volatile boolean ready, finished;
    volatile String status = "Loading the fleet…", problem;
    volatile FleetLink link;
    volatile float limitC = LIMIT_MIN;
    volatile boolean saver;
    volatile double readingS = 0.2;                           // wall time of one reading (decode + model), measured
    int runS = 180;

    private final Context ctx;
    private final File root;
    private volatile boolean running;
    private long startMs;
    private Thread npuThread;
    private QNNHelper helper;
    private MediaMetadataRetriever driveFront, driveRear;    // the whole drive, full size (shared by every bus)

    private LiveFleet(Context ctx) {
        this.ctx = ctx;
        root = new File(ctx.getExternalFilesDir(null), "demo");
    }

    double driveS() { return startMs == 0 ? 0 : Math.min(runS, (SystemClock.elapsedRealtime() - startMs) / 1000.0); }
    long videoMs() { return (long) (driveS() * 1000); }

    private void start() {
        running = true;
        npuThread = new Thread(this::run, "fleet-npu");
        npuThread.start();
    }

    private void stop() {
        running = false;
        if (link != null) link.stop();
        if (npuThread != null) npuThread.interrupt();
    }

    // ---------------------------------------------------------------------------------------------

    private void load() throws Exception {
        JSONObject f = new JSONObject(read(new File(root, "fleet.json")));
        if (!f.optBoolean("live", false)) throw new Exception("fleet.json is not a live run (make it with tools/make_live_run.py)");
        runS = f.optInt("run_s", 180);
        JSONArray arr = f.getJSONArray("buses");
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            Bus b = new Bus();
            b.id = o.getInt("id");
            b.name = o.getString("name");
            b.dir = new File(root, String.format(Locale.US, "bus_%02d", b.id));
            b.offsetS = o.optInt("offset_s", -1);
            readPlan(b, new File(b.dir, "plan.csv"));
            b.latNow = b.lat[0]; b.lonNow = b.lon[0]; b.kmh = b.speed[0]; b.placeNow = b.place[0];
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

    /** The bus's plan.csv: the same columns as the Drive page's, plus the place name. */
    private static void readPlan(Bus b, File f) throws Exception {
        List<String[]> rows = new ArrayList<>();
        List<String> h;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            h = Arrays.asList(br.readLine().split(",", -1));
            String line;
            while ((line = br.readLine()) != null) if (!line.trim().isEmpty()) rows.add(line.split(",", -1));
        }
        int n = rows.size();
        b.n = n;
        b.truth = new int[n]; b.pred = new int[n];
        b.lat = new double[n]; b.lon = new double[n]; b.temp = new double[n]; b.hum = new double[n]; b.speed = new double[n];
        b.season = new String[n]; b.place = new String[n]; b.night = new boolean[n];
        int iLa = h.indexOf("lat"), iLo = h.indexOf("lon"), iTc = h.indexOf("temp_c"), iH = h.indexOf("hum_pct"),
                iS = h.indexOf("season"), iN = h.indexOf("night"), iC = h.indexOf("truth_class"), iV = h.indexOf("speed_kmh"),
                iP = h.indexOf("place");
        double lastT = 28, lastH = 50, lastV = 0;
        for (int i = 0; i < n; i++) {
            String[] c = rows.get(i);
            b.lat[i] = c[iLa].isEmpty() ? Double.NaN : Double.parseDouble(c[iLa]);
            b.lon[i] = c[iLo].isEmpty() ? Double.NaN : Double.parseDouble(c[iLo]);
            if (!c[iTc].isEmpty()) lastT = Double.parseDouble(c[iTc]);
            if (!c[iH].isEmpty()) lastH = Double.parseDouble(c[iH]);
            if (!c[iV].isEmpty()) lastV = Double.parseDouble(c[iV]);
            b.temp[i] = lastT; b.hum[i] = lastH; b.speed[i] = lastV;
            b.season[i] = c[iS];
            b.night[i] = c[iN].equals("1");
            b.truth[i] = c[iC].isEmpty() ? -1 : Arrays.asList(ClassBars.NAMES).indexOf(c[iC]);
            b.place[i] = iP >= 0 ? c[iP] : "";
            b.pred[i] = -1;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The NPU, serving every bus
    // ---------------------------------------------------------------------------------------------

    private void run() {
        try {
            load();
        } catch (Exception e) {
            Log.e(TAG, "load", e);
            problem = "Could not load the fleet from " + root.getAbsolutePath() + ": " + e.getMessage();
            status = problem;
            return;
        }
        status = "Loading Transformer + ML on the NPU…";
        QNNHelper h = new QNNHelper((android.app.Application) ctx);
        if (!h.loadingMODELS("libQnnHtp.so", QNNHelper.TRANSFORMER_ML, "burst")) {
            problem = "Could not load the model on the NPU.";
            status = problem;
            return;
        }
        h.setTta(true);
        helper = h;
        float npuNow = PowerMonitor.npuTemp();
        if (npuNow > 0) limitC = Math.max(ThermoGauge.MIN_C, npuNow * 1.10f);   // power saver 10% above the NPU now
        HomeScreenActivity.npuModelChangedElsewhere = true;
        QidkStats.FLEET.reset();
        QidkStats.FLEET.mode("Transformer + ML  ·  NPU  ·  DYNAMIC RULE  ·  " + buses.size() + " buses");
        try {
            File drive = new File(ctx.getExternalFilesDir(null), "recorded/evening");
            if (new File(drive, "front.mp4").exists() && new File(drive, "rear.mp4").exists()) {
                driveFront = new MediaMetadataRetriever();
                driveFront.setDataSource(new File(drive, "front.mp4").getAbsolutePath());
                driveRear = new MediaMetadataRetriever();
                driveRear.setDataSource(new File(drive, "rear.mp4").getAbsolutePath());
            }
            for (Bus b : buses) {
                if (driveFront != null && b.offsetS >= 0) continue;
                b.front = new MediaMetadataRetriever();
                b.front.setDataSource(b.frontVideo().getAbsolutePath());
                b.rear = new MediaMetadataRetriever();
                b.rear.setDataSource(b.rearVideo().getAbsolutePath());
            }
        } catch (Exception e) {
            problem = "Bus video not found: " + e.getMessage();
            status = problem;
            release(h);
            return;
        }
        startMs = SystemClock.elapsedRealtime();
        for (Bus b : buses) b.nextDueMs = Long.MAX_VALUE;     // everySecond() gives each bus its looks
        status = "Running";
        ready = true;
        link = new FleetLink(ctx, this);
        link.start();
        long lastSecondMs = 0;
        try {
            while (running) {
                long now = SystemClock.elapsedRealtime();
                if (driveS() >= runS) { finished = true; break; }
                if (now - lastSecondMs >= 1000) { lastSecondMs = now; everySecond(h, now); }
                // of the buses whose look is due, the one read longest ago goes first, so every bus gets its turn
                Bus next = null, soonest = null;
                for (Bus b : buses) {
                    if (soonest == null || b.nextDueMs < soonest.nextDueMs) soonest = b;
                    if (b.nextDueMs <= now && (next == null || b.lastReadMs < next.lastReadMs)) next = b;
                }
                if (next == null) { Thread.sleep(Math.max(1, Math.min(20, soonest.nextDueMs - now))); continue; }
                next.lastReadMs = now;
                read(h, next, now);
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            Log.e(TAG, "npu", e);
            problem = "The NPU stopped: " + e.getMessage();
        } finally {
            release(h);
        }
    }

    private void release(QNNHelper h) {
        try { if (driveFront != null) driveFront.release(); if (driveRear != null) driveRear.release(); } catch (Exception ignored) { }
        for (Bus b : buses) {
            try { if (b.front != null) b.front.release(); } catch (Exception ignored) { }
            try { if (b.rear != null) b.rear.release(); } catch (Exception ignored) { }
        }
        helper = null;
        h.unloadQNN();
    }

    /** One reading of one bus: the frames at this moment of its footage, through the model, the jump guard and the map. */
    private void read(QNNHelper h, Bus b, long dueStart) {
        long ms = Math.min(SystemClock.elapsedRealtime() - startMs, (long) runS * 1000 - 40);
        int sec = (int) Math.max(0, Math.min(b.n - 1, ms / 1000));
        long t0 = System.nanoTime();
        MediaMetadataRetriever.BitmapParams full = new MediaMetadataRetriever.BitmapParams();
        full.setPreferredConfig(Bitmap.Config.ARGB_8888);          // full colour, as the Drive page's frames
        boolean whole = driveFront != null && b.offsetS >= 0;
        long us = ((whole ? b.offsetS * 1000L : 0) + ms) * 1000;
        Bitmap fb = (whole ? driveFront : b.front).getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 448, 252, full);
        Bitmap rb = (whole ? driveRear : b.rear).getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST, 448, 252, full);
        long decodeNs = System.nanoTime() - t0;
        b.looksDone++;                                             // the next look of this second, or none until the next one
        b.nextDueMs = b.looksDone < b.looksThisSecond ? b.secondStartMs + 1000L * b.looksDone / b.looksThisSecond : Long.MAX_VALUE;
        if (fb == null || rb == null) return;
        Mat f = new Mat(), r = new Mat();
        float[] logits;
        QNNHelper.Timing timing = new QNNHelper.Timing();
        long inferStart, inferNs;
        try {
            Utils.bitmapToMat(fb, f);
            Utils.bitmapToMat(rb, r);
            inferStart = System.nanoTime();
            logits = h.inferAQITimed(QNNHelper.MAIN, f, r, DriveSources.weather(b.temp[sec], b.hum[sec], b.season[sec], b.night[sec]), timing);
            inferNs = System.nanoTime() - inferStart;
        } finally {
            f.release(); r.release(); fb.recycle(); rb.recycle();
        }
        readingS = 0.8 * readingS + 0.2 * Math.max(.001, (System.nanoTime() - t0) / 1e9);
        if (logits == null) return;
        double[] p = DemoFleet.softmax(logits);
        QidkStats.FLEET.reading(decodeNs, inferNs, timing, p);
        apply(b, sec, p);
        Log.i(TAG, String.format(Locale.US, "%s s=%d said=%d truth=%d decode=%dms model=%dms",
                b.name, sec, DemoFleet.argmax(p), b.truth[sec], decodeNs / 1_000_000, inferNs / 1_000_000));
    }

    private void apply(Bus b, int sec, double[] p) {
        int cls = DemoFleet.argmax(p);
        double metres = 0;
        synchronized (b) {
            if (b.memorySecond >= 0) for (int k = b.memorySecond; k < sec; k++) metres += Math.max(0, b.speed[k]) / 3.6;
            b.memorySecond = sec;
            int wasShown = b.shown, wasHeld = b.memory.held();
            double[] guarded = b.memory.update(p, sec * 1000L, metres);
            int shown = b.memory.best();
            boolean held = b.memory.held() >= 0;
            boolean confirmed = wasHeld >= 0 && !held && wasShown >= 0 && Math.abs(shown - wasShown) >= 2;
            b.steps.add(new int[]{cls, shown, held ? 1 : 0, confirmed ? 1 : 0});
            if (b.steps.size() > 60) b.steps.remove(0);
            b.readings++;
            if (held) b.heldCount++;
            if (b.truth[sec] >= 0) {
                b.reads++;
                if (shown == b.truth[sec]) b.right++;
                if (Math.abs(shown - b.truth[sec]) <= 1) b.near++;
            }
            b.shown = shown;
            b.held = b.memory.held();
            b.shownConf = guarded[shown];
            b.lastConf = p[cls];
            for (int k = sec; k < b.n; k++) b.pred[k] = shown;          // shown from now on, until the next reading
            b.readTimes.add(SystemClock.elapsedRealtime());
            if (Double.isFinite(b.lat[sec]) && Double.isFinite(b.lon[sec])) {
                double[] v = AreaMap.valueOf(p);
                map.add(SystemClock.elapsedRealtime() / 1000.0, b.lat[sec], b.lon[sec], v[0], v[1]);
                // with what the model said and what this bus's screen shows, so the server shows the same class
                b.outbox.add(new double[]{v[0], v[1], b.lat[sec], b.lon[sec], p[cls], SystemClock.elapsedRealtime(),
                        cls, shown, held ? 1 : 0, confirmed ? 1 : 0, guarded[shown]});
            }
        }
    }

    /** Once a second: every bus's place and f(v), and Auto power against the limit (same rule as Drive). */
    private void everySecond(QNNHelper h, long nowMs) {
        float npu = PowerMonitor.npuTemp(), cpu = PowerMonitor.cpuTemp();
        boolean want = npu >= limitC || (saver && npu >= limitC * AUTO_BACK);
        if (want != saver && h.setPerfProfile(want ? "power_saver" : "burst")) saver = want;
        int sec = (int) Math.min(runS - 1, driveS());
        double now = SystemClock.elapsedRealtime() / 1000.0, total = 0;
        for (Bus b : buses) {
            int s = Math.min(b.n - 1, sec);
            b.latNow = b.lat[s]; b.lonNow = b.lon[s]; b.kmh = b.speed[s]; b.placeNow = b.place[s];
            DynamicRate.Inputs in = new DynamicRate.Inputs();
            in.speedKmh = Math.max(0, b.speed[s]);
            in.cameraFps = 25;
            in.readingS = readingS * buses.size();          // one NPU for every bus: its share of the NPU's time
            in.npuC = npu;
            in.cpuC = cpu;
            in.npuLimitC = limitC;
            in.confidence = b.lastConf;
            if (Double.isFinite(b.lat[s]) && Double.isFinite(b.lon[s])) {
                AreaMap.Cell cell = map.cellAt(b.lat[s], b.lon[s]);
                in.areaConf = cell == null ? 0 : cell.confAt(now);
                in.mapNeed = 1 - in.areaConf;
                in.mapWhy = cell == null ? "new area" : "local uncertainty";
                if (cell != null && cell.n >= 10) in.localStaleS = cell.staleS();
                int ahead = Math.min(b.n - 1, s + 10);           // along the route: positions only, never future labels
                if (Double.isFinite(b.lat[ahead]) && Double.isFinite(b.lon[ahead])) {
                    AreaMap.Cell next = map.cellAt(b.lat[ahead], b.lon[ahead]);
                    double need = next == null ? 1 : 1 - next.confAt(now);
                    if (need > in.mapNeed) { in.mapNeed = need; in.mapWhy = "area ahead"; }
                }
            }
            DynamicRate.Point rp = b.rate.update(in, SystemClock.elapsedRealtime());
            b.ratePoint = rp;
            b.rateSpeed = in.speedKmh;
            b.requestedHz = Math.max(0.01, rp.m * in.speedKmh + rp.c);
            b.looksThisSecond = DriveBatchPlan.looks(b.requestedHz);   // held for this whole second
            b.secondStartMs = nowMs;
            b.looksDone = 0;
            b.nextDueMs = nowMs;
            total += b.looksThisSecond;
        }
        QidkStats.FLEET.saver(saver);
        QidkStats.FLEET.requested(total);
    }
}
