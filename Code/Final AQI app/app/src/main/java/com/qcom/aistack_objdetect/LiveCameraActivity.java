package com.qcom.aistack_objdetect;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.opencv.android.OpenCVLoader;

import java.util.Locale;

/**
 * Live camera on the NPU. Single view uses one input; the other models receive the same frame as both views.
 */
public class LiveCameraActivity extends AppCompatActivity {

    private static final int REQ = 7;
    private UiKit ui;
    private DriveSensors sensors;
    private DriveSources.Camera cam;
    private DriveEngine engine;
    private volatile DriveEngine.State latest;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running;

    private ImageView preview;
    private TextView chip, status, feedBadge;
    private TextView confidenceV, rateV, readingV;
    private RingGauge sure;
    private ClassBars bars;
    private LiveChart batteryChart;
    private final QidkStats qstats = new QidkStats();
    private QidkPanel qidk;
    private DriveGraph graph;
    private boolean full;
    private int lastEvals = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        HomeScreenActivity.npuModelChangedElsewhere = true;
        ui = new UiKit(this);
        sensors = new DriveSensors(this);
        sensors.start();
        cam = new DriveSources.Camera();
        cam.sensors = sensors;
        setContentView(build());
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) start();
        else requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ) start();
    }

    private void start() {
        if (engine != null) return;
        engine = new DriveEngine(this, sensors, cam, s -> latest = s);
        engine.setRule(AutoController.SPEED_RULE);
        engine.setPowerMode(null);
        engine.qidk = qstats;
        engine.start();
        running = true;
        handler.post(tick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        qidk.start();
    }

    @Override
    protected void onPause() {
        qidk.stop();
        super.onPause();
    }

    /** Leaving the page ends it, so the next page gets the camera and the NPU to itself. */
    @Override
    protected void onStop() {
        super.onStop();
        if (!isChangingConfigurations()) finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
        handler.removeCallbacksAndMessages(null);
        if (engine != null) engine.stop();
        if (sensors != null) sensors.stop();
    }

    private long lastSecond;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            Bitmap[] b = cam.previews(720);
            boolean hasFeed = b != null && b[0] != null;
            if (hasFeed) preview.setImageBitmap(b[0]);
            feedBadge.setText(hasFeed ? "● LIVE" : "NO FEED");
            UiKit.tint(feedBadge, hasFeed ? UiKit.TEAL : 0x33FFFFFF);
            DriveEngine.State s = latest;
            if (s != null) show(s);
            handler.postDelayed(this, 100);
        }
    };

    private void show(DriveEngine.State s) {
        status.setVisibility(s.ready ? View.GONE : View.VISIBLE);
        if (!s.ready) status.setText(s.status);
        if (s.smooth >= 0) {
            chip.setText(ClassBars.NAMES[s.smooth]);
            ((GradientDrawable) chip.getBackground()).setColor(ClassBars.COLORS[s.smooth]);
            chip.setTextColor(s.smooth >= 4 ? 0xFFFFFFFF : UiKit.INK);
            chip.setVisibility(View.VISIBLE);
            sure.set(s.confidence, ClassBars.COLORS[s.smooth], String.format(Locale.US, "%.0f%%", 100 * s.confidence), "confidence");
        }
        confidenceV.setText(s.smooth < 0 ? "–" : String.format(Locale.US, "%.0f%%", 100 * s.confidence));
        rateV.setText(s.ready ? String.format(Locale.US, "%.1f", s.recentRate) : "–");
        readingV.setText(s.evals > 0 ? String.format(Locale.US, "%.0f", s.lastEvalMs) : "–");
        if (s.evals != lastEvals) {
            lastEvals = s.evals;
            bars.set(s.smoothProbs, -1);
        }
        long now = System.currentTimeMillis();
        if (now - lastSecond >= 1000) {
            lastSecond = now;
            boolean saver = s.profile != null && s.profile.startsWith("power");
            qstats.saver(saver);
            qstats.mode(ModelChoice.label(ModelChoice.model(this), ModelChoice.side(this)) + "  ·  NPU  ·  " + (full ? "MAX SPEED" : "ECO"));
            batteryChart.add(new double[]{s.in.batteryPct}, s.in.charging);
            graph.setData(s.history);
        }
    }

    private View build() {
        ScrollView[] sv = new ScrollView[1];
        LinearLayout page = ui.page(sv);
        LinearLayout head = ui.header(page, "Live camera", ModelChoice.label(ModelChoice.model(this), ModelChoice.side(this)) + " · NPU");
        feedBadge = ui.badge(head, "WAITING", 0x33FFFFFF);

        // the camera with the answer on it
        LinearLayout c0 = ui.card(page, null);
        c0.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(ui.dp(14));
        bg.setColor(UiKit.INK);
        box.setBackground(bg);
        box.setClipToOutline(true);
        int w = getResources().getDisplayMetrics().widthPixels - ui.dp(48);
        c0.addView(box, new LinearLayout.LayoutParams(-1, w * 9 / 16));
        box.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int height = (right - left) * 9 / 16;
            if (height > 0 && v.getLayoutParams().height != height) {
                v.getLayoutParams().height = height;
                v.requestLayout();
            }
        });
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setContentDescription("Live camera preview");
        box.addView(preview, new FrameLayout.LayoutParams(-1, -1));
        ui.scrim(box);
        status = ui.text(14, 0xFFFFFFFF, false);
        status.setGravity(Gravity.CENTER);
        status.setText("Starting the camera…");
        status.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), ui.dp(12));
        status.setBackgroundColor(0x66000000);
        box.addView(status, new FrameLayout.LayoutParams(-1, -1));
        chip = ui.text(16, UiKit.INK, true);
        chip.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(ui.dp(20));
        cg.setColor(0xFFA6D84A);
        chip.setBackground(cg);
        chip.setVisibility(View.GONE);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        clp.setMargins(ui.dp(12), 0, 0, ui.dp(12));
        box.addView(chip, clp);

        LinearLayout metrics = ui.row(c0, 10);
        confidenceV = metric(metrics, "Confidence", UiKit.TEAL);
        rateV = metric(metrics, "Readings / s", UiKit.BLUE);
        readingV = metric(metrics, "Reading time · ms", UiKit.INK);

        // Give each probability bar the full card width.
        LinearLayout c1 = ui.card(page, "Air quality");
        bars = new ClassBars(this);
        ui.add(c1, bars, 180, 0);

        sure = new RingGauge(this);
        sure.set(0, UiKit.TEAL, "–", "confidence");
        LinearLayout.LayoutParams gaugeLp = new LinearLayout.LayoutParams(ui.dp(112), ui.dp(112));
        gaugeLp.gravity = Gravity.CENTER_HORIZONTAL;
        gaugeLp.topMargin = ui.dp(12);
        c1.addView(sure, gaugeLp);

        LinearLayout c6 = ui.card(page, "Readings over time");
        graph = new DriveGraph(this, null);
        ui.add(c6, graph, 1100, 0);
        batteryChart = new LiveChart(this, "%", new String[]{"Battery"}, new int[]{UiKit.TEAL}).range(0, 100)
                .bands("charging", 0x1A1FB86A);
        ui.add(ui.card(page, "Battery"), batteryChart, 150, 0);
        qidk = new QidkPanel(this, ui, qstats);
        qidk.build(page);

        ui.home(page);
        return sv[0];
    }

    private TextView metric(LinearLayout row, String label, int color) {
        TextView value = ui.stat(row, label, color);
        value.setTextSize(20);
        value.setMaxLines(1);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                value, 12, 20, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        ((LinearLayout) value.getParent()).setPadding(ui.dp(4), ui.dp(10), ui.dp(4), ui.dp(10));
        return value;
    }
}
