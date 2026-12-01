package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Benchmark: any of our models on the NPU, GPU or CPU. Three tasks:
 *   Run model     your own front / rear photo and weather
 *   Random image  a random test photo pair, with its true class
 *   Benchmark     all 1,977 test photo pairs, everything live as graphs
 * NPU power: Adaptive (Burst until the NPU reaches the limit set by the knob on the dial, then Power saver until it is
 * 5% under it), Full load (always Burst) or Power saver. The QIDK panel shows the board live on every task.
 * Every finished benchmark is added to bench_logs/benchmark_runs.csv.
 * adb: am start -n com.qcom.aistack_objdetect/.BenchmarkActivity [--ei model 0..4] [--ei side 0|1|2] [--ei power 0..2] [--ef limit 70]
 *      [--ei processor 0..2] [--ez autostart true]
 */
public class BenchmarkActivity extends AppCompatActivity {
    static { System.loadLibrary("objectdetectionYoloNas"); }

    private static final String[] PROCESSORS = {"NPU", "GPU", "CPU"};
    private static final String[] BACKENDS = {"libQnnHtp.so", "libQnnGpu.so", "libQnnCpu.so"};
    private static final String[] TASKS = {"Run model", "Random image", "Benchmark"};
    private static final String[] POWER = {"Adaptive", "Full load", "Power saver"};
    private static final float AUTO_BACK = 0.95f, LIMIT_MIN = 30, LIMIT_MAX = 100;     // the NPU's temperature now is the real floor
    private static final int PICK_FRONT = 1, PICK_REAR = 2;

    private UiKit ui;
    private ScrollView scroll;
    private TextView badge, start, go, limitV, nowV, verdict, timing, taskHint;
    private ThermoGauge dial;
    private final TextView[] proc = new TextView[3], power = new TextView[POWER.length], task = new TextView[3];
    private final TextView[] dayP = new TextView[2], seasonP = new TextView[3];
    private int benchModel = ModelChoice.TRANSFORMER_ML, benchSide = ModelChoice.FRONT;   // this page's own choice
    private final TextView[] modelPill = new TextView[ModelChoice.NAMES.length], sidePill = new TextView[3];
    private LinearLayout sideRow;
    private LinearLayout powerCard, limitRow, inputCard, resultCard, benchCards, processorCard;
    private final QidkStats qstats = new QidkStats();
    private QidkPanel qidk;
    private RingGauge accuracy, progress, sure;
    private TextView speed, perPhoto, time;
    private LinearLayout sparkBox, benchRateBox;                 // readings per second: live line (single runs) / whole-run graph (benchmark)
    private TextView benchRateNote;
    private ClassAccuracyChart classes;
    private ClassBars bars;
    private ImageView frontIv, rearIv;
    private EditText tempE, humE;
    private Bitmap frontBmp, rearBmp;
    private float limitC = 50;
    private int processor = 0, powerMode = 0, taskNow = 0, day = 0, season = 2, truth = -1;
    private volatile boolean running;
    private Thread worker;

