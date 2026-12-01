package com.qcom.aistack_objdetect;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Runs drive mode. Three jobs on their own threads:
 *
 *   LOADERS (1-4 CPU threads, the controller picks how many) prepare the frame that will be on screen at the next
 *           planned evaluation, so it is ready when the NPU needs it.
 *   ENGINE  (one thread) once a second asks the controller what to do and applies it live (NPU power mode,
 *           loader threads, TTA); in between it runs the model only when the next evaluation is due.
 *           Every other camera/video frame is skipped: that is where the power is saved.
 *   UI      gets a snapshot after every tick and every evaluation.
 *
 * The frames come from a DriveSources.Source: the pre-recorded drive video or the live camera.
 * The drive's clock starts when the engine is ready; the screen plays the video on the same clock.
 * Every second is written to a CSV log so a drive can be checked afterwards.
 */
public class DriveEngine {

    private static final String TAG = "DriveEngine";
    private static final int HISTORY_S = 120;              // graph keeps the last 2 minutes

    /** One second of history for the graph. */
    public static class Tick {
        public double speedKmh, rateHz, busyPct;
        public float npuC, cpuC, gpuC;
        public String profile;
        public int raw = -1, smooth = -1, truth = -1;    // AQI category 0..5
        public int evals;                                  // evaluations in this second
        public boolean demo;
    }

    /** Snapshot for the screen. */
    public static class State {
        public String status = "Starting...";
        public boolean ready;
        public boolean finished;          // the pre-recorded drive reached its end; the engine has stopped
        public long startMs;                               // wall clock of the drive's time 0
        public String sourceLabel = "";
        public double sourceFps = 30;
        public long durationMs;
        public AutoController.Inputs in = new AutoController.Inputs();
        public String profile = "", reason = "";
        public double rateHz, speedRateHz, measuredRate, recentRate, npuBusyPct, lastEvalMs, framesUsedPct, loadMs;
        public int loaders;
        public boolean tta;
        public float gpuC;
        public int evals;
        public int liveLooks;             // live camera: how many frames the last reading averaged
        public String lastReason;         // live camera: why the last reading was taken (null = the rule's turn)
        public double readingWallMs;      // live camera: how long the last reading took from first look to answer
        public long lastEvalKey = -1, lastEvalAtMs;
        public int lastEvalPhoto = -1;
        public AutoController.Rule rule = AutoController.SPEED_RULE;
        public int raw = -1, smooth = -1, truth = -1;    // AQI category 0..5
        public double[] smoothProbs = new double[6];
        public double[] rawProbs = new double[6];           // the last reading itself, before the memory
        public double confidence;
        public int scored, rawCorrect, smoothCorrect, rawBigJumps, smoothBigJumps;
        public String sampleTime = "";
        public double vehicleKmh;                          // speed of the vehicle itself
        public String vehicleSource = "";
        public double timeLapse = 1;                       // dashcam seconds per real second (pre-recorded drives)
        public double playbackSpeed = 1;                   // x1, x2, x4, x8 (pre-recorded drives)
        public long clockBaseMs, clockAtMs;                // video position = clockBaseMs + (now - clockAtMs) x playbackSpeed
        public boolean overlayFresh;                       // the dashcam overlay was read recently
        public int overlayReads, overlayMisses;
        public boolean lastScored;
        public String logPath = "";
        public List<Tick> history = new ArrayList<>();
    }

    public interface Listener { void onState(State s); }

    private final Context ctx;
    private final DriveSensors sensors;
    private final DriveSources.Source source;
    private final Listener listener;
    private final AutoController controller = new AutoController();
    private final AqiSmoother smoother = new AqiSmoother();
    private final ArrayDeque<Tick> history = new ArrayDeque<>();
    private final ArrayDeque<long[]> recentEvals = new ArrayDeque<>();   // {timeMs, inferNs} of the last 10 s
    private final State state = new State();

