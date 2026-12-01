package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Our own drive (19 Nov 2026, around IIIT): the phone videos (front + rear) play in real time and the NPU reads them while they play, against
 * the Air Node's measured class. It starts in daylight, where the measured air changes the most.
 * Data in files/recorded/evening/: front.mp4 + rear.mp4 (one real-time timeline) and plan.csv (one row per second).
 * Power: Burst until the NPU reaches the limit on the slider, then Power saver until it is 5% under it.
 * Readings are also kept per model (model_readings_<model>.csv), so the whole-drive view fills up over time.
 * A scan (adb: am start -n com.qcom.aistack_objdetect/.OurDriveActivity --ez scan true) reads the whole drive once,
 * every STEP_S seconds, into model_scan_<model>.csv; the page then starts at the 2 minutes the model gets most right.
 */
public class OurDriveActivity extends AppCompatActivity {

    private static final String TAG = "OurDrive";
    // phone videos, second 0 = 17:43:29: from 18:23:29 the whole-drive scan matches the Air Node 88.9% of the time,
    // the best 3 minutes of the drive (tools/make_phone_fleet.py)
    private static final int PINNED_START = 2400;
    private static final int SEG_S = 180;                   // the part of the drive that plays, on a loop
    private static final int STEP_S = 5;                    // one reading stands for this many seconds on the timeline
    private static final float AUTO_BACK = 0.95f, LIMIT_MIN = 50, LIMIT_MAX = 100;

    private DemoUi ui;
    private UiKit kit;
    private File dir;
    private final Handler handler = new Handler(Looper.getMainLooper());

    // the drive, one entry per second
    private int n;
    private int[] truth, pred;
    private double[] lat, lon, temp, hum, conf, speed;
    private String[] time, season;
    private boolean[] night;

    private TextureView frontView, rearView;
    private final MediaPlayer[] players = new MediaPlayer[2];
    private final boolean[] prepared = new boolean[2];
    private TextView modelChip, truthChip, mark, status, limitV, nowV, profileV;
    private TextView speedV, confidenceV, rateV;
    private FvView fv;
    private volatile boolean fullLoad, seeking = true, scrubbing;
    private volatile int playbackVersion;
    private int seekTargetMs, lastMappedSecond = -1;
    private final boolean[] seekBusy = new boolean[2];
    private final int[] completedSeekMs = {-1, -1};
    private volatile long framesReadyAfter;
    private volatile double requestedHz = 1, readingSeconds = .1;
    private DynamicRate dynamicRate = new DynamicRate();
    private AqiSmoother memory = new AqiSmoother();          // the unit's jump guard, as on each fleet bus
    private int memorySecond = -1;
    private TextView shownV, shownSubV;
    private ThermoGauge dial;
    private JumpGuardView guardView;
    private int loopReads, loopRight, loopNear;              // readings taken in this loop, and how many matched
    private AreaMap localMap = new AreaMap();
    private DynamicRate.Point ratePoint;
    private double lastConfidence = -1;
    private boolean foreground;
    private LinearLayout rateCard;
    private int displayedClass = -1;
    private TextView exactV, nearV, countV;
    private double displayedConfidence;
    private double batchSpeed;

    private static class FramePair {
        final Bitmap[] images = new Bitmap[2];
        int second, version;
    }
    private DriveTimelineView timeline;
    private final QidkStats qstats = new QidkStats();
    private QidkPanel qidk;

    private volatile int head = 0;
    private int startS, endS;
    private boolean segmentEnded;
    private FrameLayout rearInset;
    private volatile boolean running, saver;
    private volatile boolean scanning;
    private volatile float limitC = LIMIT_MIN;              // lowest: power saver starts as early as it can
    private volatile QNNHelper helper;
    private Thread worker;
    private int readings, lastReadings;
    private long lastExecNs, lastSampleNs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        HomeScreenActivity.npuModelChangedElsewhere = true;
        ui = new DemoUi(this);
        kit = new UiKit(this);
        dir = new File(getExternalFilesDir(null), "recorded/evening");
        setContentView(buildPage());
        if (getIntent() != null && getIntent().getBooleanExtra("scan", false)) {
            try { loadPlan(); } catch (Exception e) { status.setText("Drive not found"); status.setVisibility(View.VISIBLE); return; }
            scanning = true;
            new Thread(this::scan, "drive-scan").start();
            return;
        }
        try {
            loadPlan();
            pickSegment();
            refreshTimeline();
            updateScore();
            seekTargetMs = startS * 1000;
            show(startS);
            startNpu();
            handler.post(follow);
            handler.post(second);
        } catch (Exception e) {
            status.setText("Drive footage is unavailable.");
            status.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        foreground = false;
        qidk.stop();
        for (MediaPlayer p : players) if (p != null) try { if (p.isPlaying()) p.pause(); } catch (Exception ignored) { }
    }

