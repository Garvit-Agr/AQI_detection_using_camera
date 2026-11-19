package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.opencv.android.OpenCVLoader;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Project demo: city AQI map built by a simulated bus fleet running on this QIDK. */
public class DemoActivity extends AppCompatActivity {

    private DemoUi ui;
    private DemoFleet fleet;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean visible;

    private TextView status, clock, sceneLine, classChip, ageChip;
    private ProgressBar progress;
    private CityMapView map;
    private MemoryGraph memory;
    private TextView sBuses, sReadings, sAreas, sKnown, sCity, sNpu;
    private final TextView[] steps = new TextView[DemoScript.STEPS.length];
    private MaterialButton again;
    private LinearLayout grid;
    private final List<BusTileView> tiles = new ArrayList<>();
    private boolean tilesBuilt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        ui = new DemoUi(this);
        Intent in = getIntent();
        fleet = in != null && in.getBooleanExtra("restart", false) ? DemoFleet.restart(this) : DemoFleet.get(this);
        setContentView(buildPage());
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        handler.post(text);
        Choreographer.getInstance().postFrameCallback(frame);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        handler.removeCallbacks(text);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) DemoFleet.stopAll();            // leaving the demo frees the NPU
    }

    // every screen frame: the map and the boxes move smoothly
    private long lastFrameNs;
    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            if (!visible) return;
            if (t - lastFrameNs >= DemoStats.FRAME_NS) {          // 30 fps is smooth enough and keeps the CPU cool
                lastFrameNs = t;
                map.invalidate();
                for (BusTileView v : tiles) if (v.isShown()) v.invalidate();
                DemoStats.frame(t);
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    // twice a second: the words and numbers
    private final Runnable text = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            try { render(); } catch (Exception ignored) { }
            handler.postDelayed(this, 500);
        }
    };

    private void render() {
        if (fleet.problem != null) { status.setText(fleet.problem); return; }
        if (!fleet.ready) { status.setText(fleet.status); return; }
        if (!tilesBuilt) buildTiles();
        long v = fleet.videoMs();
        double drive = fleet.driveS();
        status.setText(fleet.finished ? "■  FINISHED" : String.format(Locale.US, "●  LIVE  %d", running()));
        status.setTextColor(getColor(fleet.finished ? R.color.ios_blue : R.color.ok_green));
        clock.setText(String.format(Locale.US, "%s / %s   ×%.0f", DemoFleet.clock(v / 1000.0), DemoFleet.clock(fleet.totalMs / 1000.0), fleet.lapse));
        progress.setProgress((int) (1000 * v / Math.max(1, fleet.totalMs)));
        again.setVisibility(fleet.finished ? View.VISIBLE : View.GONE);

        int step = DemoScript.step(v / 1000.0);
        for (int k = 0; k < steps.length; k++) chip(steps[k], k == step, k < step);
        sceneLine.setText(caption(step, drive));
        boolean age = map.ageMode();
        chip(classChip, !age, false);
        chip(ageChip, age, false);
        memory.invalidate();

        List<AreaMap.Cell> known = fleet.map.known();
        int sure = 0;
        int[] perClass = new int[6];
        for (AreaMap.Cell k : known) {
            if (k.confAt(drive) < 0.3) continue;
            sure++;
            perClass[AreaMap.category(k.aqi())]++;
        }
        sBuses.setText(String.valueOf(running()));
        sReadings.setText(String.format(Locale.US, "%,d", fleet.readingsTotal));
        sAreas.setText(String.format(Locale.US, "%,d", fleet.map.cellsRead()));
        sKnown.setText(String.format(Locale.US, "%,d", sure));
        if (sure > 0) {
            int cat = 0;
            for (int k = 1; k < 6; k++) if (perClass[k] > perClass[cat]) cat = k;
            sCity.setText(AqiSmoother.NAMES[cat]);
            sCity.setSingleLine(true);
            sCity.setTextSize(AqiSmoother.NAMES[cat].length() > 8 ? 14 : 20);
            sCity.setTextColor(DemoFleet.AQI_TEXT[cat]);
        }
        sNpu.setText(String.format(Locale.US, "%.1f/s", fleet.readingsPerS));
    }

    private void chip(TextView t, boolean on, boolean done) {
        ((GradientDrawable) t.getBackground()).setColor(on ? getColor(R.color.ios_blue) : done ? 0xFFD1E3FF : getColor(R.color.page_bg));
        t.setTextColor(on ? 0xFFFFFFFF : getColor(R.color.text_main));
    }

    /** One short line of numbers for the step on now (the presenter explains it). */
    private String caption(int step, double drive) {
        String spot = fleet.memorySpot;
        AreaMap.Cell c = fleet.map.copyAt(fleet.memoryLat, fleet.memoryLon);
        String here = c != null && c.known ? String.format(Locale.US, "%s %.0f%%", AqiSmoother.NAMES[AreaMap.category(c.aqi())], 100 * c.confAt(drive)) : "–";
        int n = c == null ? 0 : c.n;
        switch (step) {
            case 0:
                return n == 0 ? spot : String.format(Locale.US, "%s  ·  %s  ·  %d×", spot, here, n);
            case 1:
                if (fleet.spotConfirmedS >= 0) return "CONFIRMED  →  " + here;
                if (fleet.spotHeldS >= 0) return String.format(Locale.US, "Bus %d  ·  HELD  ·  map: %s", fleet.spotHeldBus, here);
                if (fleet.spotCheckClass >= 0)
                    return String.format(Locale.US, "Bus %d %s  %.1f/%.0f  →  %s", fleet.spotCheckBus,
                            AqiSmoother.NAMES[fleet.spotCheckClass], fleet.spotCheckSd, AreaMap.SURPRISE_SD, here);
                return spot + "  ·  " + here;
            case 2:
                return String.format(Locale.US, "%,d read  ·  %,d known", fleet.map.cellsRead(), fleet.map.known().size());
            case 3:
                return c == null ? spot : String.format(Locale.US, "%s  ·  %s  ·  %s old", spot, here, DemoFleet.span(drive - c.t));
            default:
                return String.format(Locale.US, "%d buses  ·  %,d readings", fleet.buses.size(), fleet.readingsTotal);
        }
    }

    private int running() { int n = 0; for (DemoFleet.Bus b : fleet.buses) if (!b.done) n++; return n; }

    private void openBus(int id) {
        startActivity(new Intent(this, DemoBusActivity.class).putExtra("bus", id));
    }

    // ---------------------------------------------------------------------------------------------

    private TextView smallChip(LinearLayout row, String label, boolean fill) {
        TextView t = ui.text(12, R.color.text_main);
        t.setText(label);
        t.setGravity(android.view.Gravity.CENTER);
        t.setSingleLine(true);
        t.setPadding(ui.dp(8), ui.dp(6), ui.dp(8), ui.dp(6));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(ui.dp(8));
        g.setColor(getColor(R.color.page_bg));
        t.setBackground(g);
        LinearLayout.LayoutParams lp = fill ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1)
                : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        if (row.getChildCount() > 0) lp.setMarginStart(ui.dp(4));
        row.addView(t, lp);
        return t;
    }

    private TextView heading(LinearLayout page, String text) {
        TextView t = ui.text(20, R.color.text_main);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText(text);
        t.setPadding(0, ui.dp(20), 0, ui.dp(8));
        page.addView(t);
        return t;
    }

    private View buildPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scroll.setBackgroundColor(getColor(R.color.page_bg));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(32));
        scroll.addView(page);

        // title, live status, clock
        LinearLayout top = ui.hrow(page, 0);
        TextView title = ui.text(26, R.color.text_main);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setSingleLine(true);
        title.setText("Hyderabad AQI");
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        status = ui.text(15, R.color.text_muted);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setText("Starting…");
        top.addView(status);
        LinearLayout pr = ui.hrow(page, 6);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        pr.addView(progress, new LinearLayout.LayoutParams(0, ui.dp(8), 1));
        clock = ui.text(13, R.color.text_muted);
        clock.setPadding(ui.dp(10), 0, 0, 0);
        pr.addView(clock);

        // the map with the five steps
        LinearLayout m = ui.card(page);
        ((LinearLayout.LayoutParams) ((View) m.getParent()).getLayoutParams()).topMargin = ui.dp(12);
        LinearLayout chips = ui.hrow(m, 0);
        for (int k = 0; k < steps.length; k++) {
            steps[k] = smallChip(chips, DemoScript.STEPS[k], true);
            steps[k].setTextSize(11);
            steps[k].setPadding(ui.dp(1), ui.dp(6), ui.dp(1), ui.dp(6));
        }
        sceneLine = ui.text(16, R.color.text_main);
        sceneLine.setTypeface(Typeface.DEFAULT_BOLD);
        sceneLine.setSingleLine(true);
        sceneLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sceneLine.setPadding(0, ui.dp(10), 0, ui.dp(10));
        m.addView(sceneLine);
        map = new CityMapView(this);
        map.setFleet(fleet);
        map.setOnBus(this::openBus);
        int side = getResources().getDisplayMetrics().widthPixels - ui.dp(60);
        m.addView(map, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, side));
        LinearLayout under = ui.hrow(m, 8);
        LinearLayout leg = new LinearLayout(this);
        leg.setOrientation(LinearLayout.VERTICAL);
        under.addView(leg, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ui.legend(leg);
        classChip = smallChip(under, "Class", false);
        ageChip = smallChip(under, "Age", false);
        classChip.setOnClickListener(x -> map.setAgeMode(false));
        ageChip.setOnClickListener(x -> map.setAgeMode(true));

        // memory of one area
        heading(page, "Memory  ·  " + fleet.memorySpot);
        LinearLayout mem = ui.card(page);
        memory = new MemoryGraph(this);
        memory.setFleet(fleet);
        mem.addView(memory, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(230)));

        // numbers
        heading(page, "Fleet");
        LinearLayout n = ui.card(page);
        LinearLayout r1 = ui.hrow(n, 0);
        sBuses = ui.stat(r1, "buses");
        sReadings = ui.stat(r1, "readings");
        sNpu = ui.stat(r1, "NPU");
        LinearLayout r2 = ui.hrow(n, 8);
        sAreas = ui.stat(r2, "areas read");
        sKnown = ui.stat(r2, "areas known");
        sCity = ui.stat(r2, "most areas");

        // buses
        heading(page, "Buses");
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        page.addView(grid);

        again = new MaterialButton(this);
        again.setText("Start again");
        again.setAllCaps(false);
        again.setTextSize(16);
        again.setCornerRadius(ui.dp(12));
        again.setVisibility(View.GONE);
        again.setOnClickListener(v -> {
            DemoFleet.restart(this);
            recreate();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52));
        ap.topMargin = ui.dp(16);
        page.addView(again, ap);

        MaterialButton home = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        home.setText("Home");
        home.setAllCaps(false);
        home.setTextSize(17);
        home.setOnClickListener(v -> finish());
        page.addView(home);
        return scroll;
    }

    private void buildTiles() {
        tilesBuilt = true;
        int w = (getResources().getDisplayMetrics().widthPixels - ui.dp(32 + 10)) / 2;
        LinearLayout row = null;
        for (int i = 0; i < fleet.buses.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rp.bottomMargin = ui.dp(10);
                grid.addView(row, rp);
            }
            DemoFleet.Bus b = fleet.buses.get(i);
            BusTileView v = new BusTileView(this, fleet, b);
            v.setClipToOutline(true);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setCornerRadius(ui.dp(12));
            g.setColor(0xFF000000);
            v.setBackground(g);
            v.setOnClickListener(x -> openBus(b.id));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, w * 10 / 16);
            if (i % 2 == 1) lp.setMarginStart(ui.dp(10));
            row.addView(v, lp);
            tiles.add(v);
        }
    }
}