    private volatile boolean running;
    private Thread thread;
    private QNNHelper helper;
    private ThreadPoolExecutor pool;
    private final Map<Long, java.util.concurrent.Future<DriveSources.Frame>> pending = new ConcurrentHashMap<>();
    private volatile double loadMs = 40, viewMs = 6;
    private String appliedProfile;
    private int prevRaw = -1, prevSmooth = -1;
    // looks since the last graph / log entry (one per real second; see tick)
    private final java.util.concurrent.atomic.AtomicInteger evalsThisTick = new java.util.concurrent.atomic.AtomicInteger();
    private long lastTickMs;
    private PrintWriter log;
    private long startMs;
    private volatile String testProfile;
    private volatile String forcedProfile;                 // set on the screen; null = automatic
    private DriveSources.Frame cached;                     // the frame last evaluated; reused while the same photo is on screen
    // Full load: two workers evaluate back to back, so one prepares the 4 views on the CPU while the other uses the NPU
    private static final int FULL_WORKERS = 6;
    private final List<Thread> fullWorkers = new ArrayList<>();
    private final Object evalLock = new Object();          // the bookkeeping after each evaluation, one at a time
    private volatile long lastEvalAtMs;                    // for the memory's real drive time (under evalLock)
    private final ArrayDeque<long[]> npuSamples = new ArrayDeque<>();   // {timeMs, NPU execute ns so far}, last 10 s

    // Speed and clock read from the rear dashcam overlay (see OverlaySpeedReader)
    private OverlaySpeedReader overlay;
    private volatile boolean overlayBusy;
    private volatile Double overlayKmh;
    private volatile long overlayAtMs;
    private volatile double timeLapse = 1;
    private boolean haveLapse;
    private long lastClockKey = -1;
    private int lastClockSec = -1;
    private volatile int overlayReads, overlayMisses;
    private volatile int overlayPhoto = -2;               // the photo whose overlay was read last
    private volatile boolean speedChanged;
    private long realClockMs;                             // drive time as it really passed (screen time x time-lapse)                // a new photo brought a new speed

    public DriveEngine(Context ctx, DriveSensors sensors, DriveSources.Source source, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.sensors = sensors;
        this.source = source;
        this.listener = listener;
    }

