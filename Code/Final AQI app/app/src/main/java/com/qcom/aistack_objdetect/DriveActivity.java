package com.qcom.aistack_objdetect;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.slider.Slider;

import org.opencv.android.OpenCVLoader;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Drive mode: the screen of a unit mounted in a vehicle. It has no settings; it only shows what the system senses
 * and what it decided (see AutoController). At start it asks once where the frames come from:
 *   Pre-recorded drive   front.mp4 + rear.mp4 + drive.csv in <app files>/drive/ (see demo/make_drive_video.py)
 *   Live camera          the camera feed -> last 5 frames -> NPU (Nyquist rule); weather from the ESP32 on USB or the
 *                        internet; "Save dataset" stores a frame and a row of readings every second
 * For demonstrations, a long-press on the title shows a speed slider that replaces the vehicle speed.
 * For testing over adb:
 *   adb shell am start -n com.qcom.aistack_objdetect/.DriveActivity --es source video --ez demo true --ef speed 100
 *   ... --es source camera_test --ez test_sensor true --ez record true     (live pipeline without camera or ESP32)
 */
public class DriveActivity extends AppCompatActivity {

    // iOS system colours: Good green, Moderate yellow, Poor red
    // Good, Satisfactory, Moderate, Poor, Very Poor, Severe (iPhone Weather style)
    private static final int[] AQI_COLORS = {0xFF34C759, 0xFFA6D84A, 0xFFFFCC00, 0xFFFF9500, 0xFFFF3B30, 0xFFA2213E};
    // the same colours, darkened where they would be too light to read as text on white
    private static final int[] AQI_TEXT = {0xFF248A3D, 0xFF6B9A1E, 0xFFB58B00, 0xFFD97A00, 0xFFFF3B30, 0xFFA2213E};
    private static final int REQ_PERMS = 7;
    private static final long REDRAW_MS = 250;
    private static final int FLASH_GREEN = 0xFF34C759;

    private DriveSensors sensors;
    private DriveEngine engine;
    private DriveSources.Source source;
    private TextView status, chip, cameraFps, demoValue, videoClock;
    private MaterialCardView demoCard, videoCard;
    private View frontBox, rearBox;
    private VideoView frontVideo, rearVideo;
    private boolean videosStarted, finishShown;
    private final android.media.MediaPlayer[] players = new android.media.MediaPlayer[2];
    private double appliedPlayback = 1;
    private Slider playbackSlider;
    private TextView playbackValue;
    private Slider slider;
    private DriveGraph graph;
    private final Map<String, Row> decideRows = new LinkedHashMap<>();
    private LinearLayout cutoffRow;                        // Full load on Auto: the cutoff slider
    private float fullCutoffC = 90f;
    private android.widget.SeekBar cutoffBar;
    private int cutoffMinC;
    private Tile npuFpsTile, speedTile, busyTile, modeTile, framesTile, predTile, actualTile;
    private TextView npuTemp, cpuTemp, gpuTemp, verdict;
    private String forcedMode;                   // NPU power mode chosen in the dropdown, null = automatic
    private static final String[] MODE_NAMES = {"Auto", "Burst", "Power saver"};
    private static final String[] MODE_PROFILES = {null, "burst", "power_saver"};

    private long lastDraw;
    private int lastEvals = -1;
    private volatile boolean drawQueued;
    private volatile DriveEngine.State latest;
    private Intent pendingIntent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        // Mounted on the dashboard: nobody unlocks it, so show over the lock screen, wake the screen, keep it on
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        setContentView(R.layout.activity_drive);
        if (getSupportActionBar() != null) getSupportActionBar().hide();     // the page has its own title

        status = findViewById(R.id.drive_status);
        chip = findViewById(R.id.drive_chip);
        cameraFps = findViewById(R.id.camera_fps);
        demoCard = findViewById(R.id.demo_card);
        demoValue = findViewById(R.id.demo_value);
        slider = findViewById(R.id.demo_slider);
        graph = findViewById(R.id.drive_graph);
        videoCard = findViewById(R.id.video_card);
        videoClock = findViewById(R.id.video_clock);
        frontBox = findViewById(R.id.front_box);
        rearBox = findViewById(R.id.rear_box);
        frontVideo = findViewById(R.id.front_video);
        rearVideo = findViewById(R.id.rear_video);
        tint(chip, getColor(R.color.ios_green));
        chip.setVisibility(View.GONE);                         // no AUTO / DEMO badge: the subtitle says the rule

        LinearLayout decide = findViewById(R.id.decide_rows);
        for (String k : new String[]{"Current CPU threads active", "Time per evaluation"})
            decideRows.put(k, addRow(decide, k));
        buildTopPanel(findViewById(R.id.top_panel));
        buildAqiPanel(findViewById(R.id.aqi_panel));

        sensors = new DriveSensors(this);
        sensors.start();