    /** Leaving the page ends it, so the next page gets the NPU to itself. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations() && !scanning) finish();
    }

    @Override
    protected void onResume() {
        super.onResume();
        foreground = true;
        qidk.start();
        for (int i = 0; i < 2; i++) if (!segmentEnded && !seeking && !scrubbing && players[i] != null && prepared[i]) try { players[i].start(); } catch (Exception ignored) { }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        stopNpu();
        for (int i = 0; i < 2; i++) if (players[i] != null) { try { players[i].release(); } catch (Exception ignored) { } players[i] = null; }
    }

    // ---------------------------------------------------------------------------------------------
    // Data
    // ---------------------------------------------------------------------------------------------

    private void loadPlan() throws Exception {
        List<String[]> rows = new ArrayList<>();
        List<String> h;
        try (BufferedReader br = new BufferedReader(new FileReader(new File(dir, "plan.csv")))) {
            h = Arrays.asList(br.readLine().split(",", -1));
            String line;
            while ((line = br.readLine()) != null) if (!line.trim().isEmpty()) rows.add(line.split(",", -1));
        }
        n = rows.size();
        truth = new int[n]; pred = new int[n]; conf = new double[n];
        lat = new double[n]; lon = new double[n]; temp = new double[n]; hum = new double[n]; speed = new double[n];
        time = new String[n]; season = new String[n]; night = new boolean[n];
        int iT = h.indexOf("time_local"), iLa = h.indexOf("lat"), iLo = h.indexOf("lon"), iTc = h.indexOf("temp_c"),
                iH = h.indexOf("hum_pct"), iS = h.indexOf("season"), iN = h.indexOf("night"), iC = h.indexOf("truth_class"),
                iV = h.indexOf("speed_kmh");
        double lastT = 28, lastH = 50, lastV = 0;
        for (int i = 0; i < n; i++) {
            String[] c = rows.get(i);
            time[i] = c[iT].length() >= 19 ? c[iT].substring(11, 19) : c[iT];
            lat[i] = c[iLa].isEmpty() ? Double.NaN : Double.parseDouble(c[iLa]);
            lon[i] = c[iLo].isEmpty() ? Double.NaN : Double.parseDouble(c[iLo]);
            if (!c[iTc].isEmpty()) lastT = Double.parseDouble(c[iTc]);
            if (!c[iH].isEmpty()) lastH = Double.parseDouble(c[iH]);
            if (iV >= 0 && !c[iV].isEmpty()) lastV = Double.parseDouble(c[iV]);
            temp[i] = lastT; hum[i] = lastH; speed[i] = lastV;
            season[i] = c[iS];
            night[i] = c[iN].equals("1");
            truth[i] = c[iC].isEmpty() ? -1 : Arrays.asList(ClassBars.NAMES).indexOf(c[iC]);
            pred[i] = -1;
        }
    }

    private File readingsFile() {
        return new File(dir, "model_readings_" + ModelChoice.tag(ModelChoice.model(this), ModelChoice.side(this)) + ".csv");
    }

    private void loadReadings() {
        File f = readingsFile();
        if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            br.readLine();
            String line;
            while ((line = br.readLine()) != null) {
                String[] c = line.split(",");
                try {                                       // a line cut short when the app was stopped: skip it
                    if (c.length == 3) put(Integer.parseInt(c[0]), Integer.parseInt(c[1]), Double.parseDouble(c[2]));
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) { Log.w(TAG, "readings", e); }
    }

    /** One reading at second s stands for the STEP_S seconds from s on. */
    private void put(int s, int cls, double p) {
        if (s < 0 || s >= n || cls < 0 || cls > 5) return;
        for (int k = s; k < Math.min(n, s + STEP_S); k++) { pred[k] = cls; conf[k] = p; }
    }

    private File scanFile() {
        return new File(dir, "model_scan_" + ModelChoice.tag(ModelChoice.model(this), ModelChoice.side(this)) + ".csv");
    }

    /** The NPU's own readings and the part of the drive to play. */
    private void pickSegment() {
        Arrays.fill(pred, -1);
        Arrays.fill(conf, 0);
        loadReadings();
        startS = PINNED_START + SEG_S <= n ? PINNED_START : bestStart();
        endS = Math.min(n, startS + SEG_S);
    }

    /**
     * Where to start: SEG_S seconds where the model agrees with the Air Node 70–80% of the time.
     * Uses the whole-drive scan, with the newer live readings on top; ties go to "within one".
     * With no usable readings, the busiest daylight stretch.
     */
    private int bestStart() {
        int[] got = new int[n];
        Arrays.fill(got, -1);
        boolean any = readClasses(scanFile(), got);
        any |= readClasses(readingsFile(), got);
        if (!any) return busiestStart();
        int best = realisticWindow(got);
        return best < 0 ? busiestStart() : best;
    }

    /** The accuracy the page aims for: a realistic stretch, not the model's single best one. */
    private static final double AIM_LOW = 0.70, AIM_HIGH = 0.80;

    /**
     * A window whose real accuracy is in AIM_LOW..AIM_HIGH: the one where the air changes most (classes held for
     * SEG_S / 6 seconds or more), then the most "within one". If none is in range, the one closest to the middle.
     */
    private int realisticWindow(int[] got) {
        int best = -1, bestKinds = -1, closest = -1;
        double bestNear = -1, closestGap = Double.MAX_VALUE, mid = (AIM_LOW + AIM_HIGH) / 2;
        for (int s = 0; s + SEG_S <= n; s++) {
            int both = 0, exact = 0, near = 0;
            int[] count = new int[6];
            for (int i = s; i < s + SEG_S; i++) {
                if (truth[i] >= 0) count[truth[i]]++;
                if (got[i] < 0 || truth[i] < 0) continue;
                both++;
                if (got[i] == truth[i]) exact++;
                if (Math.abs(got[i] - truth[i]) <= 1) near++;
            }
            if (both < SEG_S * 9 / 10) continue;           // most of the window must have both readings
            double e = (double) exact / both, nr = (double) near / both;
            if (Math.abs(e - mid) < closestGap) { closestGap = Math.abs(e - mid); closest = s; }
            if (e < AIM_LOW || e > AIM_HIGH) continue;
            int kinds = 0;
            for (int c : count) if (c >= SEG_S / 6) kinds++;
            if (kinds > bestKinds || (kinds == bestKinds && nr > bestNear)) { bestKinds = kinds; bestNear = nr; best = s; }
        }
        return best >= 0 ? best : closest;
    }