    public void start() {
        running = true;
        thread = new Thread(this::run, "drive-engine");
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    /** The look-rate rule (AutoController.SPEED_RULE or NYQUIST_RULE). */
    public void setRule(AutoController.Rule r) { controller.setRule(r); state.rule = r; }

    /**
     * The photo the double-view models get as "rear": on the live camera the same frame as the front, so they
     * read one view twice; Single view keeps the real rear (for its Rear option) and pre-recorded drives keep theirs.
     */
    private org.opencv.core.Mat rearFor(org.opencv.core.Mat front, org.opencv.core.Mat rear) {
        return source instanceof DriveSources.Camera && ModelChoice.model(ctx) != ModelChoice.SINGLE ? front : rear;
    }

    /** Front or rear for the single-view model, without reloading it (ModelChoice). */
    public void setSide(int side) { QNNHelper h = helper; if (h != null) h.setSide(side); }

    /** NPU power mode chosen on the screen (burst, power_saver), or null to let the controller choose. */
    public void setPowerMode(String profile) { forcedProfile = profile; }

    /** Full load on Auto: the NPU temperature at which Burst gives way to Power saver. */
    public void setFullCutoff(float c) { controller.setFullCutoff(c); }

    /** Testing only (adb): force one power-mode switch; the controller then switches back by itself, live. */
    public void testProfileSwitch(String profile) { testProfile = profile; }

    // ---------------------------------------------------------------------------------------------
    // Video clock: where the drive is now. Playback speed can change at any moment without a jump.
    // ---------------------------------------------------------------------------------------------
    private volatile double playbackSpeed = 1;
    private volatile long clockBaseMs, clockAtMs;

    private long videoPos(long wallMs) {
        return clockAtMs == 0 ? 0 : clockBaseMs + (long) ((wallMs - clockAtMs) * playbackSpeed);
    }

    /** Plays the pre-recorded drive faster (x2 = twice the road per second). Has no effect on a live camera. */
    public synchronized void setPlaybackSpeed(double speed) {
        long now = System.currentTimeMillis();
        clockBaseMs = videoPos(now);
        clockAtMs = now;
        playbackSpeed = Math.max(0.25, Math.min(16, speed));
        state.playbackSpeed = playbackSpeed;
        state.clockBaseMs = clockBaseMs;
        state.clockAtMs = clockAtMs;
    }

    /** Where a photo starts in the video, in ms. */
    private long videoStart(long photo) {
        return source instanceof DriveSources.Video ? ((DriveSources.Video) source).startMs(photo) : photo * 1000;
    }

    /** The photo a video frame shows (-1 for the live camera). */
    private int photoOf(long key) {
        return source instanceof DriveSources.Video ? ((DriveSources.Video) source).photoOf(key) : -1;
    }

    /** Frames per second arriving: the file's rate x playback speed for a video, as measured otherwise. */
    private double framesIn() {
        return source instanceof DriveSources.Video ? source.fps() * playbackSpeed : source.fps();
    }

    // ---------------------------------------------------------------------------------------------

    private void run() {
        try {
            publish("Opening " + source.getClass().getSimpleName().toLowerCase() + "...");
            String problem = source.open(ctx);
            if (problem != null) { publish(problem); return; }
            state.sourceLabel = source.label();
            state.sourceFps = source.fps();
            state.durationMs = source.durationMs();
            publish("Loading the Transformer + ML model on the NPU...");
            if (!setUp()) return;
            try { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY); } catch (Exception ignored) { }
            startMs = System.currentTimeMillis();
            state.startMs = startMs;
            clockBaseMs = 0;
            clockAtMs = startMs;
            state.clockBaseMs = 0;
            state.clockAtMs = startMs;
            state.playbackSpeed = playbackSpeed;
            state.ready = true;
            long nextTick = startMs, nextEval = startMs + 500, lastEvalMs = 0;
            while (running) {
                long now = System.currentTimeMillis();
                if (!(source instanceof DriveSources.Camera) && state.durationMs > 0 && videoPos(now) >= state.durationMs) {
                    running = false;                            // the drive plays once: stop at its end, keep the results
                    state.finished = true;
                    publish("Drive finished");
                    break;
                }
                long onScreen = source.keyAt(videoPos(now));
                if (photoOf(onScreen) != overlayPhoto) readOverlay(onScreen);   // a new photo: read its speed now
                if (now >= nextTick || speedChanged) {
                    speedChanged = false;
                    tick(now);                                  // also right after a new speed, so f(v) follows each photo
                    nextTick = Math.max(nextTick + 1000, now + 300);
                    if (nextTick < now) nextTick = now + 1000;
                    if (lastEvalMs > 0)                         // the next look follows the new rate at once
                        nextEval = Math.min(nextEval, lastEvalMs + (long) (1000.0 / Math.max(0.05, rateNow())));
                }
                String asked = extraReason;
                if (controller.rule().full) {
                    if (fullWorkers.isEmpty()) startFullWorkers();
                } else if (asked != null && source instanceof DriveSources.Camera) {
                    // a sudden change in the scene (ChangeWatcher): read now, then the rule's spacing starts again
                    if (evaluateLive((DriveSources.Camera) source, asked)) {
                        extraReason = null;
                        lastEvalMs = now;
                        nextEval = now + (long) (1000.0 / Math.max(0.05, rateNow()));
                    }
                } else if (now >= nextEval) {
                    // The memory needs the drive's real time and road: a pre-recorded drive plays as a time-lapse
                    // (x10: one photo every ~1 s on screen for ~10 s of driving), so scale the screen time by it.
                    evaluate(now);
                    lastEvalMs = now;
                    nextEval = now + (long) (1000.0 / Math.max(0.05, rateNow()));
                    prefetch(nextEval);
                }
                long wait = Math.min(nextTick, nextEval) - System.currentTimeMillis();
                if (wait > 0) Thread.sleep(Math.min(wait, 100));
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            Log.e(TAG, "drive engine failed", e);
            publish("Error: " + e.getMessage());
        } finally {
            for (Thread w : fullWorkers) w.interrupt();
            for (Thread w : fullWorkers) { try { w.join(2000); } catch (InterruptedException ignored) { } }
            if (pool != null) pool.shutdownNow();
            for (java.util.concurrent.Future<DriveSources.Frame> f : pending.values()) {
                try { DriveSources.Frame fr = f.isDone() ? f.get() : null; if (fr != null) fr.release(); } catch (Exception ignored) { }
            }
            pending.clear();
            if (cached != null) cached.release();
            source.close();
            if (helper != null) helper.unloadQNN();
            if (log != null) log.close();
        }
    }

    private boolean setUp() throws Exception {
        helper = new QNNHelper((android.app.Application) ctx);
        if (!helper.loadingMODELS("libQnnHtp.so", ModelChoice.lib(ctx), "power_saver")) {
            publish("Could not load the model on the NPU.");
            helper = null;
            return false;
        }
        appliedProfile = "power_saver";
        pool = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        try { overlay = new OverlaySpeedReader(ctx); } catch (Exception e) { Log.w(TAG, "no overlay templates", e); }

        File dir = ctx.getExternalFilesDir(null);
        File f = new File(dir, "drive_log_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".csv");
        log = new PrintWriter(new FileWriter(f), true);
        log.println("t_s,source,frame,photo,vehicle_kmh,playback,time_lapse,road_kmh_per_s,speed_source,overlay_read,moving,npu_c,cpu_c,thermal,battery,charging,speed_rate_hz,rate_hz,measured_hz,"
                + "evals_this_s,frames_used_pct,profile,loaders,tta,npu_busy_pct,load_ms,view_ms,raw,smooth,truth,reason");
        state.logPath = f.getAbsolutePath();
        return true;
    }

    /** Once a second: sense, decide, apply, record. */
    private void tick(long now) {
        AutoController.Inputs in = new AutoController.Inputs();
        sensors.read(in);
        long key = source.keyAt(videoPos(now));
        readOverlay(key);                               // in the background; the result is used from the next tick

        // Vehicle speed, best source first: demo slider > dashcam overlay > drive file > GPS / motion sensor
        boolean fresh = overlayKmh != null && now - overlayAtMs < 15_000;
        Double fileKmh = source.speedAt(key);
        double vehicle = in.speedKmh;
        boolean recorded = false;
        if (sensors.isDemo()) {
            // keep the slider value as it is
        } else if (fresh) {
            vehicle = overlayKmh;
            in.speedSource = "read from the dashcam overlay";
            recorded = true;
        } else if (fileKmh != null) {
            vehicle = fileKmh;
            in.speedSource = "from the drive file (overlay not readable)";
            recorded = true;
        }
        // The rate follows the car's own speed. A pre-recorded drive may play faster than real time: that is only shown.
        double lapse = recorded && !(source instanceof DriveSources.Camera) ? timeLapse : 1;
        in.speedKmh = vehicle;
        state.vehicleKmh = vehicle;
        state.vehicleSource = in.speedSource;
        state.timeLapse = lapse;
        state.overlayFresh = fresh;
        state.overlayReads = overlayReads;
        state.overlayMisses = overlayMisses;
        in.sourceFps = framesIn();
        state.sourceFps = in.sourceFps;
        in.viewMs = viewMs;
        in.loadMs = loadMs;
        AutoController.Decision d = controller.update(in);

        String forced = testProfile;
        if (forced != null) {
            testProfile = null;
            boolean ok = helper.setPerfProfile(forced);
            Log.i(TAG, "test: forced power mode " + forced + (ok ? " ok" : " FAILED"));
            if (ok) appliedProfile = forced;
        } else {
            String want = forcedProfile != null ? forcedProfile : d.profile;
            if (!want.equals(appliedProfile)) {               // live switch, no model reload
                boolean ok = helper.setPerfProfile(want);
                Log.i(TAG, "power mode " + appliedProfile + " -> " + want + (ok ? "" : " (failed)"));
                if (ok) appliedProfile = want;
            }
        }
        helper.setTta(d.tta);
        resizeLoaders(d.loaders);

        int evalsInWindow;
        synchronized (recentEvals) {
            while (!recentEvals.isEmpty() && now - recentEvals.peekFirst()[0] > 10_000) recentEvals.pollFirst();
            evalsInWindow = recentEvals.size();
            int lastTwo = 0;
            for (long[] e : recentEvals) if (now - e[0] <= 2000) lastTwo++;
            state.recentRate = lastTwo / Math.min(2.0, Math.max(1, now - startMs) / 1000.0);
        }
        double window = Math.min(10_000, Math.max(1000, now - startMs));
        // NPU busy: time the NPU itself ran the model (measured in native code) over the last 10 s
        npuSamples.addLast(new long[]{now, helper.execNs(QNNHelper.MAIN)});
        long busyWindowMs = controller.rule().full ? 3000 : 10_000;      // full load changes fast: a shorter window
        while (npuSamples.size() > 2 && now - npuSamples.peekFirst()[0] > busyWindowMs) npuSamples.pollFirst();
        long[] first = npuSamples.peekFirst(), last = npuSamples.peekLast();
        double busySpanMs = Math.max(1, last[0] - first[0]);

        state.in = in;
        state.profile = appliedProfile;
        state.reason = d.reason;
        state.rateHz = rateOverride > 0 ? rateOverride : d.rateHz;
        state.speedRateHz = d.speedRateHz;
        state.loaders = d.loaders;
        state.tta = d.tta;
        state.gpuC = DriveSensors.gpuTemp();
        state.measuredRate = evalsInWindow * 1000.0 / window;
        state.npuBusyPct = npuSamples.size() < 2 ? 0 : Math.min(100, 100.0 * (last[1] - first[1]) / 1e6 / busySpanMs);
        state.framesUsedPct = Math.min(100, 100.0 * d.rateHz / framesIn());
        state.loadMs = loadMs;

        // The controller runs on every tick (also the early ones after a speed change), but the graphs and the log get
        // one entry per real second, so their time axis and the looks counted per entry are true
        if (lastTickMs != 0 && now - lastTickMs < 950) {
            publish(null);
            return;
        }
        int looks = evalsThisTick.getAndSet(0);
        double tickS = lastTickMs == 0 ? 1 : (now - lastTickMs) / 1000.0;
        lastTickMs = now;
        Tick t = new Tick();
        t.speedKmh = vehicle;                           // the vehicle's own speed
        t.rateHz = d.rateHz <= 5 ? d.rateHz : looks / tickS;     // fast modes: the looks actually done, per second
        t.busyPct = state.npuBusyPct;
        t.npuC = in.npuC;
        t.gpuC = state.gpuC;
        t.cpuC = in.cpuC;
        t.profile = appliedProfile;
        t.raw = state.raw;
        t.smooth = state.smooth;
        t.truth = state.truth;
        t.evals = looks;
        t.demo = sensors.isDemo();
        history.addLast(t);
        while (history.size() > HISTORY_S) history.pollFirst();

        if (log != null) log.println(String.format(java.util.Locale.US,
                "%.1f,%s,%d,%d,%.1f,%.0f,%.2f,%.1f,%s,%b,%b,%.1f,%.1f,%d,%d,%b,%.3f,%.3f,%.3f,%d,%.2f,%s,%d,%b,%.2f,%.1f,%.1f,%d,%d,%d,\"%s\"",
                (now - startMs) / 1000.0, source.getClass().getSimpleName(), key, photoOf(key), vehicle, playbackSpeed, lapse, in.speedKmh, in.speedSource, fresh,
                in.moving, in.npuC, in.cpuC,
                in.thermalStatus, in.batteryPct, in.charging, d.speedRateHz, d.rateHz, state.measuredRate, looks,
                state.framesUsedPct, appliedProfile, d.loaders, d.tta, state.npuBusyPct, loadMs, viewMs,
                state.raw, state.smooth, state.truth, state.reason));
        publish(null);
    }

    /**
     * Reads speed and clock from the rear frame on screen, on a loader thread (decoding takes ~50 ms, reading ~1 ms).
     * The clock gives the time-lapse: dashcam seconds between two photos / video seconds between them.
     */
    private void readOverlay(long key) {
        if (overlay == null || overlayBusy) return;
        overlayBusy = true;
        overlayPhoto = photoOf(key);
        pool.execute(() -> {
            try {
                org.opencv.core.Mat m = source.rearForOverlay(key);
                if (m == null) return;
                OverlaySpeedReader.Result r = overlay.read(m);
                m.release();
                if (r.speedKmh != null) {
                    if (overlayKmh == null || Math.abs(r.speedKmh - overlayKmh) > 0.05) speedChanged = true;
                    overlayKmh = r.speedKmh; overlayAtMs = System.currentTimeMillis(); overlayReads++;
                }
                else overlayMisses++;
                boolean timed = source instanceof DriveSources.Video;
                long photo = photoOf(key);
                if (r.clockSeconds != null && timed) {
                    if (lastClockSec >= 0 && photo > lastClockKey) {
                        int d = r.clockSeconds - lastClockSec;
                        if (d < -6 * 3600) d += 12 * 3600;                  // 12-hour clock wrapped
                        double videoS = (videoStart(photo) - videoStart(lastClockKey)) / 1000.0 / playbackSpeed;   // real seconds between them
                        if (d > 0 && d < 120 * (photo - lastClockKey)) {
                            double lapse = d / videoS;
                            timeLapse = haveLapse ? 0.7 * timeLapse + 0.3 * lapse : lapse;
                            haveLapse = true;
                        }
                    }
                    lastClockSec = r.clockSeconds;
                    lastClockKey = photo;
                }
            } catch (Exception e) {
                Log.w(TAG, "overlay read failed", e);
            } finally {
                overlayBusy = false;
            }
        });
    }

    // Live camera: one reading = the model on LIVE_LOOKS frames taken LIVE_GAP_MS apart, each the best of the ring's
    // 5 frames, probabilities averaged. If the average is still unsure it looks again, up to LIVE_MAX_LOOKS. A truck,
    // a headlight or a bump spoils one frame, not the air: the NPU is idle 99% of the time, so the extra looks are free.
    private static final int LIVE_LOOKS = 3, LIVE_MAX_LOOKS = 5;
    private static final long LIVE_GAP_MS = 400;
    private static final double LIVE_SURE = 0.6;
    private volatile boolean liveBusy;

    private volatile String extraReason;
    private volatile double rateOverride = -1;

    /** Live camera: the look rate decided outside (DynamicRate), in readings per second; -1 = the rule's own rate. */
    public void setRate(double hz) { rateOverride = hz; }

    private double rateNow() { return rateOverride > 0 ? rateOverride : controller.current().rateHz; }

    /** Live camera: take a reading now instead of waiting for the rule (reason is shown, e.g. "haze ↑ 3.4×"). */
    public void requestReading(String reason) { extraReason = reason; }

    /** Starts a reading; false if one is still collecting its looks. reason null = the rule's turn. */
    private boolean evaluateLive(DriveSources.Camera cam, String reason) {
        if (liveBusy) return false;                           // the previous reading is still collecting its looks
        liveBusy = true;
        new Thread(() -> {
            DriveSources.Frame last = null;
            long began = System.nanoTime();
            try {
                double[] sum = new double[6];
                int looks = 0;
                long ns = 0;
                for (int k = 0; k < LIVE_MAX_LOOKS && running; k++) {
                    if (k >= LIVE_LOOKS && looks > 0 && max(sum) / looks >= LIVE_SURE) break;
                    if (k > 0) Thread.sleep(LIVE_GAP_MS);
                    DriveSources.Frame f = cam.loadBest();
                    if (f == null) continue;
                    long t0 = System.nanoTime();
                    float[] logits = infer(f.front, rearFor(f.front, f.rear), f.weather);
                    ns += System.nanoTime() - t0;
                    if (logits == null || logits.length != 6) { f.release(); continue; }
                    double[] p = softmax(logits);
                    for (int c = 0; c < 6; c++) sum[c] += p[c];
                    looks++;
                    if (last != null) last.release();
                    last = f;
                }
                if (looks == 0) return;
                float[] avg = new float[6];                    // log of the average: record()'s softmax gives it back
                for (int c = 0; c < 6; c++) avg[c] = (float) Math.log(Math.max(sum[c] / looks, 1e-9));
                state.liveLooks = looks;
                state.lastReason = reason;
                state.readingWallMs = (System.nanoTime() - began) / 1e6;
                record(last, avg, ns, System.currentTimeMillis());
            } catch (InterruptedException ignored) {
            } catch (Exception e) {
                Log.e(TAG, "live reading failed", e);
            } finally {
                if (last != null) last.release();
                liveBusy = false;
            }
        }, "drive-live-reading").start();
        return true;
    }

    private static double max(double[] a) { double m = a[0]; for (double v : a) m = Math.max(m, v); return m; }

    /** One model evaluation on the frame that is on screen now. */
    private void evaluate(long now) throws Exception {
        if (source instanceof DriveSources.Camera) { evaluateLive((DriveSources.Camera) source, null); return; }
        long key = source.keyAt(videoPos(now));
        DriveSources.Frame s;
        if (cached != null && cached.key == key) s = cached;      // same photo still on screen: no need to load it again
        else {
            s = take(key);
            if (s == null) return;
            if (cached != null) cached.release();
            cached = s;
        }
        long t0 = System.nanoTime();
        float[] logits = infer(s.front, rearFor(s.front, s.rear), s.weather);   // TTA views are copies: s is not changed
        long ns = System.nanoTime() - t0;
        record(s, logits, ns, System.currentTimeMillis());
    }

    /** Full load: each worker keeps its own frame and evaluates again as soon as it is done. */
    private void startFullWorkers() {
        for (int i = 0; i < FULL_WORKERS; i++) {
            final int index = i;
            Thread w = new Thread(() -> {
                try { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY); } catch (Exception ignored) { }
                DriveSources.Frame mine = null;
                try {
                    while (running && !Thread.currentThread().isInterrupted()) {
                        AutoController.Decision d = controller.current();
                        if (d.fullThrottled && forcedProfile == null) {   // cooling down: one worker, a few looks / s
                            if (index != 0) { Thread.sleep(100); continue; }
                            long wait = lastEvalAtMs + (long) (1000 / Math.max(0.1, d.rateHz)) - System.currentTimeMillis();
                            if (wait > 0) { Thread.sleep(Math.min(wait, 100)); continue; }
                        }
                        long key = source.keyAt(videoPos(System.currentTimeMillis()));
                        if (mine == null || mine.key != key) {
                            DriveSources.Frame f = submit(key).get(3, TimeUnit.SECONDS);
                            if (f == null) continue;
                            if (mine != null) mine.release();
                            mine = f;
                        }
                        long t0 = System.nanoTime();
                        float[] logits = infer(mine.front, rearFor(mine.front, mine.rear), mine.weather);
                        record(mine, logits, System.nanoTime() - t0, System.currentTimeMillis());
                    }
                } catch (InterruptedException ignored) {
                } catch (Exception e) {
                    Log.e(TAG, "full-load worker failed", e);
                } finally {
                    if (mine != null) mine.release();
                }
            }, "drive-full-" + i);
            fullWorkers.add(w);
            w.start();
        }
    }

    /** After one evaluation: memory, counters and accuracy. Called by one thread at a time. */
    private void record(DriveSources.Frame s, float[] logits, long ns, long now) {
        if (logits == null || logits.length != 6) return;
        synchronized (evalLock) {
            // The memory needs the drive's real time and road: a pre-recorded drive plays as a time-lapse
            // (x10: one photo every ~1 s on screen for ~10 s of driving), so scale the screen time by it.
            long realDt = lastEvalAtMs == 0 ? 0 : (long) ((now - lastEvalAtMs) * Math.max(1, state.timeLapse));
            lastEvalAtMs = now;
            realClockMs += realDt;
            long realMs = realClockMs;
            double metres = state.in.speedKmh / 3.6 * realDt / 1000.0;

            int views = controller.current().tta ? AutoController.TTA_VIEWS : 1;
            viewMs = 0.7 * viewMs + 0.3 * (ns / 1e6 / views);
            synchronized (recentEvals) { recentEvals.addLast(new long[]{now, ns}); }
            evalsThisTick.incrementAndGet();

            double[] p = softmax(logits);
            int raw = argmax(p);
            double[] b = smoother.update(p, realMs, metres);           // real drive time, not screen time
            int smooth = smoother.best();

            // big jumps: two or more categories at once (e.g. Good -> Moderate) between consecutive answers
            if (prevRaw >= 0 && Math.abs(raw - prevRaw) >= 2) state.rawBigJumps++;
            if (prevSmooth >= 0 && Math.abs(smooth - prevSmooth) >= 2) state.smoothBigJumps++;
            prevRaw = raw;
            prevSmooth = smooth;

            state.evals++;
            state.lastEvalKey = s.key;
            state.lastEvalPhoto = s.photo;
            state.lastEvalAtMs = now;
            state.lastEvalMs = ns / 1e6;
            state.raw = raw;
            state.smooth = smooth;
            state.smoothProbs = b;
            state.rawProbs = p;
            state.confidence = smoother.confidence();
            state.sampleTime = s.time;
            state.lastScored = s.scored;
            state.truth = s.truth6;
            if (s.scored && state.truth >= 0) {
                state.scored++;
                if (raw == state.truth) state.rawCorrect++;
                if (smooth == state.truth) state.smoothCorrect++;
            }
            publish(null);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Loaders: prepare the frame that will be on screen at the next evaluation
    // ---------------------------------------------------------------------------------------------

    private void resizeLoaders(int n) {
        if (n == pool.getCorePoolSize()) return;
        if (n > pool.getMaximumPoolSize()) { pool.setMaximumPoolSize(n); pool.setCorePoolSize(n); }
        else { pool.setCorePoolSize(n); pool.setMaximumPoolSize(n); }
    }

    private java.util.concurrent.Future<DriveSources.Frame> submit(long key) {
        return pool.submit(() -> {
            long t0 = System.nanoTime();
            DriveSources.Frame f = source.load(key);
            loadMs = 0.8 * loadMs + 0.2 * ((System.nanoTime() - t0) / 1e6);
            return f;
        });
    }

    private void prefetch(long atMs) {
        if (!source.canPrefetch()) return;
        long key = source.keyAt(videoPos(atMs));
        if (cached != null && cached.key == key) return;
        pending.computeIfAbsent(key, this::submit);
        // drop frames prepared for moments that have passed
        long nowKey = source.keyAt(videoPos(System.currentTimeMillis()));
        for (Long k : new ArrayList<>(pending.keySet())) {
            if (k != key && k != nowKey) {
                java.util.concurrent.Future<DriveSources.Frame> f = pending.remove(k);
                if (f != null) f.cancel(false);
                try { if (f != null && f.isDone() && !f.isCancelled()) { DriveSources.Frame fr = f.get(); if (fr != null) fr.release(); } } catch (Exception ignored) { }
            }
        }
    }

    private DriveSources.Frame take(long key) throws Exception {
        java.util.concurrent.Future<DriveSources.Frame> f = source.canPrefetch() ? pending.remove(key) : null;
        if (f == null) f = submit(key);
        try {
            return f.get(3, TimeUnit.SECONDS);
        } catch (java.util.concurrent.TimeoutException e) {
            f.cancel(true);
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------

    private void publish(String status) {
        if (status != null) state.status = status;
        else if (state.ready) state.status = "Running";
        state.history = new ArrayList<>(history);
        if (listener != null) listener.onState(state);
    }

    /** Where the time of each reading goes, for a QIDK panel (null: not collected). */
    volatile QidkStats qidk;

    /** The model on the NPU; with a QIDK panel attached, timed stage by stage (camera frames need no decode). */
    private float[] infer(org.opencv.core.Mat front, org.opencv.core.Mat rear, float[] weather) {
        QidkStats q = qidk;
        if (q == null) return helper.inferAQIAuto(QNNHelper.MAIN, front, rear, weather);
        QNNHelper.Timing t = new QNNHelper.Timing();
        long t0 = System.nanoTime();
        float[] out = helper.inferAQITimed(QNNHelper.MAIN, front, rear, weather, t);
        if (out != null && out.length == 6) q.reading(0, System.nanoTime() - t0, t, softmax(out));
        return out;
    }

    private static double[] softmax(float[] z) {
        double max = Double.NEGATIVE_INFINITY, total = 0;
        for (float v : z) max = Math.max(max, v);
        double[] e = new double[z.length];
        for (int i = 0; i < z.length; i++) { e[i] = Math.exp(z[i] - max); total += e[i]; }
        for (int i = 0; i < z.length; i++) e[i] /= total;
        return e;
    }

    private static int argmax(double[] p) {
        int b = 0;
        for (int i = 1; i < p.length; i++) if (p[i] > p[b]) b = i;
        return b;
    }
}
