package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Detail page for one demo bus. */
public class DemoBusActivity extends AppCompatActivity {

    private DemoUi ui;
    private DemoFleet fleet;
    private DemoFleet.Bus bus;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean visible;

    private final MediaPlayer[] players = new MediaPlayer[2];
    private final boolean[] prepared = new boolean[2];
    private CityMapView map;
    private ChangeGraph changeGraph;
    private RateGraph rateGraph;
    private TextView headLine, videoLine, placeV, speedV, kmV;
    private TextView aqiName, aqiSure, sensorV, mapHereV, memV, changeNowV, byRateV, triggeredV;
    private View aqiBar;
    private LinearLayout probBars, strip;
    private final ImageView[] lastPhotos = new ImageView[5];
    private TextView rateBig, rateFloor, rateCeiling, rateHeadroom, rateNeed;
    private TextView npuBusy, npuRate, npuTime, npuMode, npuC, cpuC, gpuC, battery, fpsV;
    private TextView tempV, humV, seasonV;
    private Object lastShownReading;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        ui = new DemoUi(this);
        fleet = DemoFleet.peek();
        int id = getIntent().getIntExtra("bus", 1);
        if (fleet != null) for (DemoFleet.Bus b : fleet.buses) if (b.id == id) bus = b;
        if (bus == null) { finish(); return; }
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
        for (MediaPlayer p : players) if (p != null) try { if (p.isPlaying()) p.pause(); } catch (Exception ignored) { }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        for (int i = 0; i < 2; i++) if (players[i] != null) { players[i].release(); players[i] = null; }
    }

    private long lastFrameNs;
    private final Choreographer.FrameCallback frame = new Choreographer.FrameCallback() {
        @Override public void doFrame(long t) {
            if (!visible) return;
            if (t - lastFrameNs >= DemoStats.FRAME_NS) {          // 30 fps is smooth enough and keeps the CPU cool
                lastFrameNs = t;
                map.invalidate();
                DemoStats.frame(t);
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    private final Runnable text = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            try { syncVideos(); render(); } catch (Exception ignored) { }
            handler.postDelayed(this, 500);
        }
    };

    // ---------------------------------------------------------------------------------------------
    // The videos, kept on the demo clock
    // ---------------------------------------------------------------------------------------------

    private TextureView video(LinearLayout parent, int which) {
        TextureView tv = new TextureView(this);
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { open(which, new Surface(st)); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (players[which] != null) { players[which].release(); players[which] = null; prepared[which] = false; }
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        int w = getResources().getDisplayMetrics().widthPixels - ui.dp(60);
        parent.addView(tv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, w * 9 / 16));
        return tv;
    }

    private void open(int which, Surface s) {
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource((which == 0 ? bus.frontVideo() : bus.rearVideo()).getAbsolutePath());
            p.setSurface(s);
            p.setVolume(0, 0);
            p.setOnPreparedListener(mp -> {
                prepared[which] = true;
                mp.seekTo(target(), MediaPlayer.SEEK_CLOSEST);
                if (!bus.done) mp.start();
            });
            p.prepareAsync();
            players[which] = p;
        } catch (Exception e) {
            videoLine.setText("Video not found: " + e.getMessage());
        }
    }

    private int target() { return (int) Math.min(fleet.videoMs(), bus.videoMs - 50); }

    private void syncVideos() {
        for (int i = 0; i < 2; i++) {
            MediaPlayer p = players[i];
            if (p == null || !prepared[i]) continue;
            if (bus.done || fleet.finished) { if (p.isPlaying()) p.pause(); continue; }
            int drift = p.getCurrentPosition() - target();
            if (Math.abs(drift) > 400) p.seekTo(target(), MediaPlayer.SEEK_CLOSEST);
            if (!p.isPlaying()) p.start();
        }
    }

    // ---------------------------------------------------------------------------------------------

    private void render() {
        double drive = fleet.driveS();
        long driveMs = fleet.driveMs();
        DemoFleet.Row r = bus.row();
        headLine.setText(bus.done ? "■  ARRIVED" : String.format(Locale.US, "●  %.0f km/h", bus.kmh));
        videoLine.setText(String.format(Locale.US, "%s / %s   ×%.0f   ·   photo %d / %d",
                DemoFleet.clock(fleet.videoMs() / 1000.0), DemoFleet.clock(bus.videoMs / 1000.0), fleet.lapse, bus.photo + 1, bus.rows.size()));

        // air quality
        DemoFleet.Reading rd = bus.last;
        if (rd != null) {
            aqiName.setText(AqiSmoother.NAMES[rd.cat]);
            aqiName.setTextColor(DemoFleet.AQI_TEXT[rd.cat]);
            ((GradientDrawable) aqiBar.getBackground()).setColor(DemoFleet.AQI_COLORS[rd.cat]);
            aqiSure.setText(String.format(Locale.US, "%.0f%%", 100 * rd.conf));
            if (rd != lastShownReading) { lastShownReading = rd; bars(bus.lastProbs); strip(); }
            classTile(memV, rd.heldJump >= 0 ? rd.after : rd.after, rd.heldJump >= 0 ? "held" : null);
        }
        if (r.truth >= 0) classTile(sensorV, r.truth, rd == null ? null : rd.truth == rd.cat ? "✓" : "✗");
        AreaMap.Cell c = fleet.map.copyAt(bus.lat, bus.lon);
        if (c != null && c.known) classTile(mapHereV, AreaMap.category(c.aqi()), String.format(Locale.US, "%.0f%%", 100 * c.confAt(drive)));
        else { mapHereV.setText("–"); mapHereV.setTextColor(getColor(R.color.text_muted)); }

        // where
        placeV.setText(bus.place);
        placeV.setTextSize(bus.place.length() > 10 ? 14 : 18);
        speedV.setText(String.format(Locale.US, "%.0f", bus.kmh));
        kmV.setText(String.format(Locale.US, "%.1f", Math.max(0, bus.routeM - bus.rows.get(0).routeM) / 1000));

        // last 5 photos
        for (int k = 0; k < 5; k++) {
            int i = bus.photo - 4 + k;
            lastPhotos[k].setImageBitmap(i >= 0 ? bus.thumb(i) : null);
        }

        // change watch
        changeGraph.setData(bus.watcher.history(), bus.watcher.readings(), driveMs);
        byRateV.setText(String.valueOf(bus.watcher.ruleCount()));
        triggeredV.setText(String.valueOf(bus.watcher.triggeredCount()));
        ChangeWatcher.Point p = bus.watcher.last();
        changeNowV.setText(p == null ? "–" : String.format(Locale.US, "%.1f×", p.score));

        // look rate
        DynamicRate.Point rp = bus.ratePoint;
        rateGraph.setData(bus.rate.history(), bus.watcher.readings(), driveMs);
        if (rp != null) {
            rateBig.setText(String.format(Locale.US, "%.2f /s", rp.rate));
            rateFloor.setText(String.format(Locale.US, "%.2f", rp.floor));
            rateCeiling.setText(String.format(Locale.US, "%.2f", rp.ceiling));
            rateHeadroom.setText(String.format(Locale.US, "%.2f", rp.headroom));
            rateNeed.setText(String.format(Locale.US, "%.2f", rp.need));
        }

        // the QIDK
        npuBusy.setText(String.format(Locale.US, "%.0f%%", fleet.npuBusyPct));
        npuRate.setText(String.format(Locale.US, "%.1f/s", fleet.readingsPerS));
        npuTime.setText(String.format(Locale.US, "%.0f ms", fleet.msPerReading));
        npuMode.setText("burst".equals(fleet.powerMode) ? "Burst" : "Saver");
        npuC.setText(String.format(Locale.US, "%.0f°", fleet.npuC));
        cpuC.setText(String.format(Locale.US, "%.0f°", fleet.cpuC));
        gpuC.setText(String.format(Locale.US, "%.0f°", fleet.gpuC));
        battery.setText(fleet.batteryPct < 0 ? "–" : fleet.batteryPct + "%" + (fleet.charging ? "⚡" : ""));
        fpsV.setText(String.format(Locale.US, "%.0f", DemoStats.fps));

        // weather
        tempV.setText(String.format(Locale.US, "%.1f°", r.temp));
        humV.setText(String.format(Locale.US, "%.0f%%", r.hum));
        seasonV.setText(r.night ? "Night" : "Day");
    }

    /** A number tile showing a class: its name in the class colour, with a short mark after it. */
    private void classTile(TextView t, int cat, String mark) {
        String name = AqiSmoother.NAMES[cat];
        t.setText(mark == null ? name : name + " " + mark);
        t.setSingleLine(true);
        t.setTextSize(t.getText().length() > 10 ? 13 : 17);
        t.setTextColor(DemoFleet.AQI_TEXT[cat]);
    }

    private void bars(double[] probs) {
        probBars.removeAllViews();
        if (probs == null) return;
        for (int k = 0; k < 6; k++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView n = ui.text(12, R.color.text_main);
            n.setText(AqiSmoother.NAMES[k]);
            n.setMinWidth(ui.dp(90));
            View bar = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(ui.dp(3));
            g.setColor(DemoFleet.AQI_COLORS[k]);
            bar.setBackground(g);
            TextView v = ui.text(12, R.color.text_muted);
            v.setText(String.format(Locale.US, "  %.0f%%", 100 * probs[k]));
            row.addView(n);
            row.addView(bar, new LinearLayout.LayoutParams(Math.max(ui.dp(2), (int) (ui.dp(180) * probs[k])), ui.dp(10)));
            row.addView(v);
            row.setPadding(0, ui.dp(2), 0, ui.dp(2));
            probBars.addView(row);
        }
    }

    private void strip() {
        strip.removeAllViews();
        List<DemoFleet.Reading> all;
        synchronized (bus.readings) { all = new ArrayList<>(bus.readings); }
        for (int i = Math.max(0, all.size() - 20); i < all.size(); i++) {
            DemoFleet.Reading r = all.get(i);
            View v = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(ui.dp(3));
            g.setColor(DemoFleet.AQI_COLORS[r.cat]);
            v.setBackground(g);
            v.setAlpha(0.35f + 0.65f * (float) Math.min(1, r.conf));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(22), 1);
            lp.setMarginEnd(ui.dp(3));
            strip.addView(v, lp);
        }
    }

    // ---------------------------------------------------------------------------------------------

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

        LinearLayout top = ui.hrow(page, 0);
        TextView title = ui.text(30, R.color.text_main);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("\uD83D\uDE8C " + bus.name);
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        headLine = ui.text(15, R.color.ok_green);
        headLine.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(headLine);
        TextView sub = ui.text(14, R.color.text_muted);
        sub.setText(bus.from + "  →  " + bus.to);
        page.addView(sub);

        // cameras
        LinearLayout cam = ui.card(page);
        ((LinearLayout.LayoutParams) ((View) cam.getParent()).getLayoutParams()).topMargin = ui.dp(12);
        video(cam, 0);
        cam.addView(new View(this), new LinearLayout.LayoutParams(1, ui.dp(6)));
        video(cam, 1);
        videoLine = ui.text(12, R.color.text_muted);
        videoLine.setPadding(0, ui.dp(6), 0, 0);
        cam.addView(videoLine);

        // air quality
        heading(page, "Air quality");
        LinearLayout aq = ui.card(page);
        LinearLayout res = ui.hrow(aq, 0);
        aqiBar = new View(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(ui.dp(3));
        bg.setColor(getColor(R.color.ios_gray));
        aqiBar.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ui.dp(6), ui.dp(44));
        bp.setMarginEnd(ui.dp(12));
        res.addView(aqiBar, bp);
        aqiName = ui.text(30, R.color.text_main);
        aqiName.setTypeface(Typeface.DEFAULT_BOLD);
        aqiName.setText("…");
        res.addView(aqiName, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        aqiSure = ui.text(26, R.color.text_muted);
        aqiSure.setTypeface(Typeface.DEFAULT_BOLD);
        res.addView(aqiSure);
        probBars = new LinearLayout(this);
        probBars.setOrientation(LinearLayout.VERTICAL);
        probBars.setPadding(0, ui.dp(8), 0, ui.dp(8));
        aq.addView(probBars);
        strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        aq.addView(strip, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(22)));
        LinearLayout tri = ui.hrow(aq, 10);
        sensorV = ui.stat(tri, "sensor");
        mapHereV = ui.stat(tri, "map here");
        memV = ui.stat(tri, "bus memory");

        // where
        heading(page, "Where");
        LinearLayout where = ui.card(page);
        map = new CityMapView(this);
        map.setFleet(fleet);
        map.follow(bus.id);
        where.addView(map, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(280)));
        LinearLayout wr = ui.hrow(where, 10);
        placeV = ui.stat(wr, "place");
        speedV = ui.stat(wr, "km/h");
        kmV = ui.stat(wr, "km driven");

        // last 5 photos
        heading(page, "Last 5 photos");
        LinearLayout ph = ui.card(page);
        LinearLayout slots = new LinearLayout(this);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 5; i++) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(0xFF000000);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(48), 1);
            if (i > 0) lp.setMarginStart(ui.dp(5));
            slots.addView(iv, lp);
            lastPhotos[i] = iv;
        }
        ph.addView(slots);

        // change watch
        heading(page, "Change watch");
        LinearLayout cw = ui.card(page);
        changeGraph = new ChangeGraph(this);
        cw.addView(changeGraph, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(ChangeGraph.heightDp())));
        LinearLayout cr = ui.hrow(cw, 10);
        changeNowV = ui.stat(cr, "change now");
        byRateV = ui.stat(cr, "by rate");
        triggeredV = ui.stat(cr, "triggered");

        // look rate
        heading(page, "Look rate");
        LinearLayout lr = ui.card(page);
        rateBig = ui.text(26, R.color.ios_blue);
        rateBig.setTypeface(Typeface.DEFAULT_BOLD);
        rateBig.setText("–");
        lr.addView(rateBig);
        rateGraph = new RateGraph(this);
        lr.addView(rateGraph, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(RateGraph.heightDp())));
        LinearLayout rr = ui.hrow(lr, 10);
        rateFloor = ui.stat(rr, "floor");
        rateCeiling = ui.stat(rr, "ceiling");
        LinearLayout rr2 = ui.hrow(lr, 8);
        rateHeadroom = ui.stat(rr2, "headroom");
        rateNeed = ui.stat(rr2, "need");

        // the QIDK
        heading(page, "QIDK");
        LinearLayout q = ui.card(page);
        LinearLayout q1 = ui.hrow(q, 0);
        npuBusy = ui.stat(q1, "NPU busy");
        npuRate = ui.stat(q1, "readings");
        npuTime = ui.stat(q1, "per reading");
        LinearLayout q2 = ui.hrow(q, 8);
        npuC = ui.stat(q2, "NPU");
        cpuC = ui.stat(q2, "CPU");
        gpuC = ui.stat(q2, "GPU");
        LinearLayout q3 = ui.hrow(q, 8);
        npuMode = ui.stat(q3, "power mode");
        battery = ui.stat(q3, "battery");
        fpsV = ui.stat(q3, "fps");

        // weather
        heading(page, "Weather");
        LinearLayout w = ui.card(page);
        LinearLayout w1 = ui.hrow(w, 0);
        tempV = ui.stat(w1, "temp");
        humV = ui.stat(w1, "humidity");
        seasonV = ui.stat(w1, bus.season);

        MaterialButton back = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        back.setText("Back");
        back.setAllCaps(false);
        back.setTextSize(17);
        back.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = ui.dp(16);
        page.addView(back, hp);
        return scroll;
    }
}