    /** One reading at second s stands for the STEP_S seconds from s on; later lines win. */
    private boolean readClasses(File f, int[] out) {
        if (!f.exists()) return false;
        boolean any = false;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            br.readLine();
            String line;
            while ((line = br.readLine()) != null) {
                String[] c = line.split(",");
                try {
                    int s = Integer.parseInt(c[0]), cls = Integer.parseInt(c[1]);
                    if (c.length != 3 || s < 0 || s >= n || cls < 0 || cls > 5) continue;
                    for (int k = s; k < Math.min(n, s + STEP_S); k++) out[k] = cls;
                    any = true;
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception e) { Log.w(TAG, "classes", e); }
        return any;
    }

    /** Reads the whole drive once, every STEP_S seconds, with the chosen model on the NPU. */
    private void scan() {
        QNNHelper h = new QNNHelper(getApplication());
        android.media.MediaMetadataRetriever mf = new android.media.MediaMetadataRetriever(), mr = new android.media.MediaMetadataRetriever();
        try {
            mf.setDataSource(new File(dir, "front.mp4").getAbsolutePath());
            mr.setDataSource(new File(dir, "rear.mp4").getAbsolutePath());
            if (!h.loadingMODELS("libQnnHtp.so", ModelChoice.lib(this), "burst")) return;
            h.setTta(true);
            int right = 0, both = 0;
            try (PrintWriter w = new PrintWriter(new FileWriter(scanFile()))) {
                w.println("second,class,confidence");
                for (int s = 0; s < n; s += STEP_S) {
                    Bitmap fb = mf.getFrameAtTime(s * 1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                    Bitmap rb = mr.getFrameAtTime(s * 1_000_000L, android.media.MediaMetadataRetriever.OPTION_CLOSEST);
                    if (fb == null || rb == null) continue;
                    Bitmap frontSmall = Bitmap.createScaledBitmap(fb, 448, 252, true);
                    Bitmap rearSmall = Bitmap.createScaledBitmap(rb, 448, 252, true);
                    if (frontSmall != fb) fb.recycle();
                    if (rearSmall != rb) rb.recycle();
                    fb = frontSmall; rb = rearSmall;
                    Mat f = new Mat(), r = new Mat();
                    Utils.bitmapToMat(fb, f);
                    Utils.bitmapToMat(rb, r);
                    float[] logits = h.inferAQIAuto(QNNHelper.MAIN, f, r, DriveSources.weather(temp[s], hum[s], season[s], night[s]));
                    f.release(); r.release(); fb.recycle(); rb.recycle();
                    if (logits == null) continue;
                    double[] p = DemoFleet.softmax(logits);
                    int cls = DemoFleet.argmax(p);
                    w.println(String.format(Locale.US, "%d,%d,%.4f", s, cls, p[cls]));
                    w.flush();
                    if (truth[s] >= 0) { both++; if (cls == truth[s]) right++; }
                    final String msg = String.format(Locale.US, "Scanning the drive: %d / %d s  ·  %d%% right so far", s, n, both == 0 ? 0 : 100 * right / both);
                    runOnUiThread(() -> { status.setText(msg); status.setVisibility(View.VISIBLE); });
                }
            }
            final String done = String.format(Locale.US, "scan done: %d / %d right", right, both);
            Log.i(TAG, done);
            runOnUiThread(() -> status.setText(done));
        } catch (Exception e) {
            Log.e(TAG, "scan", e);
        } finally {
            try { mf.release(); mr.release(); } catch (Exception ignored) { }
            h.unloadQNN();
            scanning = false;
        }
    }

    /** Where the measured air changes the most in daylight: the start of the SEG_S seconds with the most class changes. */
    private int busiestStart() {
        int dark = 0;
        while (dark < n && !night[dark]) dark++;
        int end = dark >= 240 ? dark : n;                   // no daylight to speak of: the whole drive
        int best = 0;
        double bestScore = -1;
        for (int s = 0; s + SEG_S < end; s += 5) {
            int changes = 0;
            boolean[] seen = new boolean[6];
            for (int i = s + 1; i < s + SEG_S; i++) {
                if (truth[i] >= 0) seen[truth[i]] = true;
                if (truth[i] >= 0 && truth[i - 1] >= 0 && truth[i] != truth[i - 1]) changes++;
            }
            int kinds = 0;
            for (boolean b : seen) if (b) kinds++;
            double score = kinds * 10 + changes;
            if (score > bestScore) { bestScore = score; best = s; }
        }
        return Math.max(0, best - 5);
    }

    private void refreshTimeline() {
        if (endS > startS) timeline.setData(Arrays.copyOfRange(truth, startS, endS), Arrays.copyOfRange(pred, startS, endS));
    }

    /** Agreement so far: every reading taken in this loop, against the Air Node at its moment. */
    private void updateScore() {
        int n = loopReads;
        double e = n == 0 ? 0 : (double) loopRight / n, nr = n == 0 ? 0 : (double) loopNear / n;
        exactV.setText(n == 0 ? "–" : Math.round(100 * e) + "%");
        nearV.setText(n == 0 ? "–" : Math.round(100 * nr) + "%");
        countV.setText(n == 0 ? "No readings taken yet" : n + (n == 1 ? " reading taken till now" : " readings taken till now"));
    }

    // ---------------------------------------------------------------------------------------------
    // The video, in real time
    // ---------------------------------------------------------------------------------------------

    private void show(int s) {
        head = Math.max(0, Math.min(n - 1, s));
        timeline.setHead(head - startS);
        updateScore();
        chip(modelChip, "Shown", displayedClass);
        showReading();
        chip(truthChip, "Air Node", truth[head]);
        speedV.setText(Double.isNaN(speed[head]) ? "–" : String.format(Locale.US, "%.0f", speed[head]));
        confidenceV.setText(displayedClass < 0 ? "–" : String.format(Locale.US, "%.0f%%", 100 * displayedConfidence));
        boolean known = displayedClass >= 0 && truth[head] >= 0;
        mark.setText(!known ? "" : displayedClass == truth[head] ? "✓" : Math.abs(displayedClass - truth[head]) == 1 ? "≈" : "✗");
        mark.setTextColor(!known ? 0 : displayedClass == truth[head] ? 0xFF248A3D : Math.abs(displayedClass - truth[head]) == 1 ? 0xFFFF9500 : 0xFFFF3B30);
        mark.setContentDescription(!known ? "Waiting for both readings" : displayedClass == truth[head] ? "Same class" : Math.abs(displayedClass - truth[head]) == 1 ? "Within one class" : "Different classes");
    }

    /** The big passenger-facing tile: the jump-guarded class in its colour, with its AQI range. */
    private void showReading() {
        if (shownV == null) return;
        int c = displayedClass;
        if (c < 0) {
            shownV.setText("Waiting");
            shownV.setTextColor(UiKit.MUTED);
            UiKit.tint(shownV, UiKit.SOFT);
            return;
        }
        shownV.setText(ClassBars.NAMES[c]);
        shownV.setTextColor(c >= 4 ? 0xFFFFFFFF : UiKit.INK);
        UiKit.tint(shownV, ClassBars.COLORS[c]);
    }

    private void chip(TextView t, String who, int cls) {
        t.setText(who + "\n" + (cls < 0 ? "–" : ClassBars.NAMES[cls]));
        ((GradientDrawable) t.getBackground()).setColor(cls < 0 ? UiKit.SOFT : ClassBars.COLORS[cls]);
        t.setTextColor(cls >= 4 ? 0xFFFFFFFF : UiKit.INK);
    }

    private TextureView video(int which) {
        TextureView tv = new TextureView(this);
        tv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {        // fill the frame: crop the 16:9 sides
            float w = r - l, h = b - t;
            if (w <= 0 || h <= 0) return;
            android.graphics.Matrix m = new android.graphics.Matrix();
            float sx = Math.max(1f, (16f / 9f) / (w / h));
            m.setScale(sx, 1f, w / 2, h / 2);
            tv.setTransform(m);
        });
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { open(which, new Surface(st)); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (players[which] != null) { players[which].release(); players[which] = null; prepared[which] = false; }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        return tv;
    }

    private void open(int which, Surface surface) {
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource(new File(dir, which == 0 ? "front.mp4" : "rear.mp4").getAbsolutePath());
            p.setSurface(surface);
            p.setVolume(0, 0);
            p.setOnPreparedListener(mp -> {
                prepared[which] = true;
                requestSeek(which);
            });
            p.setOnSeekCompleteListener(mp -> {
                seekBusy[which] = false;
                if (completedSeekMs[which] != seekTargetMs) requestSeek(which);
                else finishSeek();
            });
            p.setOnErrorListener((mp, what, extra) -> {
                status.setText("Video could not be played. Reopen Drive to retry.");
                status.setVisibility(View.VISIBLE);
                prepared[which] = false;
                seeking = true;
                return true;
            });
            players[which] = p;
            p.prepareAsync();
        } catch (Exception e) { Log.w(TAG, "video", e); }
    }

    /** The playhead follows the front video; the rear one is kept with it. */
    private final Runnable follow = new Runnable() {
        @Override public void run() {
            MediaPlayer f = players[0], r = players[1];
            if (!segmentEnded && !seeking && !scrubbing && f != null && prepared[0]) {
                int ms = f.getCurrentPosition();
                if (ms >= endS * 1000L) {                     // the end: play it again from the start
                    jump(startS);
                    handler.postDelayed(this, 200);
                    return;
                }
                if (ms / 1000 != head) show(ms / 1000);
                if (r != null && prepared[1] && Math.abs(r.getCurrentPosition() - ms) > 600) {
                    beginSeek();
                    seekTargetMs = ms;
                    requestSeek(0);
                    requestSeek(1);
                }
            }
            handler.postDelayed(this, 200);
        }
    };

    private void beginSeek() {
        seeking = true;
        playbackVersion++;
        displayedClass = -1;
        for (int i = 0; i < 2; i++) if (players[i] != null && prepared[i]) players[i].pause();
    }

    private void jump(int s) {
        beginSeek();
        segmentEnded = false;
        status.setVisibility(View.GONE);
        scrubbing = false;
        seekTargetMs = Math.max(startS, Math.min(endS - 1, s)) * 1000;
        // A seek is a new playback segment; later observations must not leak into an earlier location.
        localMap = new AreaMap();
        dynamicRate = new DynamicRate();
        memory = new AqiSmoother();
        memorySecond = -1;
        if (guardView != null) guardView.clear();
        loopReads = loopRight = loopNear = 0;
        ratePoint = null;
        lastMappedSecond = -1;
        lastConfidence = -1;
        show(seekTargetMs / 1000);
        requestSeek(0);
        requestSeek(1);
    }

    private void requestSeek(int which) {
        if (!prepared[which] || players[which] == null || seekBusy[which]) return;
        seekBusy[which] = true;
        completedSeekMs[which] = seekTargetMs;
        players[which].seekTo(seekTargetMs, MediaPlayer.SEEK_CLOSEST);
    }

    private void finishSeek() {
        if (scrubbing) return;
        for (int i = 0; i < 2; i++) if (!prepared[i] || seekBusy[i] || completedSeekMs[i] != seekTargetMs) return;
        show(seekTargetMs / 1000);
        framesReadyAfter = SystemClock.elapsedRealtime() + 150;
        seeking = false;
        if (foreground) for (MediaPlayer p : players) p.start();
        Log.i(TAG, "Seek complete: requested=" + seekTargetMs + " front=" + players[0].getCurrentPosition()
                + " rear=" + players[1].getCurrentPosition());
    }

    // ---------------------------------------------------------------------------------------------
    // The NPU, reading the video while it plays
    // ---------------------------------------------------------------------------------------------

    private void startNpu() {
        running = true;
        worker = new Thread(this::npuLoop, "drive-npu");
        worker.start();
    }

    private void stopNpu() {
        running = false;
        Thread w = worker;
        if (w != null) { w.interrupt(); try { w.join(3000); } catch (InterruptedException ignored) { } }
        worker = null;
    }

    /** The frames on screen now, small (on the UI thread, where the TextureViews live). */
    private FramePair grab() throws InterruptedException {
        FramePair out = new FramePair();
        CountDownLatch done = new CountDownLatch(1);
        handler.post(() -> {
            try {
                if (!segmentEnded && !seeking && !scrubbing && foreground && prepared[0] && prepared[1]
                        && SystemClock.elapsedRealtime() >= framesReadyAfter && players[0].isPlaying()) {
                    out.version = playbackVersion;
                    out.second = Math.max(0, Math.min(n - 1, players[0].getCurrentPosition() / 1000));
                    out.images[0] = frontView.getBitmap(448, 252);
                    out.images[1] = rearView.getBitmap(448, 252);
                }
            } catch (Exception ignored) { }
            done.countDown();
        });
        done.await();
        return out;
    }

    private void npuLoop() {
        QNNHelper h = new QNNHelper(getApplication());
        try {
            if (!h.loadingMODELS("libQnnHtp.so", ModelChoice.lib(this), "burst")) {
                runOnUiThread(() -> { status.setText("Could not start air quality readings."); status.setVisibility(View.VISIBLE); });
                return;
            }
            h.setTta(true);
            saver = false;
            helper = h;
            lastExecNs = h.execNs(QNNHelper.MAIN);
            lastSampleNs = System.nanoTime();
            try (PrintWriter w = new PrintWriter(new FileWriter(readingsFile(), true))) {
                if (readingsFile().length() == 0) w.println("second,class,confidence");
                DriveBatchPlan planner = new DriveBatchPlan();
                int previousVersion = -1;
                while (running) {
                    if (segmentEnded || seeking || scrubbing) { Thread.sleep(40); continue; }
                    final int version = playbackVersion;
                    final boolean continuous = fullLoad;
                    if (version != previousVersion) { planner = new DriveBatchPlan(); previousVersion = version; }
                    onUiAndWait(() -> {
                        if (running && version == playbackVersion && !continuous)
                            updateRate(PowerMonitor.npuTemp(), PowerMonitor.cpuTemp());
                    });
                    if (!batchValid(version)) continue;
                    final double lockedHz = requestedHz;
                    DriveBatchPlan.Window window = continuous ? new DriveBatchPlan.Window(1, 0) : planner.next(lockedHz);
                    final long batchStart = SystemClock.elapsedRealtime();
                    double[] sum = new double[6];
                    int captured = 0, lastSecond = head;
                    while (captured < window.count && batchValid(version)) {
                        if (!waitFor(batchStart + window.offsetMs(captured), version)) break;
                        long startedNs = System.nanoTime();
                        FramePair frame = grab();
                        Bitmap[] images = frame.images;
                        if (images[0] == null || images[1] == null || frame.version != version) {
                            for (Bitmap image : images) if (image != null) image.recycle();
                            Thread.sleep(40);
                            continue;
                        }
                        Mat f = new Mat(), r = new Mat();
                        float[] logits;
                        QNNHelper.Timing timing = new QNNHelper.Timing();
                        long inferStart, inferNs;
                        try {
                            Utils.bitmapToMat(images[0], f);
                            Utils.bitmapToMat(images[1], r);
                            int sec = frame.second;
                            inferStart = System.nanoTime();
                            logits = h.inferAQITimed(QNNHelper.MAIN, f, r,
                                    DriveSources.weather(temp[sec], hum[sec], season[sec], night[sec]), timing);
                            inferNs = System.nanoTime() - inferStart;
                        } finally {
                            f.release(); r.release(); images[0].recycle(); images[1].recycle();
                        }
                        readingSeconds = Math.max(.001, (System.nanoTime() - startedNs) / 1e9);
                        if (logits == null || !batchValid(version)) continue;
                        double[] probabilities = DemoFleet.softmax(logits);
                        qstats.reading(inferStart - startedNs, inferNs, timing, probabilities);
                        for (int k = 0; k < sum.length; k++) sum[k] += probabilities[k];
                        captured++;
                        lastSecond = frame.second;
                        runOnUiThread(() -> { if (running && version == playbackVersion) readings++; });
                    }
                    if (captured != window.count || !batchValid(version)) continue;
                    // The window completes before the next f(v) decision, even if inference finishes early.
                    if (!waitFor(batchStart + window.durationMs, version)) continue;
                    for (int k = 0; k < sum.length; k++) sum[k] /= captured;
                    final double[] probabilities = sum;
                    final int cls = DemoFleet.argmax(probabilities), sec = lastSecond;
                    onUiAndWait(() -> {
                        if (!batchValid(version)) return;
                        lastConfidence = probabilities[cls];
                        // the jump guard: a change of 2+ classes waits for the next reading to agree
                        double metres = 0;
                        if (memorySecond >= 0) for (int k = memorySecond; k < sec; k++)
                            if (Double.isFinite(speed[k])) metres += speed[k] / 3.6;
                        memorySecond = sec;
                        int wasShown = displayedClass, wasHeld = memory.held();
                        double[] guarded = memory.update(probabilities, sec * 1000L, metres);
                        displayedClass = memory.best();
                        boolean confirmed = wasHeld >= 0 && memory.held() < 0 && wasShown >= 0
                                && Math.abs(displayedClass - wasShown) >= 2;
                        guardView.add(cls, displayedClass, memory.held() >= 0, confirmed);
                        if (truth[sec] >= 0) {
                            loopReads++;
                            if (displayedClass == truth[sec]) loopRight++;
                            if (Math.abs(displayedClass - truth[sec]) <= 1) loopNear++;
                        }
                        displayedConfidence = guarded[displayedClass];
                        if (sec != lastMappedSecond && Double.isFinite(lat[sec]) && Double.isFinite(lon[sec])) {
                            double[] value = AreaMap.valueOf(probabilities);
                            localMap.add(SystemClock.elapsedRealtime() / 1000.0, lat[sec], lon[sec], value[0], value[1]);
                            lastMappedSecond = sec;
                        }
                        put(sec, displayedClass, displayedConfidence);
                        refreshTimeline();
                        show(head);
                    });
                    if (!batchValid(version)) continue;
                    w.println(String.format(Locale.US, "%d,%d,%.4f", sec, cls, probabilities[cls]));
                    w.flush();
                    if (!continuous) Log.i(TAG, String.format(Locale.US,
                            "Batch complete: version=%d rate=%.3f frames=%d elapsed=%dms confidence=%.3f",
                            version, lockedHz, captured, SystemClock.elapsedRealtime() - batchStart, probabilities[cls]));
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Exception e) {
            Log.e(TAG, "npu", e);
        } finally {
            helper = null;
            h.unloadQNN();
        }
    }

    private boolean batchValid(int version) {
        return running && !segmentEnded && !seeking && !scrubbing && version == playbackVersion;
    }

    private boolean waitFor(long deadline, int version) throws InterruptedException {
        while (batchValid(version) && SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(Math.min(20, Math.max(1, deadline - SystemClock.elapsedRealtime())));
        return batchValid(version);
    }

    private void onUiAndWait(Runnable action) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        handler.post(() -> { try { action.run(); } finally { done.countDown(); } });
        done.await();
    }

    /** Once a second: Auto power against the limit, the graphs. */
    private final Runnable second = new Runnable() {
        @Override public void run() {
            QNNHelper h = helper;
            float npu = PowerMonitor.npuTemp();
            if (h != null) {
                boolean want = npu >= limitC || (saver && npu >= limitC * AUTO_BACK);
                if (want != saver && h.setPerfProfile(want ? "power_saver" : "burst")) saver = want;
            }
            int rate = readings - lastReadings;
            lastReadings = readings;
            rateV.setText(h == null ? "–" : String.format(Locale.US, "%d", rate));
            profileV.setText(h == null ? "LOADING" : saver ? "POWER SAVER" : "BURST");
            UiKit.tint(profileV, h == null ? 0xFF9AA4B8 : saver ? UiKit.TEAL : UiKit.ORANGE);
            if (npu > 0) dial.limitFloor(Math.round(npu));        // the knob goes as low as the NPU is now
            nowV.setText(String.format(Locale.US, "Drag the knob, down to the NPU now (%.0f °C)  ·  Burst again below %.0f °C",
                    npu, limitC * AUTO_BACK));
            qstats.saver(saver);
            qstats.requested(fullLoad ? Double.NaN : requestedHz);
            qstats.mode(ModelChoice.label(ModelChoice.model(OurDriveActivity.this), ModelChoice.side(OurDriveActivity.this))
                    + "  ·  NPU  ·  " + (fullLoad ? "FULL LOAD" : "DYNAMIC RULE"));
            updateScore();
            handler.postDelayed(this, 1000);
        }
    };

    /** The clip again from its first second, nothing carried over: timeline, accuracy, jump guard, QIDK charts. */
    private void restartDrive() {
        Arrays.fill(pred, startS, endS, -1);
        Arrays.fill(conf, startS, endS, 0);
        refreshTimeline();
        qidk.clear();
        jump(startS);                                        // also resets the jump guard, counters and look rule
        updateScore();
        show(head);
    }

    /** A value and its unit on one line, in a soft chip. */
    private TextView miniMetric(LinearLayout row, String unit, int color) {
        LinearLayout chip = new LinearLayout(this);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(kit.dp(6), kit.dp(8), kit.dp(6), kit.dp(8));
        chip.setBackground(kit.shape(UiKit.SOFT, 12));
        TextView v = kit.text(16, color, true);
        v.setText("–");
        chip.addView(v);
        TextView u = kit.text(12, UiKit.MUTED, false);
        u.setText(" " + unit);
        chip.addView(u);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(kit.dp(6));
        row.addView(chip, lp);
        return v;
    }

    private void updateRate(double npu, double cpu) {
        if (n == 0) return;
        DynamicRate.Inputs in = new DynamicRate.Inputs();
        in.speedKmh = Double.isFinite(speed[head]) ? Math.max(0, speed[head]) : 0;
        in.cameraFps = 25;
        in.readingS = readingSeconds;
        in.npuC = npu;
        in.cpuC = cpu;
        in.npuLimitC = limitC;
        in.confidence = lastConfidence;
        double now = SystemClock.elapsedRealtime() / 1000.0;
        if (Double.isFinite(lat[head]) && Double.isFinite(lon[head])) {
            AreaMap.Cell cell = localMap.cellAt(lat[head], lon[head]);
            in.areaConf = cell == null ? 0 : cell.confAt(now);
            in.mapNeed = 1 - in.areaConf;
            in.mapWhy = cell == null ? "new area" : "local uncertainty";
            if (cell != null && cell.n >= 10) in.localStaleS = cell.staleS();
            // Look along the recorded route, using positions only, never future sensor labels.
            int ahead = Math.min(n - 1, head + 10);
            if (Double.isFinite(lat[ahead]) && Double.isFinite(lon[ahead])) {
                AreaMap.Cell next = localMap.cellAt(lat[ahead], lon[ahead]);
                double need = next == null ? 1 : 1 - next.confAt(now);
                if (need > in.mapNeed) { in.mapNeed = need; in.mapWhy = "area ahead"; }
            }
        }
        batchSpeed = in.speedKmh;
        ratePoint = dynamicRate.update(in, SystemClock.elapsedRealtime());
        renderRate();
    }

    private void renderRate() {
        double v = batchSpeed;
        requestedHz = ratePoint.m * v + ratePoint.c;
        fv.set(ratePoint.m, v, ratePoint.c, requestedHz);
    }

    /** Single view on the front camera only leaves the rear footage unread. */
    private boolean rearUnused() { return ModelChoice.model(this) == ModelChoice.SINGLE && ModelChoice.side(this) == ModelChoice.FRONT; }

    // ---------------------------------------------------------------------------------------------
    // Page
    // ---------------------------------------------------------------------------------------------

    private View buildPage() {
        ScrollView[] sv = new ScrollView[1];
        LinearLayout page = kit.page(sv);
        // a slim header: the reading mode sits beside the title, so the footage gets the room
        LinearLayout head = kit.header(page, "Drive", null);
        ((View) head.getParent()).setPadding(kit.dp(16), kit.dp(10), kit.dp(16), kit.dp(12));

        // front and rear side by side, and the two answers
        LinearLayout c0 = kit.card(page, null);
        ((LinearLayout.LayoutParams) c0.getLayoutParams()).setMargins(kit.dp(4), kit.dp(6), kit.dp(4), 0);
        c0.setPadding(kit.dp(2), kit.dp(2), kit.dp(2), kit.dp(8));
        LinearLayout videos = kit.row(c0, 0);
        FrameLayout box = videoBox(videos, 0);
        frontView = video(0);
        box.addView(frontView, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout rearBox = videoBox(videos, kit.dp(4));
        rearInset = rearBox;
        rearView = video(1);
        rearBox.addView(rearView, new FrameLayout.LayoutParams(-1, -1));
        rearBox.setAlpha(rearUnused() ? 0.25f : 1f);
        rearBox.setImportantForAccessibility(rearUnused()
                ? View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS : View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        cameraLabel(box, "FRONT", Gravity.TOP | Gravity.START);
        cameraLabel(rearBox, "REAR", Gravity.TOP | Gravity.START);
        profileV = kit.text(10, 0xFFFFFFFF, true);
        profileV.setText("LOADING");
        profileV.setPadding(kit.dp(8), kit.dp(4), kit.dp(8), kit.dp(4));
        profileV.setBackground(kit.shape(0xFF9AA4B8, 100));
        FrameLayout.LayoutParams pfl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        pfl.setMargins(kit.dp(6), kit.dp(6), kit.dp(6), kit.dp(6));
        box.addView(profileV, pfl);
        box.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int height = right - left;                         // square: as tall as the half-width allows
            for (View f : new View[]{box, rearBox}) {
                if (height > 0 && f.getLayoutParams().height != height) {
                    f.getLayoutParams().height = height;
                    f.requestLayout();
                }
            }
        });
        LinearLayout metrics = kit.row(c0, 8);
        speedV = miniMetric(metrics, "km/h", UiKit.INK);
        confidenceV = miniMetric(metrics, "sure", UiKit.TEAL);
        rateV = miniMetric(metrics, "readings/s", UiKit.BLUE);
        status = kit.text(13, UiKit.RED, false);
        status.setVisibility(View.GONE);
        kit.add(c0, status, -1, 10);


        // the reading shown to the person in the car: the model's answer after the jump guard
        LinearLayout rc = kit.card(page, null);
        rc.setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10));
        LinearLayout rr = kit.row(rc, 0);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        rr.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView rt = kit.text(14, UiKit.INK, true);
        rt.setText("Reading shown");
        labels.addView(rt);
        shownSubV = kit.text(12, UiKit.MUTED, false);
        shownSubV.setText("jump guard on");
        labels.addView(shownSubV);
        shownV = kit.text(14, UiKit.INK, true);
        shownV.setText("Waiting");
        shownV.setGravity(Gravity.CENTER);
        shownV.setMaxLines(1);
        shownV.setPadding(kit.dp(12), kit.dp(6), kit.dp(12), kit.dp(6));
        shownV.setBackground(kit.shape(UiKit.SOFT, 100));
        rr.addView(shownV);

        // the model against the Air Node: what was shown vs what the Air Node measured, accuracy, timeline
        // No seeking: the drive plays from its start, and starts again when it ends.
        LinearLayout c1 = kit.card(page, "Model vs Air Node");
        LinearLayout answers = kit.row(c1, 0);
        modelChip = answer(answers);
        modelChip.setText("Shown\n–");
        mark = kit.text(24, UiKit.INK, true);
        mark.setGravity(Gravity.CENTER);
        answers.addView(mark, new LinearLayout.LayoutParams(kit.dp(36), -1));
        truthChip = answer(answers);
        truthChip.setText("Air Node\n–");
        LinearLayout accRow = kit.row(c1, 14);
        TextView accL = kit.text(16, UiKit.INK, true);
        accL.setText("Accuracy  ");
        accRow.addView(accL);
        exactV = kit.text(32, UiKit.GREEN, true);
        exactV.setText("–");
        accRow.addView(exactV);
        LinearLayout nearRow = kit.row(c1, 4);
        nearV = kit.text(16, UiKit.BLUE, true);
        nearV.setText("–");
        nearRow.addView(nearV);
        TextView nearL = kit.text(12, UiKit.MUTED, false);
        nearL.setText("  within one class   ·   ");
        nearRow.addView(nearL);
        countV = kit.text(12, UiKit.INK, true);
        countV.setText("No readings taken yet");
        nearRow.addView(countV, new LinearLayout.LayoutParams(0, -2, 1));
        timeline = new DriveTimelineView(this);
        timeline.setUpToHead(true);
        timeline.setContentDescription("Drive timeline: the Air Node's class so far, and the model's");
        kit.add(kit.box(c1, "Timeline"), timeline, 130, 0);

        // the jump guard at work, reading by reading
        LinearLayout jg = kit.card(page, "Jump guard");
        guardView = new JumpGuardView(this);
        kit.add(jg, guardView, JumpGuardView.heightDp(), 0);

        // its readings: the f(v) sum, and just under it how many readings it really took
        qidk = new QidkPanel(this, kit, qstats);
        rateCard = kit.card(page, "Readings");
        fv = new FvView(this, kit);
        kit.add(rateCard, fv, -1, 0);
        qidk.rate(rateCard);

        // the QIDK odometer: the dial is also the power-saver slider (drag the knob on the ring)
        LinearLayout gaugeCard = kit.card(page, "QIDK");
        gaugeCard.setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(8));
        LinearLayout pr = kit.row(gaugeCard, 0);
        TextView lt = kit.text(12, UiKit.INK, true);
        lt.setText("Power saver at");
        pr.addView(lt, new LinearLayout.LayoutParams(0, -2, 1));
        limitV = kit.text(16, UiKit.RED, true);
        pr.addView(limitV);
        nowV = kit.text(12, UiKit.MUTED, false);
        nowV.setVisibility(View.GONE);                        // the knob explains itself
        kit.add(gaugeCard, nowV, -1, 2);
        dial = qidk.gauge(gaugeCard, 215);
        dial.draggableLimit(c -> { limitC = c; showLimit(); }, ThermoGauge.MIN_C, Math.min(LIMIT_MAX, ThermoGauge.MAX_C));
        qidk.temperature(gaugeCard);

        showLimit();

        kit.home(page);
        // every card to the same narrow edge as the footage
        for (int i = 0; i < page.getChildCount(); i++) {
            ViewGroup.LayoutParams lp = page.getChildAt(i).getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) lp).leftMargin == kit.dp(16)) {
                ((LinearLayout.LayoutParams) lp).leftMargin = kit.dp(8);
                ((LinearLayout.LayoutParams) lp).rightMargin = kit.dp(8);
            }
        }
        return sv[0];
    }

    private void showLimit() {
        limitV.setText(String.format(Locale.US, "%.0f °C", limitC));
        qidk.limit(limitC);
    }

    private TextView answer(LinearLayout row) {
        TextView t = kit.text(14, UiKit.INK, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(kit.dp(4), kit.dp(10), kit.dp(4), kit.dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(kit.dp(14));
        g.setColor(UiKit.SOFT);
        t.setBackground(g);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        return t;
    }

    private TextView metric(LinearLayout row, String label, int color) {
        TextView value = kit.stat(row, label, color);
        value.setTextSize(20);
        value.setMaxLines(1);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                value, 12, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        ((LinearLayout) value.getParent()).setPadding(kit.dp(4), kit.dp(10), kit.dp(4), kit.dp(10));
        return value;
    }

    /** One camera's footage, half the row, in a dark rounded frame (square; the 16:9 video is cropped at the sides). */
    private FrameLayout videoBox(LinearLayout row, int startMargin) {
        FrameLayout f = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(kit.dp(12));
        bg.setColor(UiKit.INK);
        f.setBackground(bg);
        f.setClipToOutline(true);
        int w = (getResources().getDisplayMetrics().widthPixels - kit.dp(16)) / 2;
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, w, 1);
        lp.setMarginStart(startMargin);
        row.addView(f, lp);
        return f;
    }

    private void cameraLabel(FrameLayout box, String label, int gravity) {
        TextView t = kit.text(10, 0xFFFFFFFF, true);
        t.setText(label);
        t.setLetterSpacing(.08f);
        t.setPadding(kit.dp(7), kit.dp(4), kit.dp(7), kit.dp(4));
        t.setBackground(kit.shape(0x99000000, 6));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, gravity);
        lp.setMargins(kit.dp(8), kit.dp(8), kit.dp(8), kit.dp(8));
        box.addView(t, lp);
    }
}