    // the model kept loaded between single runs
    private QNNHelper helper;
    private String loadedKey = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        HomeScreenActivity.npuModelChangedElsewhere = true;
        ui = new UiKit(this);
        Intent in = getIntent();
        if (in != null && in.hasExtra("model"))
            { benchModel = Math.max(0, Math.min(ModelChoice.NAMES.length - 1, in.getIntExtra("model", 0))); benchSide = ModelChoice.clampSide(in.getIntExtra("side", 0)); }
        if (in != null) processor = Math.max(0, Math.min(2, in.getIntExtra("processor", 0)));
        setContentView(build());
        setProcessor(processor);
        if (in != null && in.hasExtra("limit")) limitC = in.getFloatExtra("limit", limitC);
        setPower(in == null ? 0 : Math.max(0, Math.min(2, in.getIntExtra("power", 0))));
        setTask(in != null && in.getBooleanExtra("autostart", false) ? 2 : Math.max(0, Math.min(2, in == null ? 0 : in.getIntExtra("task", 0))));
        if (in != null && in.getBooleanExtra("autostart", false)) start.post(this::begin);
    }

    @Override protected void onResume() {
        super.onResume();
        qidk.start();
    }

    @Override protected void onPause() {
        qidk.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        qidk.stop();
        super.onDestroy();
        running = false;
        if (worker != null) worker.interrupt();
        QNNHelper h = helper;
        helper = null;
        if (h != null) new Thread(h::unloadQNN, "bench-unload").start();
    }

    // ---------------------------------------------------------------------------------------------
    // The page
    // ---------------------------------------------------------------------------------------------

    private View build() {
        ScrollView[] s = new ScrollView[1];
        LinearLayout page = ui.page(s);
        scroll = s[0];
        page.setPadding(0, 0, 0, ui.dp(32));
        LinearLayout head = ui.header(page, "Benchmark", null);
        badge = ui.badge(head, "", 0x3325BDB0);
        badge.setVisibility(View.GONE);

        // which model to test: every one we trained, and for Single view which camera it reads
        LinearLayout cm = ui.card(page, "Model");
        LinearLayout m1 = ui.row(cm, 0), m2 = ui.row(cm, 8), m3 = ui.row(cm, 8);
        for (int k = 0; k < ModelChoice.NAMES.length; k++) {
            final int m = k;
            modelPill[k] = ui.pill(k == 0 || k == 1 ? (k == 0 ? m1 : m2) : m3, ModelChoice.NAMES[k], v -> setModel(m, benchSide));
            modelPill[k].setMaxLines(1);
            modelPill[k].setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(10));
            if (k >= 2) modelPill[k].setTextSize(13);         // three short names share the last row
        }
        sideRow = new LinearLayout(this);
        sideRow.setOrientation(LinearLayout.VERTICAL);
        ui.add(cm, sideRow, -1, 14);
        TextView sideLabel = ui.text(12, UiKit.MUTED, true);
        sideLabel.setText("Camera it reads");
        sideRow.addView(sideLabel);
        LinearLayout sr0 = ui.row(sideRow, 8);
        for (int k = 0; k < 3; k++) { final int sd = k; sidePill[k] = ui.pill(sr0, ModelChoice.SIDES[k], v -> setModel(ModelChoice.SINGLE, sd)); }
        showModel();

        LinearLayout ct = ui.card(page, "Task");
        LinearLayout tr = ui.row(ct, 0);
        LinearLayout tr2 = ui.row(ct, 8);
        for (int k = 0; k < TASKS.length; k++) { final int t = k; task[k] = ui.pill(k < 2 ? tr : tr2, TASKS[k], v -> setTask(t)); }
        taskHint = ui.text(12, UiKit.MUTED, false);
        ui.add(ct, taskHint, -1, 10);

        LinearLayout cp = ui.card(page, "Processor");
        processorCard = cp;
        LinearLayout pr = ui.row(cp, 0);
        for (int k = 0; k < 3; k++) { final int p = k; proc[k] = ui.pill(pr, PROCESSORS[k], v -> setProcessor(p)); }

        powerCard = new LinearLayout(this);
        powerCard.setOrientation(LinearLayout.VERTICAL);
        ui.add(cp, powerCard, -1, 14);
        TextView powerLabel = ui.text(12, UiKit.MUTED, true);
        powerLabel.setText("NPU power");
        powerCard.addView(powerLabel);
        LinearLayout pw = ui.row(powerCard, 8);
        for (int k = 0; k < POWER.length; k++) {
            final int p = k;
            power[k] = ui.pill(pw, POWER[k], v -> setPower(p));
            power[k].setMaxLines(1);
            power[k].setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));      // three labels share the row
        }

        // Run model / Random image
        inputCard = ui.card(page, "Photos & weather");
        LinearLayout ph = ui.row(inputCard, 0);
        frontIv = photoTile(ph, "Front", PICK_FRONT);
        rearIv = photoTile(ph, "Rear", PICK_REAR);
        LinearLayout wr = ui.row(inputCard, 16);
        tempE = number(wr, "Temperature °C");
        humE = number(wr, "Humidity %");
        LinearLayout dr = ui.row(inputCard, 12);
        String[] dn = {"Day", "Night"};
        for (int k = 0; k < 2; k++) { final int d = k; dayP[k] = ui.pill(dr, dn[k], v -> { day = d; showWeatherPills(); }); }
        LinearLayout sr = ui.row(inputCard, 8);
        String[] sn = {"Summer", "Winter", "Monsoon"};
        for (int k = 0; k < 3; k++) { final int x = k; seasonP[k] = ui.pill(sr, sn[k], v -> { season = x; showWeatherPills(); }); }
        showWeatherPills();

        go = ui.action(page, "Run model", UiKit.BLUE, v -> {
            if (running) return;
            if (taskNow == 2) begin();
            else if (taskNow == 1) randomImage();
            else runOnce();
        });
        ((LinearLayout.LayoutParams) go.getLayoutParams()).setMargins(ui.dp(16), ui.dp(12), ui.dp(16), 0);

        resultCard = ui.card(page, "Prediction");
        LinearLayout rr = ui.row(resultCard, 0);
        LinearLayout prediction = new LinearLayout(this);
        prediction.setOrientation(LinearLayout.VERTICAL);
        rr.addView(prediction, new LinearLayout.LayoutParams(0, -2, 1));
        TextView predictionLabel = ui.text(11, UiKit.MUTED, true);
        predictionLabel.setText("AQI CLASS");
        predictionLabel.setLetterSpacing(.08f);
        prediction.addView(predictionLabel);
        verdict = ui.text(21, UiKit.INK, true);
        verdict.setText("Ready to run");
        ui.add(prediction, verdict, -1, 8);
        sure = new RingGauge(this);
        sure.set(0, UiKit.BLUE, "–", "confidence");
        LinearLayout.LayoutParams confidenceLp = new LinearLayout.LayoutParams(ui.dp(104), ui.dp(104));
        confidenceLp.setMarginStart(ui.dp(12));
        rr.addView(sure, confidenceLp);
        timing = ui.text(12, UiKit.MUTED, false);
        timing.setText("Run a photo to see its predicted AQI class.");
        ui.add(resultCard, timing, -1, 10);
        TextView probabilityLabel = ui.text(12, UiKit.INK, true);
        probabilityLabel.setText("Class probabilities");
        ui.add(resultCard, probabilityLabel, -1, 18);
        bars = new ClassBars(this);
        ui.add(resultCard, bars, 192, 8);

        // Benchmark
        benchCards = new LinearLayout(this);
        benchCards.setOrientation(LinearLayout.VERTICAL);
        page.addView(benchCards, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout c1 = ui.card(benchCards, "Overview");
        LinearLayout rings = ui.row(c1, 0);
        accuracy = new RingGauge(this);
        progress = new RingGauge(this);
        rings.addView(accuracy, new LinearLayout.LayoutParams(0, ui.dp(148), 1));
        rings.addView(progress, new LinearLayout.LayoutParams(0, ui.dp(148), 1));
        accuracy.set(0, UiKit.TEAL, "–", "accuracy");
        progress.set(0, UiKit.BLUE, "0", "photos done");
        LinearLayout stats = ui.row(c1, 12);
        speed = ui.stat(stats, "photos/s", UiKit.BLUE);
        perPhoto = ui.stat(stats, "ms/photo", UiKit.TEAL);
        time = ui.stat(stats, "elapsed · s", UiKit.INK);
        start = ui.action(c1, "Start benchmark", UiKit.BLUE, v -> { if (!running) begin(); });
        start.setVisibility(View.GONE);

        LinearLayout cc = ui.card(benchCards, "Accuracy by AQI class");
        classes = new ClassAccuracyChart(this);
        ui.add(cc, classes, 200, 0);

        // the QIDK: power saver at (Adaptive only), the temperature dial with its knob, temperature and NPU load graphs
        LinearLayout qcard = ui.card(page, "QIDK");
        qidk = new QidkPanel(this, ui, qstats);
        limitRow = new LinearLayout(this);
        limitRow.setOrientation(LinearLayout.VERTICAL);
        limitRow.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        limitRow.setBackground(ui.shape(UiKit.SOFT, 14));
        ui.add(qcard, limitRow, -1, 0);
        LinearLayout lr = ui.row(limitRow, 0);
        TextView lt = ui.text(13, UiKit.INK, true);
        lt.setText("Power saver at");
        lr.addView(lt, new LinearLayout.LayoutParams(0, -2, 1));
        limitV = ui.text(20, UiKit.TEAL, true);
        lr.addView(limitV);
        nowV = ui.text(11, UiKit.MUTED, false);
        limitRow.addView(nowV);
        dial = qidk.gauge(qcard);
        dial.draggableLimit(c -> { limitC = c; showLimit(); }, LIMIT_MIN, LIMIT_MAX);   // drag the knob on the ring
        qidk.temperature(qcard);
        qidk.load(qcard);
        qidk.recording(false);                    // no graph draws until a run starts
        LinearLayout rcard = qidk.readings(page); // where the time goes + readings per second, nothing else
        sparkBox = qidk.rateBox();
        benchRateBox = ui.box(rcard, "Readings per second · whole benchmark");
        benchRateNote = ui.text(12, UiKit.MUTED, false);
        benchRateNote.setText("Drawn when the benchmark has finished.");
        ui.add(benchRateBox, benchRateNote, -1, 0);
        showLimit();
        showLimit();
        return s[0];
    }

    private ImageView photoTile(LinearLayout row, String hint, int request) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        TextView label = ui.text(12, UiKit.INK, true);
        label.setText(hint);
        tile.addView(label);
        FrameLayout f = new FrameLayout(this);
        GradientDrawable g = ui.shape(UiKit.SOFT, 14);
        g.setStroke(ui.dp(1), UiKit.LINE);
        f.setBackground(g);
        f.setClipToOutline(true);
        ui.add(tile, f, 112, 8);
        TextView t = ui.text(13, UiKit.BLUE, true);
        t.setText("＋ Add photo");
        t.setGravity(Gravity.CENTER);
        f.addView(t, new FrameLayout.LayoutParams(-1, -1));
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        f.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        tile.setContentDescription("Choose " + hint.toLowerCase(Locale.US) + " photo");
        tile.setOnClickListener(v -> {
            if (!running) startActivityForResult(new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI), request);
        });
        ui.feedback(tile);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(ui.dp(10));
        row.addView(tile, lp);
        return iv;
    }

    private EditText number(LinearLayout row, String hint) {
        LinearLayout field = new LinearLayout(this);
        field.setOrientation(LinearLayout.VERTICAL);
        TextView label = ui.text(12, UiKit.MUTED, true);
        label.setText(hint);
        field.addView(label);
        EditText e = new EditText(this);
        e.setHint("—");
        e.setContentDescription(hint);
        e.setTextSize(16);
        e.setTextColor(UiKit.INK);
        e.setHintTextColor(UiKit.MUTED);
        e.setSingleLine(true);
        e.setMinimumHeight(ui.dp(48));
        e.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        GradientDrawable background = ui.shape(UiKit.SOFT, 12);
        background.setStroke(ui.dp(1), UiKit.LINE);
        e.setBackground(background);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        ui.add(field, e, -1, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(ui.dp(10));
        row.addView(field, lp);
        return e;
    }

    private void showWeatherPills() {
        for (int k = 0; k < 2; k++) UiKit.pillOn(dayP[k], k == day, UiKit.BLUE);
        for (int k = 0; k < 3; k++) UiKit.pillOn(seasonP[k], k == season, UiKit.BLUE);
    }

    private void setModel(int m, int sd) {
        if (running) return;
        benchModel = m;
        benchSide = sd;
        showModel();
        if (limitV != null) showLimit();                 // the mode line names the model
    }

    private void showModel() {
        for (int k = 0; k < modelPill.length; k++) UiKit.pillOn(modelPill[k], k == benchModel, UiKit.BLUE);
        for (int k = 0; k < 3; k++) UiKit.pillOn(sidePill[k], k == benchSide, UiKit.BLUE);
        sideRow.setVisibility(benchModel == ModelChoice.SINGLE ? View.VISIBLE : View.GONE);
    }

    private void setProcessor(int p) {
        if (running) return;
        processor = p;
        for (int k = 0; k < 3; k++) UiKit.pillOn(proc[k], k == p, UiKit.BLUE);
        powerCard.setVisibility(p == 0 ? View.VISIBLE : View.GONE);
        if (limitRow != null) limitRow.setVisibility(p == 0 && powerMode == 0 ? View.VISIBLE : View.GONE);
        if (limitV != null) showLimit();
    }

    private void setPower(int m) {
        if (running) return;
        powerMode = m;
        for (int k = 0; k < POWER.length; k++) UiKit.pillOn(power[k], k == m, UiKit.BLUE);
        limitRow.setVisibility(m == 0 && processor == 0 ? View.VISIBLE : View.GONE);
        showLimit();
    }

    private void showLimit() {
        limitV.setText(String.format(Locale.US, "%.0f °C", limitC));
        float npuNow = PowerMonitor.npuTemp();
        if (dial != null && npuNow > 0) dial.limitFloor(Math.round(npuNow));       // the knob goes no lower than the NPU now
        nowV.setText(String.format(Locale.US, "Drag the knob on the dial  ·  lowest: the NPU now (%.0f °C)  ·  Burst again below %.0f °C",
                PowerMonitor.npuTemp(), limitC * AUTO_BACK));
        qidk.limit(powerMode == 0 && processor == 0 ? limitC : Double.NaN);
        qstats.mode(ModelChoice.label(benchModel, benchSide) + "  ·  " + PROCESSORS[processor]
                + (processor == 0 ? "  ·  " + POWER[powerMode].toUpperCase(Locale.US) : ""));
    }

    private void setTask(int t) {
        if (running) return;
        taskNow = t;
        for (int k = 0; k < TASKS.length; k++) UiKit.pillOn(task[k], k == t, UiKit.BLUE);
        boolean single = t < 2;
        status("READY");
        inputCard.setVisibility(single ? View.VISIBLE : View.GONE);
        resultCard.setVisibility(single ? View.VISIBLE : View.GONE);
        benchCards.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        if (sparkBox != null) sparkBox.setVisibility(single ? View.VISIBLE : View.GONE);
        if (benchRateBox != null) benchRateBox.setVisibility(t == 2 ? View.VISIBLE : View.GONE);
        go.setText(t == 2 ? "Start benchmark" : t == 1 ? "Run random image" : "Run model");
        taskHint.setText(t == 0 ? "Choose photos and enter the weather."
                : t == 1 ? "Run a test photo pair with its recorded weather and true class."
                : "Evaluate all test pairs with live metrics and class accuracy.");
    }

    private void say(String b) { runOnUiThread(() -> status(b)); }

    /** The header badge shows only while something is happening; idle ("READY") shows nothing. */
    private void status(String b) {
        badge.setText(b);
        badge.setVisibility(b.equals("READY") ? View.GONE : View.VISIBLE);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        try (InputStream in = getContentResolver().openInputStream(data.getData())) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) return;
            if (request == PICK_FRONT) { frontBmp = b; frontIv.setImageBitmap(b); }
            else { rearBmp = b; rearIv.setImageBitmap(b); }
            truth = -1;
        } catch (Exception ignored) { }
    }

    // ---------------------------------------------------------------------------------------------
    // Run model / Random image
    // ---------------------------------------------------------------------------------------------

    /** The chosen model on the chosen processor, loaded once and kept while nothing changes. */
    private QNNHelper model(String profile) {
        String lib = ModelChoice.LIBS[benchModel];
        String key = lib + "|" + processor + "|" + profile;
        if (helper != null && key.equals(loadedKey)) { helper.setSide(benchSide); return helper; }
        if (helper != null) { helper.unloadQNN(); helper = null; loadedKey = ""; }
        QNNHelper h = new QNNHelper(getApplication());
        if (!h.loadingMODELS(BACKENDS[processor], lib, profile)) return null;
        h.setTta(true);
        helper = h;
        loadedKey = key;
        return h;
    }

    private void randomImage() {
        if (running) return;
        try {
            List<String> lines = testLines();
            String[] c = lines.get(new Random().nextInt(lines.size())).split(",");
            // created_at, Image, PM2.5, PM10, Temperature, Humidity, aqi, Season, Day_or_Night, aqi_cat
            String dir = getFilesDir().getAbsolutePath();
            Bitmap f = BitmapFactory.decodeFile(dir + "/New_front/" + c[1] + ".png");
            Bitmap r = BitmapFactory.decodeFile(dir + "/New_rear/" + c[1] + ".png");
            if (f == null || r == null) { verdict.setText("Photo " + c[1] + " is not on this device"); return; }
            frontBmp = f; rearBmp = r;
            frontIv.setImageBitmap(f);
            rearIv.setImageBitmap(r);
            tempE.setText(String.format(Locale.US, "%.1f", Double.parseDouble(c[4])));
            humE.setText(String.format(Locale.US, "%.1f", Double.parseDouble(c[5])));
            season = c[7].equalsIgnoreCase("Summer") ? 0 : c[7].equalsIgnoreCase("Winter") ? 1 : 2;
            day = c[8].equalsIgnoreCase("Night") ? 1 : 0;
            showWeatherPills();
            truth = DriveSources.classOf(c[9].trim());
            runOnce();
        } catch (Exception e) {
            verdict.setText("Could not read the test photos: " + e.getMessage());
        }
    }

    private void runOnce() {
        if (running) return;
        int model = benchModel, side = benchSide;
        boolean single = model == ModelChoice.SINGLE;
        Bitmap f = frontBmp != null ? frontBmp : rearBmp, r = rearBmp != null ? rearBmp : frontBmp;
        if (f == null) { verdict.setText("Pick a photo first (or take a random one)"); return; }
        if (!single && (frontBmp == null || rearBmp == null)) { verdict.setText(ModelChoice.NAMES[model] + " needs both photos"); return; }
        double temp, hum;
        try { temp = Double.parseDouble(tempE.getText().toString()); hum = Double.parseDouble(humE.getText().toString()); }
        catch (Exception e) { verdict.setText("Type the temperature and humidity"); return; }
        final int expected = truth;
        String seasonName = new String[]{"Summer", "Winter", "Monsoon"}[season];
        running = true;
        qidk.clear();
        qidk.recording(true);                         // the graphs start with the run, not before
        ui.busy(go, true);
        verdict.setText("Running…");
        timing.setText("");
        worker = new Thread(() -> {
            try {
                say("LOADING");
                long l0 = System.currentTimeMillis();
                QNNHelper h = model(powerMode == 2 ? "power_saver" : "burst");
                long loadMs = System.currentTimeMillis() - l0;
                if (h == null) { say("NO MODEL"); runOnUiThread(() -> verdict.setText("Could not load " + ModelChoice.NAMES[model] + " on the " + PROCESSORS[processor])); return; }
                say("● RUNNING");
                Mat fm = new Mat(), rm = new Mat();
                long d0 = System.nanoTime();
                Utils.bitmapToMat(f.copy(Bitmap.Config.ARGB_8888, false), fm);
                Utils.bitmapToMat(r.copy(Bitmap.Config.ARGB_8888, false), rm);
                long t0 = System.nanoTime();
                QNNHelper.Timing tm = new QNNHelper.Timing();
                float[] out = h.inferAQITimed(QNNHelper.MAIN, fm, rm, DriveSources.weather(temp, hum, seasonName, day == 1), tm);
                long took = System.nanoTime() - t0;
                double ms = took / 1e6;
                fm.release(); rm.release();
                if (out == null || out.length != 6) { say("ERROR"); runOnUiThread(() -> verdict.setText("The model gave no answer")); return; }
                double[] p = DemoFleet.softmax(out);
                qstats.reading(t0 - d0, took, tm, p);
                int cls = DemoFleet.argmax(p);
                say("DONE");
                runOnUiThread(() -> {
                    sure.set(p[cls], ClassBars.COLORS[cls], String.format(Locale.US, "%.0f%%", 100 * p[cls]), "confidence");
                    bars.set(p, expected);
                    verdict.setText(ClassBars.NAMES[cls] + (expected < 0 ? "" : expected == cls ? "   ✓ right" : "   ✗ true: " + ClassBars.NAMES[expected]));
                    timing.setText(String.format(Locale.US, "%s · %s · %.0f ms%s",
                            ModelChoice.label(model, side), PROCESSORS[processor], ms,
                            loadMs > 50 ? String.format(Locale.US, "  ·  loaded in %.1f s", loadMs / 1000.0) : ""));
                    resultCard.post(() -> scroll.smoothScrollTo(0, Math.max(0, resultCard.getTop() - ui.dp(12))));
                });
            } catch (Exception e) {
                say("ERROR");
            } finally {
                running = false;
                runOnUiThread(() -> ui.busy(go, false));
            }
        }, "bench-once");
        worker.start();
    }

    private List<String> testLines() throws Exception {
        List<String> lines = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(getAssets().open("test_split.csv")))) {
            String line = br.readLine();
            while ((line = br.readLine()) != null) if (!line.trim().isEmpty()) lines.add(line);
        }
        return lines;
    }

    // ---------------------------------------------------------------------------------------------
    // Benchmark
    // ---------------------------------------------------------------------------------------------

    private void begin() {
        if (running) return;
        running = true;
        go.setText("Benchmark running…");
        go.setEnabled(false);
        ui.busy(go, true);
        scroll.smoothScrollTo(0, Math.max(0, benchCards.getTop() - ui.dp(12)));
        start.setText("Running…");
        start.setEnabled(false);
        ui.busy(start, true);
        qidk.clear();
        qidk.recording(true);                         // the graphs start with the run, not before
        benchRateNote.setText("Drawn when the benchmark has finished.");
        benchRateNote.setVisibility(View.VISIBLE);
        if (benchRateBox.getChildCount() > 2) benchRateBox.removeViewAt(benchRateBox.getChildCount() - 1);
        worker = new Thread(this::run, "benchmark");
        worker.start();
    }

    private void run() {
        if (helper != null) { helper.unloadQNN(); helper = null; loadedKey = ""; }
        QNNHelper h = new QNNHelper(getApplication());
        int model = benchModel, side = benchSide;
        try {
            say("LOADING");
            String profile = processor == 0 && powerMode == 2 ? "power_saver" : "burst";
            if (!h.loadingMODELS(BACKENDS[processor], ModelChoice.LIBS[benchModel], profile)) { say("NO MODEL"); return; }
            h.setTta(true);
            List<String> lines = testLines();
            Collections.shuffle(lines, new Random());
            final int total = lines.size();
            String dir = getFilesDir().getAbsolutePath();
            BenchmarkPipeline pipeline = new BenchmarkPipeline(dir + "/New_front/", dir + "/New_rear/", h);
            pipeline.qidk = qstats;
            qstats.requested(Double.NaN);
            say("● LIVE");
            final boolean auto = processor == 0 && powerMode == 0;
            final boolean[] saver = {processor == 0 && powerMode == 2};
            qstats.saver(saver[0]);
            final long t0 = System.currentTimeMillis();
            Thread sampler = new Thread(() -> {
                long lastT = System.nanoTime();
                int lastDone = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
                    if (auto) {
                        float npu = PowerMonitor.npuTemp(), lim = limitC;
                        boolean want = npu >= lim || (saver[0] && npu >= lim * AUTO_BACK);
                        if (want != saver[0] && h.setPerfProfile(want ? "power_saver" : "burst")) saver[0] = want;
                        qstats.saver(saver[0]);
                    }
                    long now = System.nanoTime();
                    double sec = Math.max(1e-3, (now - lastT) / 1e9);
                    int done = pipeline.liveDone.get(), ok = pipeline.liveCorrect.get();
                    double rate = (done - lastDone) / sec;
                    lastT = now; lastDone = done;
                    final boolean inSaver = saver[0];
                    int[][] seen = new int[6][6];
                    for (int i = 0; i < 6; i++) seen[i] = pipeline.liveConfusion[i].clone();
                    runOnUiThread(() -> {
                        int[] tot = new int[6], hit = new int[6];
                        for (int c = 0; c < 6; c++) { for (int k = 0; k < 6; k++) tot[c] += seen[c][k]; hit[c] = seen[c][c]; }
                        classes.set(tot, hit);
                        accuracy.set(done == 0 ? 0 : (double) ok / done, UiKit.TEAL,
                                done == 0 ? "–" : String.format(Locale.US, "%.1f%%", 100.0 * ok / done), "accuracy");
                        progress.set((double) done / total, UiKit.BLUE, String.format(Locale.US, "%,d", done),
                                String.format(Locale.US, "of %,d photos", total));
                        speed.setText(String.format(Locale.US, "%.0f", rate));
                        time.setText(String.format(Locale.US, "%.0f", (System.currentTimeMillis() - t0) / 1000.0));
                    });
                }
            }, "bench-sampler");
            sampler.start();
            long exec0 = h.execNs(QNNHelper.MAIN);
            BenchmarkPipeline.Stats st = pipeline.run(lines, true, false, (done, ok) -> { });
            sampler.interrupt();
            qidk.recording(false);                                  // freeze the graphs at the end of the run
            double msPer = st.mainSamples > 0 ? (h.execNs(QNNHelper.MAIN) - exec0) / 1e6 / st.mainSamples : 0;
            runOnUiThread(() -> {
                accuracy.set((double) st.correct / Math.max(1, st.evaluated), UiKit.TEAL,
                        String.format(Locale.US, "%.1f%%", 100.0 * st.correct / Math.max(1, st.evaluated)), "accuracy");
                progress.set(1, UiKit.BLUE, String.format(Locale.US, "%,d", st.evaluated), "photos done");
                speed.setText(String.format(Locale.US, "%.0f", st.evaluated / Math.max(0.001, st.wallMs / 1000.0)));
                perPhoto.setText(String.format(Locale.US, "%.1f", msPer));
                time.setText(String.format(Locale.US, "%.0f", st.wallMs / 1000.0));
                classes.set(st.classTotal, st.classCorrect);
                showRateGraph(qidk.rates());
                status("DONE");
            });
            saveResult(ModelChoice.tag(model, side), st, msPer);
        } catch (Exception e) {
            say("ERROR");
        } finally {
            h.unloadQNN();
            running = false;
            runOnUiThread(() -> {
                start.setText("Run again");
                start.setEnabled(true);
                ui.busy(start, false);
                go.setText("Run benchmark again");
                go.setEnabled(true);
                ui.busy(go, false);
            });
        }
    }

    /** The readings per second of the whole benchmark, with both axes named. Drawn once it is done, never while it runs. */
    private void showRateGraph(List<Double> rates) {
        benchRateNote.setVisibility(View.GONE);
        while (!rates.isEmpty() && rates.get(0) <= 0) rates.remove(0);   // the second(s) the model was still loading
        if (rates.size() < 2) { benchRateNote.setText("Too short to draw."); benchRateNote.setVisibility(View.VISIBLE); return; }
        double hi = 1;
        for (double r : rates) hi = Math.max(hi, r);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LiveChart chart = new LiveChart(this, "/s", new String[]{"Readings per second"}, new int[]{UiKit.BLUE})
                .range(0, Math.ceil(hi * 1.15)).keep(rates.size() + 1).legend(14)
                .xLabels("0 s", rates.size() + " s");
        for (double r : rates) chart.add(new double[]{r}, false);
        ui.add(box, chart, 200, 0);
        TextView axes = ui.text(12, UiKit.MUTED, false);
        axes.setText("Across: seconds since the benchmark started  ·  Up: readings (photos) per second");
        ui.add(box, axes, -1, 8);
        benchRateBox.addView(box);
    }

    /** One line per finished run, so the models can be compared later. */
    private void saveResult(String model, BenchmarkPipeline.Stats st, double msPer) {
        String powerName = processor != 0 ? "-" : new String[]{"auto_" + (int) limitC, "burst", "power_saver"}[powerMode];
        StringBuilder line = new StringBuilder(String.format(Locale.US, "%s,%s,%s,%s,%d,%d,%.2f",
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new java.util.Date()),
                model, PROCESSORS[processor], powerName, st.evaluated, st.correct, 100.0 * st.correct / Math.max(1, st.evaluated)));
        for (int c = 0; c < 6; c++) line.append(',').append(st.classCorrect[c]).append('/').append(st.classTotal[c]);
        line.append(String.format(Locale.US, ",%.1f,%.2f,%.0f", st.evaluated / Math.max(0.001, st.wallMs / 1000.0), msPer, st.wallMs / 1000.0));
        android.util.Log.i("Benchmark", "result " + line);
        try {
            java.io.File dir = new java.io.File(getExternalFilesDir(null), "bench_logs");
            dir.mkdirs();
            java.io.File f = new java.io.File(dir, "benchmark_runs.csv");
            boolean fresh = !f.exists();
            try (java.io.PrintWriter w = new java.io.PrintWriter(new java.io.FileWriter(f, true))) {
                if (fresh) w.println("time,model,processor,power,photos,correct,accuracy_pct,good,satisfactory,moderate,poor,very_poor,severe,photos_per_s,ms_per_photo,seconds");
                w.println(line);
            }
        } catch (Exception e) { android.util.Log.w("Benchmark", "could not save the result", e); }
    }
}