        findViewById(R.id.drive_title).setOnLongClickListener(v -> { setDemo(!sensors.isDemo(), slider.getValue()); return true; });
        playbackSlider = findViewById(R.id.playback_slider);
        playbackValue = findViewById(R.id.playback_value);
        playbackSlider.addOnChangeListener((sl, value, fromUser) -> {
            playbackValue.setText(value <= 1.01 ? "×1 · real time" : String.format("×%.1f", value));
            if (engine != null) engine.setPlaybackSpeed(value);
        });
        slider.addOnChangeListener((s, value, fromUser) -> {
            demoValue.setText(String.format("%.0f km/h", value));
            if (sensors.isDemo()) sensors.setDemoSpeed((double) value);
        });
        // 16:9 video boxes
        findViewById(R.id.video_row).addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int h = Math.round(frontBox.getWidth() * 9f / 16f);
            for (View box : new View[]{frontBox, rearBox}) {
                ViewGroup.LayoutParams p = box.getLayoutParams();
                if (p.height != h && h > 0) { p.height = h; box.setLayoutParams(p); }
            }
        });

        HomeScreenActivity.npuModelChangedElsewhere = true;     // we load our own model on the NPU
        Intent i = getIntent();
        String chosen = i != null ? i.getStringExtra("source") : null;
        if (chosen == null && savedInstanceState != null) chosen = savedInstanceState.getString("source");   // recreated: carry on
        pendingIntent = i;
        if (chosen != null) startWith(chosen);
        else askSource();
    }

    /** At the end of the drive the results stay on the page; buttons under the title start the next one. */
    private void showFinished() {
        findViewById(R.id.finish_bar).setVisibility(View.VISIBLE);
        findViewById(R.id.btn_start_again).setOnClickListener(v -> reopen(chosenSource));   // counts, memory, graphs from zero
        findViewById(R.id.btn_change_rule).setOnClickListener(v -> reopen(null));
        findViewById(R.id.btn_home).setOnClickListener(v -> finish());
    }

    /** Opens drive mode again from scratch; with a source it starts that drive at once, without one it asks. */
    private void reopen(String which) {
        Intent again = new Intent(this, DriveActivity.class);
        if (which != null) again.putExtra("source", which);
        finish();
        startActivity(again);
        overridePendingTransition(0, 0);
    }

    /** Asked once when drive mode opens; after that nobody needs to touch it. */
    private void askSource() {
        File drive = new File(getExternalFilesDir(null), "drive");
        boolean haveVideo = new File(drive, "front.mp4").exists() && new File(drive, "rear.mp4").exists() && new File(drive, "drive.csv").exists();
        int cams = DriveSources.Camera.available(this);
        String[][] items = {
                {"video", "Speed rule", haveVideo ? "0.1 + v/90" : "video not found"},
                {"video_nyquist", "Nyquist rule", haveVideo ? "0.06 + v/335" : "video not found"},
                {"video_full", "Full load", haveVideo ? "NPU busy 100%" : "video not found"},
                {"camera", "Live camera", cams == 0 ? "no camera connected" : cams == 1 ? "1 camera · keeps the last 5 frames" : "front + rear · keeps the last 5 frames"}};
        // An iOS alert: centred bold title, short message, blue centred choices with thin lines between them
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("Choose a drive");
        title.setTextSize(17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(getColor(R.color.text_main));
        title.setGravity(android.view.Gravity.CENTER);
        title.setPadding(dp(16), dp(20), dp(16), dp(2));
        box.addView(title);
        TextView msg = new TextView(this);
        msg.setText("Both play the pre-recorded drive at 30 fps. Pick the rule that decides which frames the NPU evaluates.");
        msg.setTextSize(13);
        msg.setTextColor(getColor(R.color.text_main));
        msg.setGravity(android.view.Gravity.CENTER);
        msg.setPadding(dp(16), 0, dp(16), dp(18));
        title.setPadding(dp(16), dp(20), dp(16), dp(16));            // no message under the title
        AlertDialog[] dialog = new AlertDialog[1];
        for (String[] it : items) {
            View sep = new View(this);
            sep.setBackgroundColor(getColor(R.color.separator));
            box.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, getResources().getDimensionPixelSize(R.dimen.hairline)));
            TextView opt = new TextView(this);
            android.text.SpannableStringBuilder label = new android.text.SpannableStringBuilder(it[1]);
            if (it[2] != null) {                                       // the formula, small and grey on a second line
                int at = label.length();
                label.append("\n").append(it[2]);
                label.setSpan(new android.text.style.RelativeSizeSpan(0.75f), at, label.length(), 0);
                label.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.text_muted)), at, label.length(), 0);
            }
            opt.setText(label);
            opt.setTextSize(17);
            opt.setTextColor(getColor(R.color.ios_blue));
            opt.setGravity(android.view.Gravity.CENTER);
            opt.setMinHeight(dp(48));
            opt.setPadding(dp(16), dp(12), dp(16), dp(12));
            opt.setBackgroundResource(R.drawable.bg_row);
            opt.setOnClickListener(v -> { dialog[0].dismiss(); startWith(it[0]); });
            box.addView(opt);
        }
        // Home: back to the main screen without starting a drive (bold, like an iOS Cancel)
        View sep = new View(this);
        sep.setBackgroundColor(getColor(R.color.separator));
        box.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, getResources().getDimensionPixelSize(R.dimen.hairline)));
        TextView home = new TextView(this);
        home.setText("Home");
        home.setTextSize(17);
        home.setTypeface(Typeface.DEFAULT_BOLD);
        home.setTextColor(getColor(R.color.ios_blue));
        home.setGravity(android.view.Gravity.CENTER);
        home.setMinHeight(dp(48));
        home.setPadding(dp(16), dp(12), dp(16), dp(12));
        home.setBackgroundResource(R.drawable.bg_row);
        home.setOnClickListener(v -> { dialog[0].dismiss(); finish(); });
        box.addView(home);
        dialog[0] = new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setView(box)
                .setCancelable(false)
                .create();
        dialog[0].show();
        if (dialog[0].getWindow() != null) dialog[0].getWindow().setLayout(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private String chosenSource;
    private AutoController.Rule rule = AutoController.SPEED_RULE;

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (chosenSource != null) out.putString("source", chosenSource);
    }

    private void startWith(String which) {
        chosenSource = which;
        File drive = new File(getExternalFilesDir(null), "drive");
        // camera_test (adb only): the live pipeline with the recorded videos standing in for the cameras
        if ("camera".equals(which)) source = new DriveSources.Camera();
        else if ("camera_test".equals(which)) source = new DriveSources.Camera(drive);
        else source = new DriveSources.Video(drive);
        if (source instanceof DriveSources.Camera) ((DriveSources.Camera) source).sensors = sensors;
        rule = "video_nyquist".equals(which) || source instanceof DriveSources.Camera ? AutoController.NYQUIST_RULE
                : "video_full".equals(which) ? AutoController.FULL_RULE : AutoController.SPEED_RULE;

        // permissions are asked once; without location, speed comes from the drive file or the motion sensor
        java.util.List<String> need = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if ("camera".equals(which) && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.CAMERA);
        if (!need.isEmpty() && source instanceof DriveSources.Camera) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);     // the engine starts once they are answered
            return;
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
        startEngine();
    }

    private void startEngine() {
        if (engine != null) return;
        videoCard.setVisibility(source instanceof DriveSources.Video ? View.VISIBLE : View.GONE);
        if (source instanceof DriveSources.Camera) buildLiveCard((DriveSources.Camera) source);
        engine = new DriveEngine(this, sensors, source, s -> {
            latest = s;
            if (drawQueued) return;
            drawQueued = true;
            long delay = Math.max(0, REDRAW_MS - (SystemClock.uptimeMillis() - lastDraw));
            graph.postDelayed(() -> { drawQueued = false; lastDraw = SystemClock.uptimeMillis(); render(latest); }, delay);
        });
        engine.setPowerMode(forcedMode);
        engine.setRule(rule);
        engine.setFullCutoff(fullCutoffC);
        updateCutoffRow();
        engine.start();
        applyIntent(pendingIntent);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applyIntent(intent);
    }

    /** adb testing: --ez demo true|false, --ef speed <km/h>, --es test_profile burst */
    private void applyIntent(Intent i) {
        if (i == null) return;
        if (i.hasExtra("test_profile") && engine != null) engine.testProfileSwitch(i.getStringExtra("test_profile"));
        if (i.hasExtra("playback")) {                         // adb: --ef playback 4
            float p = Math.max(1, Math.min(10, Math.round(i.getFloatExtra("playback", 1) * 2) / 2f));
            playbackSlider.setValue(p);                          // the slider's listener tells the engine
        }
        if (i.hasExtra("full_cutoff") && cutoffBar != null)         // adb: --ef full_cutoff 75 (Full load's Auto limit)
            cutoffBar.setProgress((int) (i.getFloatExtra("full_cutoff", 90) - cutoffMinC));
        if (source instanceof DriveSources.Camera) {          // adb: --ez test_sensor true, --ez record true|false
            DriveSources.Camera cam = (DriveSources.Camera) source;
            if (i.hasExtra("test_sensor")) cam.sensorLink.setTestValues(i.getBooleanExtra("test_sensor", false));
            if (i.hasExtra("record")) setRecording(cam, i.getBooleanExtra("record", false));
        }
        if (i.hasExtra("speed")) slider.setValue(Math.max(0, Math.min(350, Math.round(i.getFloatExtra("speed", 0) / 10f) * 10f)));
        if (i.hasExtra("demo")) setDemo(i.getBooleanExtra("demo", false), slider.getValue());
        else if (i.hasExtra("speed") && sensors.isDemo()) sensors.setDemoSpeed((double) slider.getValue());
    }

    private void setDemo(boolean on, float kmh) {
        sensors.setDemoSpeed(on ? (double) kmh : null);
        int vis = on ? View.VISIBLE : View.GONE;
        demoCard.setVisibility(vis);
        findViewById(R.id.demo_header).setVisibility(vis);
        findViewById(R.id.demo_footer).setVisibility(vis);
        demoValue.setText(String.format("%.0f km/h", kmh));
        chip.setText(on ? "DEMO" : "AUTO");
        tint(chip, getColor(on ? R.color.ios_orange : R.color.ios_green));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERMS) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) sensors.startGps();
        startEngine();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (engine != null) engine.stop();
        if (sensors != null) sensors.stop();
        try { frontVideo.stopPlayback(); rearVideo.stopPlayback(); } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------------------------------------
    // Video: both videos play on the drive's clock, so they always show the photo the engine is on
    // ---------------------------------------------------------------------------------------------

    private void syncVideos(DriveEngine.State s) {
        if (!(source instanceof DriveSources.Video) || !s.ready || s.durationMs <= 0) return;
        if (s.finished) {                                                  // the drive plays once: freeze on its last frame
            frontVideo.pause();
            rearVideo.pause();
            videoClock.setText(String.format("%s / %s  ·  finished", mmss(s.durationMs), mmss(s.durationMs)));
            return;
        }
        long pos = (s.clockBaseMs + (long) ((System.currentTimeMillis() - s.clockAtMs) * s.playbackSpeed)) % s.durationMs;
        if (!videosStarted) {
            videosStarted = true;
            DriveSources.Video v = (DriveSources.Video) source;
            for (VideoView vv : new VideoView[]{frontVideo, rearVideo}) {
                final int idx = vv == frontVideo ? 0 : 1;
                vv.setOnPreparedListener(mp -> { mp.setLooping(false); mp.setVolume(0, 0); players[idx] = mp; applyPlayback(mp, s.playbackSpeed); });
            }
            frontVideo.setVideoURI(Uri.fromFile(v.front()));
            rearVideo.setVideoURI(Uri.fromFile(v.rear()));
            frontVideo.seekTo((int) pos);
            rearVideo.seekTo((int) pos);
            frontVideo.start();
            rearVideo.start();
            return;
        }
        for (VideoView vv : new VideoView[]{frontVideo, rearVideo}) {
            if (!vv.isPlaying()) continue;
            long drift = Math.abs(vv.getCurrentPosition() - pos);
            if (drift > 500 && drift < s.durationMs - 500) vv.seekTo((int) pos);
        }
        if (Math.abs(s.playbackSpeed - appliedPlayback) > 0.01) {          // the demo changed the playback speed
            for (android.media.MediaPlayer mp : players) if (mp != null) applyPlayback(mp, s.playbackSpeed);
            appliedPlayback = s.playbackSpeed;
        }
        videoClock.setText(String.format("%s / %s%s", mmss(pos), mmss(s.durationMs),
                s.playbackSpeed > 1.01 ? String.format("  ·  ×%.1f", s.playbackSpeed) : "  ·  real time"));
    }

    private static void applyPlayback(android.media.MediaPlayer mp, double speed) {
        try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed((float) speed)); } catch (Exception ignored) { }
    }

    /** The rounded frame around both videos turns green for a moment: the NPU just evaluated this photo. */
    private void flash() {
        for (View box : new View[]{frontBox, rearBox}) tintBox(box, FLASH_GREEN);
        frontBox.postDelayed(() -> { for (View box : new View[]{frontBox, rearBox}) tintBox(box, 0xFF000000); }, 220);
    }

    private static void tintBox(View box, int color) {
        if (box.getBackground() instanceof GradientDrawable) ((GradientDrawable) box.getBackground().mutate()).setColor(color);
    }

    private static String mmss(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    // ---------------------------------------------------------------------------------------------

    private void render(DriveEngine.State s) {
        if (s == null) return;
        if (s.finished && !finishShown) {
            finishShown = true;
            syncVideos(s);
            showFinished();
        }
        AutoController.Inputs in = s.in;
        status.setText(!s.ready ? s.status : s.rule.full ? "Full load:  NPU as fast as it can"
                : String.format("%s:  fps = %s + speed / %.0f", s.rule.name, trim(s.rule.minRateHz), s.rule.divisor()));
        syncVideos(s);
        if (s.evals != lastEvals) {
            if (lastEvals >= 0 && s.evals > lastEvals) flash();
            lastEvals = s.evals;
        }

        renderAqi(s);
        if (!s.ready) return;

        double looks = s.rule.full ? s.recentRate : s.rateHz;    // full load: the looks really done, last 2 s
        cameraFps.setText(String.format("Camera FPS = %.0f", s.sourceFps));
        setTile(npuFpsTile, String.format("%.2f", looks), " /s", null);
        setTile(speedTile, String.format("%.0f", s.vehicleKmh), " km/h", sensors.isDemo() ? "demo slider" : null);
        setTile(busyTile, String.format("%.1f", s.npuBusyPct), " %", null);
        modeTile.detail.setText(forcedMode == null ? "now " + profileName(s.profile) : "fixed by you");
        setTemp(npuTemp, in.npuC);
        setTemp(cpuTemp, in.cpuC);
        setTemp(gpuTemp, s.gpuC);
        set(decideRows, "Current CPU threads active", String.valueOf(s.loaders), null);
        set(decideRows, "Time per evaluation", String.format("%.0f ms", s.lastEvalMs), null);

        setTile(framesTile, String.valueOf(s.evals), "", null);
        if (source instanceof DriveSources.Camera) renderLive((DriveSources.Camera) source, s);
        graph.setData(s.history);
    }

    // ---------------------------------------------------------------------------------------------
    // Live camera: what the camera sees, the last-5-frames store, the ESP32 sensors and dataset collection
    // ---------------------------------------------------------------------------------------------

    private android.widget.ImageView liveFront, liveRear;
    private TextView liveBuffer, liveReading, liveSensor, liveDataset;
    private com.google.android.material.button.MaterialButton recordButton;

    private void buildLiveCard(DriveSources.Camera cam) {
        if (liveBuffer != null) return;
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getColor(R.color.card_bg));
        card.setRadius(dp(16));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(14));
        TextView head = new TextView(this);
        head.setText("LIVE CAMERA");
        head.setTextSize(11);
        head.setLetterSpacing(0.06f);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(getColor(R.color.text_muted));
        box.addView(head);
        LinearLayout views = new LinearLayout(this);
        views.setOrientation(LinearLayout.HORIZONTAL);
        liveFront = new android.widget.ImageView(this);
        liveRear = new android.widget.ImageView(this);
        for (android.widget.ImageView v : new android.widget.ImageView[]{liveFront, liveRear}) {
            v.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);     // the whole frame, so its orientation shows
            v.setBackgroundColor(0xFF000000);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(150), 1);
            if (v == liveRear) lp.setMarginStart(dp(8));
            views.addView(v, lp);
        }
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.topMargin = dp(8);
        box.addView(views, vp);
        // The picture must be level and wider than tall, like a dashcam's. Tap it to turn it for how the QIDK is mounted.
        android.content.SharedPreferences prefs = getSharedPreferences("live_camera", MODE_PRIVATE);
        cam.turns = prefs.getInt("turns", 0);
        views.setOnClickListener(v -> {
            cam.turns = (cam.turns + 1) % 4;
            prefs.edit().putInt("turns", cam.turns).apply();
        });
        TextView hint = liveLine(box);
        hint.setText("Tap the picture to turn it");
        hint.setTextSize(12);
        hint.setTextColor(getColor(R.color.text_muted));
        hint.setPadding(0, dp(4), 0, 0);
        liveBuffer = liveLine(box);
        liveReading = liveLine(box);
        liveSensor = liveLine(box);
        liveDataset = liveLine(box);
        recordButton = new com.google.android.material.button.MaterialButton(this);
        recordButton.setAllCaps(false);
        recordButton.setTextSize(16);
        recordButton.setCornerRadius(dp(12));
        recordButton.setOnClickListener(v -> setRecording(cam, !cam.recorder.isOn()));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        bp.topMargin = dp(10);
        box.addView(recordButton, bp);
        card.addView(box);
        ViewGroup parent = (ViewGroup) videoCard.getParent();
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(videoCard.getLayoutParams());
        parent.addView(card, parent.indexOfChild(videoCard) + 1, new LinearLayout.LayoutParams(lp));
        ((LinearLayout.LayoutParams) card.getLayoutParams()).topMargin = dp(10);
        showRecording(cam);
    }

    private TextView liveLine(LinearLayout box) {
        TextView t = new TextView(this);
        t.setTextSize(14);
        t.setTextColor(getColor(R.color.text_main));
        t.setPadding(0, dp(8), 0, 0);
        box.addView(t);
        return t;
    }

    private void setRecording(DriveSources.Camera cam, boolean on) {
        if (on) {
            String problem = cam.recorder.start(this);
            if (problem != null) android.widget.Toast.makeText(this, problem, android.widget.Toast.LENGTH_LONG).show();
        } else {
            cam.recorder.stop();
        }
        showRecording(cam);
    }

    private void showRecording(DriveSources.Camera cam) {
        if (recordButton == null) return;
        boolean on = cam.recorder.isOn();
        recordButton.setText(on ? "Stop saving" : "Save dataset");
        recordButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getColor(on ? R.color.ios_red : R.color.ios_blue)));
    }

    private long lastPreviewMs;

    private void renderLive(DriveSources.Camera cam, DriveEngine.State s) {
        if (liveBuffer == null) return;
        cam.predCat = s.smooth;
        cam.predConf = s.confidence;
        long now = SystemClock.uptimeMillis();
        if (now - lastPreviewMs >= 500) {                       // two previews a second are enough to see the road
            lastPreviewMs = now;
            android.graphics.Bitmap[] b = cam.previews(320);
            if (b != null) {
                liveFront.setImageBitmap(b[0]);
                liveRear.setVisibility(b[1] != null ? View.VISIBLE : View.GONE);
                if (b[1] != null) liveRear.setImageBitmap(b[1]);
            }
        }
        liveBuffer.setText(String.format("Frames:  %,d received  ·  %d kept  ·  %,d discarded", cam.ring.received(), cam.ring.size(), cam.ring.discarded()));
        liveReading.setText(s.liveLooks == 0 ? "Each reading:  best of the last 5 frames, 3 looks averaged"
                : String.format("Last reading:  %d looks averaged, each the best of 5 frames", s.liveLooks));
        SensorLink.Reading r = cam.sensorLink.fresh();
        DriveSources.Camera.Weather w = cam.weatherNow();
        if (r != null) {
            liveSensor.setText(String.format("%s:  %.1f °C  ·  %.0f %% humidity", cam.sensorLink.isTestValues() ? "Test values" : "ESP32", r.tempC, r.humPct)
                    + (r.hasPm() ? String.format("  ·  PM2.5 %.0f  ·  PM10 %.0f", r.pm25, r.pm10) : "  ·  no PM sensor"));
        } else {
            liveSensor.setText(cam.sensorLink.status() + "  ·  weather " + ("internet".equals(w.source)
                    ? String.format("from the internet: %.1f °C, %.0f %%", w.tempC, w.humPct) : "not known, using 28 °C, 50 %"));
        }
        if (cam.recorder.isOn()) liveDataset.setText(String.format("Saving:  %,d frames  ·  %s", cam.recorder.saved(), cam.recorder.folder()));
        else {
            String note = cam.recorder.note();
            liveDataset.setText(!note.isEmpty() ? note : cam.recorder.saved() > 0
                    ? String.format("Saved %,d frames in %s", cam.recorder.saved(), cam.recorder.folder()) : "Dataset:  not saving");
            showRecording(cam);                                // it may have stopped itself (storage full)
        }
    }

    private static String profileName(String p) {
        return "burst".equals(p) ? "Burst" : "power_saver".equals(p) ? "Power saver" : p;
    }

    private static String thermalName(int t) {
        String[] n = {"none", "light", "moderate", "severe", "critical", "emergency", "shutdown"};
        return t >= 0 && t < n.length ? n[t] : String.valueOf(t);
    }

    /** One table row: the value on the right, and a grey detail line under the label. */
    private static class Row {
        TextView value, detail;
    }

    /** An iOS table row: label on the left in black, value on the right in grey, thin line between rows. */
    private static class Tile { TextView value, detail; android.graphics.drawable.GradientDrawable bar; }

    private LinearLayout tileRow(LinearLayout parent) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (parent.getChildCount() > 0) lp.topMargin = dp(10);
        parent.addView(row, lp);
        return row;
    }

    /** A white rounded card with a coloured accent bar, a small caps label, a big value in `color` and a grey line. */
    private Tile addTile(LinearLayout row, String label, int color, int valueSp) { return addTile(row, label, color, valueSp, null); }

    private Tile addTile(LinearLayout row, String label, int color, int valueSp, View customValue) {
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getColor(R.color.card_bg));
        card.setRadius(dp(16));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.HORIZONTAL);
        View bar = new View(this);                                   // accent bar down the left edge
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(2));
        bar.setBackground(g);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT);
        bp.setMargins(dp(10), dp(14), 0, dp(14));
        outer.addView(bar, bp);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(12), dp(14), dp(12));
        outer.addView(box, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView k = new TextView(this), v = new TextView(this), d = new TextView(this);
        k.setText(label);
        k.setTextSize(11);
        k.setLetterSpacing(0.06f);
        k.setTypeface(Typeface.DEFAULT_BOLD);
        k.setTextColor(getColor(R.color.text_muted));
        v.setTextSize(valueSp);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setTextColor(color);
        v.setMaxLines(1);
        v.setText("–");
        v.setAutoSizeTextTypeUniformWithConfiguration(12, valueSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);   // long words shrink to fit
        d.setTextSize(12);
        d.setTextColor(getColor(R.color.text_muted));
        d.setMaxLines(2);
        d.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(k);
        if (customValue != null) box.addView(customValue);
        else box.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(valueSp + 14)));
        box.addView(d);
        card.addView(outer);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);   // same height in a row
        if (row.getChildCount() > 0) lp.setMarginStart(dp(10));
        row.addView(card, lp);
        Tile t = new Tile();
        t.value = v;
        t.detail = d;
        t.bar = g;
        return t;
    }

    /** The cutoff slider shows only for Full load on Auto. */
    private void updateCutoffRow() {
        if (cutoffRow != null) cutoffRow.setVisibility(rule != null && rule.full && forcedMode == null ? View.VISIBLE : View.GONE);
    }

    /** Top: NPU FPS + vehicle speed, NPU busy + NPU power mode (with its dropdown), then the three temperatures. */
    private void buildTopPanel(LinearLayout panel) {
        LinearLayout r1 = tileRow(panel), r2 = tileRow(panel);
        npuFpsTile = addTile(r1, "NPU FPS", getColor(R.color.ok_green), 32);
        speedTile = addTile(r1, "VEHICLE SPEED", getColor(R.color.ios_orange), 32);
        busyTile = addTile(r2, "NPU BUSY", getColor(R.color.ios_blue), 26);
        android.widget.Spinner mode = new android.widget.Spinner(this, android.widget.Spinner.MODE_DROPDOWN);
        mode.setBackground(null);
        mode.setPopupBackgroundResource(R.drawable.bg_popup);
        android.widget.ArrayAdapter<String> modes = new android.widget.ArrayAdapter<>(this, R.layout.spinner_item_big, MODE_NAMES);
        modes.setDropDownViewResource(R.layout.spinner_dropdown_item);
        mode.setAdapter(modes);
        mode.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> p, View v, int pos, long id) {
                forcedMode = MODE_PROFILES[pos];
                if (engine != null) engine.setPowerMode(forcedMode);
                updateCutoffRow();
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> p) { }
        });
        modeTile = addTile(r2, "NPU POWER MODE  ▾", getColor(R.color.ios_indigo), 26, mode);
        framesTile = addTile(tileRow(panel), "FRAMES EVALUATED BY THE NPU", getColor(R.color.ok_green), 26);

        // Full load on Auto: where Burst gives way to Power saver, from the NPU's temperature now up to 100 °C
        cutoffRow = tileRow(panel);
        cutoffRow.setVisibility(View.GONE);
        LinearLayout cutoffBox = new LinearLayout(this);
        cutoffBox.setOrientation(LinearLayout.VERTICAL);
        TextView cutoffValue = new TextView(this);
        cutoffValue.setTextSize(26);
        cutoffValue.setTypeface(Typeface.DEFAULT_BOLD);
        cutoffValue.setTextColor(getColor(R.color.ios_red));
        cutoffBar = new android.widget.SeekBar(this);
        cutoffBox.addView(cutoffValue);
        cutoffBox.addView(cutoffBar);
        Tile cutoffTile = addTile(cutoffRow, "POWER SAVER AT", getColor(R.color.ios_red), 26, cutoffBox);
        float nowC = PowerMonitor.npuTemp();
        int minC = (int) Math.min(99, Math.ceil(nowC > 0 ? nowC : 40));
        cutoffMinC = minC;
        fullCutoffC = Math.max(minC, fullCutoffC);
        cutoffBar.setMax(100 - minC);
        cutoffBar.setProgress((int) (fullCutoffC - minC));
        cutoffValue.setText(String.format("%.0f °C", fullCutoffC));
        cutoffTile.detail.setText(String.format("NPU now %.1f °C · max 100 °C", nowC));
        cutoffBar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar b, int progress, boolean fromUser) {
                fullCutoffC = minC + progress;
                cutoffValue.setText(String.format("%.0f °C", fullCutoffC));
                if (engine != null) engine.setFullCutoff(fullCutoffC);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar b) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar b) { }
        });

        // Temperatures: one card, three columns
        MaterialCardView card = new MaterialCardView(this);
        card.setCardBackgroundColor(getColor(R.color.card_bg));
        card.setRadius(dp(16));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(14));
        TextView head = new TextView(this);
        head.setText("TEMPERATURE");
        head.setTextSize(11);
        head.setLetterSpacing(0.06f);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(getColor(R.color.text_muted));
        box.addView(head);
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] vals = new TextView[3];
        String[] names = {"NPU", "CPU", "GPU"};
        for (int i = 0; i < 3; i++) {
            if (i > 0) {
                View sep = new View(this);
                sep.setBackgroundColor(getColor(R.color.separator));
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(getResources().getDimensionPixelSize(R.dimen.hairline), LinearLayout.LayoutParams.MATCH_PARENT);
                sp.setMargins(dp(4), dp(8), dp(4), dp(2));
                cols.addView(sep, sp);
            }
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            TextView v = new TextView(this), n = new TextView(this);
            v.setTextSize(24);
            v.setTypeface(Typeface.DEFAULT_BOLD);
            v.setText("–");
            v.setMaxLines(1);
            v.setGravity(android.view.Gravity.CENTER);
            v.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            n.setText(names[i]);
            n.setTextSize(12);
            n.setTextColor(getColor(R.color.text_muted));
            col.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(36)));
            col.addView(n);
            cols.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            vals[i] = v;
        }
        box.addView(cols);
        card.addView(box);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        panel.addView(card, lp);
        npuTemp = vals[0];
        cpuTemp = vals[1];
        gpuTemp = vals[2];
    }

    /** 0.1 -> "0.1", 0.06 -> "0.06" (no trailing zeros). */
    private static String trim(double x) { return new java.math.BigDecimal(x).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }

    /** A temperature in green (cool), orange (warm, 50 °C+) or red (hot, 70 °C+). */
    private void setTemp(TextView v, float c) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(String.format("%.2f", c));   // 2 decimals: small changes show
        int at = b.length();
        b.append(" °C");
        b.setSpan(new android.text.style.RelativeSizeSpan(0.5f), at, b.length(), 0);
        v.setText(b);
        v.setTextColor(getColor(c >= 70 ? R.color.ios_red : c >= 50 ? R.color.ios_orange : R.color.ok_green));
    }

    /** Air quality now: what the model predicts next to what the sensor measured, and whether they match. */
    private void buildAqiPanel(LinearLayout panel) {
        LinearLayout r = tileRow(panel);
        predTile = addTile(r, "PREDICTED", getColor(R.color.ios_gray), 24);
        actualTile = addTile(r, "ACTUAL (SENSOR)", getColor(R.color.ios_gray), 24);
        predTile.value.setText("Waiting");
        actualTile.value.setText("–");
        verdict = new TextView(this);
        verdict.setTextSize(16);
        verdict.setTypeface(Typeface.DEFAULT_BOLD);
        verdict.setGravity(android.view.Gravity.CENTER);
        verdict.setPadding(dp(12), dp(10), dp(12), dp(10));
        verdict.setTextColor(getColor(R.color.text_muted));
        verdict.setText("Waiting for the first reading");
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(getColor(R.color.ios_fill));
        verdict.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        panel.addView(verdict, lp);
    }

    private void renderAqi(DriveEngine.State s) {
        if (s.smooth < 0) {
            predTile.detail.setText(s.status);
            return;
        }
        predTile.value.setText(AqiSmoother.NAMES[s.smooth]);
        predTile.value.setTextColor(AQI_TEXT[s.smooth]);
        predTile.bar.setColor(AQI_COLORS[s.smooth]);
        predTile.detail.setText(String.format("%.0f%% sure", 100 * s.confidence));
        if (s.truth >= 0) {
            actualTile.value.setText(AqiSmoother.NAMES[s.truth]);
            actualTile.value.setTextColor(AQI_TEXT[s.truth]);
            actualTile.bar.setColor(AQI_COLORS[s.truth]);
            actualTile.detail.setText("");
        } else {
            actualTile.value.setText("–");
            actualTile.detail.setText("no sensor reading");
        }
        android.graphics.drawable.GradientDrawable g = (android.graphics.drawable.GradientDrawable) verdict.getBackground();
        if (s.truth < 0) {
            verdict.setText("No sensor reading to compare");
            verdict.setTextColor(getColor(R.color.text_muted));
            g.setColor(getColor(R.color.ios_fill));
        } else if (s.truth == s.smooth) {
            verdict.setText("✓  Match");
            verdict.setTextColor(0xFFFFFFFF);
            g.setColor(getColor(R.color.ios_green));
        } else {
            int off = Math.abs(s.truth - s.smooth);
            verdict.setText("✗  Wrong · off by " + off + (off == 1 ? " category" : " categories"));
            verdict.setTextColor(0xFFFFFFFF);
            g.setColor(getColor(R.color.ios_red));
        }
    }

    /** Big number with a smaller grey unit after it. */
    private void setTile(Tile t, String number, String unit, String detail) {
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder(number);
        if (!unit.isEmpty()) {
            int at = b.length();
            b.append(unit);
            b.setSpan(new android.text.style.RelativeSizeSpan(0.5f), at, b.length(), 0);
            b.setSpan(new android.text.style.ForegroundColorSpan(getColor(R.color.text_muted)), at, b.length(), 0);
        }
        t.value.setText(b);
        t.detail.setText(detail);
        t.detail.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private Row addRow(LinearLayout parent, String label) {
        if (parent.getChildCount() > 0) {
            View sep = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    getResources().getDimensionPixelSize(R.dimen.hairline));
            lp.setMarginStart(dp(16));
            sep.setLayoutParams(lp);
            sep.setBackgroundColor(getColor(R.color.separator));
            parent.addView(sep);
        }
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView k = new TextView(this), d = new TextView(this), v = new TextView(this);
        k.setText(label);
        k.setTextSize(16);
        k.setTextColor(getColor(R.color.text_main));
        d.setTextSize(12);
        d.setTextColor(getColor(R.color.text_muted));
        d.setVisibility(View.GONE);
        left.addView(k);
        left.addView(d);
        v.setTextSize(16);
        v.setTextColor(getColor(R.color.text_muted));
        v.setGravity(android.view.Gravity.END);
        v.setMaxLines(1);
        v.setText("–");
        LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vp.setMarginStart(dp(12));
        row.addView(left, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(v, vp);
        parent.addView(row);
        Row r = new Row();
        r.value = v;
        r.detail = d;
        return r;
    }

    private static void set(Map<String, Row> rows, String key, String value, String detail) {
        Row r = rows.get(key);
        if (r == null) return;
        r.value.setText(value);
        r.detail.setText(detail == null ? "" : detail);
        r.detail.setVisibility(detail == null || detail.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private static String cap(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static void tint(TextView v, int color) {
        if (v.getBackground() instanceof GradientDrawable) ((GradientDrawable) v.getBackground().mutate()).setColor(color);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
