package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The fleet: the link to the laptop server, the 15 buses, and the selected bus shown like the Drive page, minus the
 * Air Node (a bus has none): its front and rear footage, the reading shown (jump guard on), the jump guard, its
 * readings (the f(v) calculation over its readings-per-second graph), and the QIDK with the power-saver knob. Every bus is read for real on this QIDK's NPU
 * (LiveFleet); the city map lives only on the laptop, which gets every bus's readings over the Wi-Fi.
 */
public class DemoActivity extends AppCompatActivity {

    private UiKit kit;
    private QidkPanel qidk;
    private LiveFleet fleet;
    private LiveFleet.Bus bus;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean visible, openDetail;
    private ScrollView scroll;
    private View busCard;

    private TextView serverBadge, srvState, again, status;
    private final List<TextView> numbers = new ArrayList<>();

    // the Drive page's cards, for the selected bus
    private TextView busTitle, profileV, speedV, confidenceV, rateV;
    private TextView shownV;
    private FvView fv;
    private JumpGuardView guardView;
    private SparkLine rateLine;
    private int lastGraphSecond = -1;
    private int guardShown;                                  // readings of this bus already in the jump guard view

    private final MediaPlayer[] players = new MediaPlayer[2];
    private final Surface[] surfaces = new Surface[2];
    private final boolean[] prepared = new boolean[2];

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        kit = new UiKit(this);
        Intent in = getIntent();
        fleet = in != null && in.getBooleanExtra("restart", false) ? LiveFleet.restart(this) : LiveFleet.get(this);
        openDetail = in != null && in.getBooleanExtra("detail", false);
        setContentView(build());
        handler.post(tick);
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        qidk.start();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        visible = false;
        qidk.stop();
        for (MediaPlayer p : players) if (p != null) try { if (p.isPlaying()) p.pause(); } catch (Exception ignored) { }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        releasePlayers();
        if (isFinishing()) LiveFleet.stopAll();            // leaving the demo frees the NPU
    }

    // ---------------------------------------------------------------------------------------------

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            try { update(); } catch (Exception ignored) { }
            handler.postDelayed(this, 250);
        }
    };

    private void update() {
        FleetLink link = fleet.link;
        boolean on = link != null && link.connected;
        serverBadge.setText(on ? "●  SERVER CONNECTED" : "○  FINDING SERVER");
        UiKit.tint(serverBadge, on ? UiKit.GREEN : 0x26FFFFFF);
        showServer(link);
        if (fleet.problem != null) { status.setText(fleet.problem); status.setVisibility(View.VISIBLE); return; }
        if (!fleet.ready) { status.setText(fleet.status); status.setVisibility(View.VISIBLE); return; }
        status.setVisibility(View.GONE);
        if (bus == null) select(getIntent() != null ? getIntent().getIntExtra("bus", 1) : 1);
        if (openDetail && bus != null) { openDetail = false; openBus(); }
        again.setVisibility(fleet.finished ? View.VISIBLE : View.GONE);

        // the 15 numbers in the colour of each bus's reading shown
        for (int k = 0; k < numbers.size() && k < fleet.buses.size(); k++) {
            LiveFleet.Bus b = fleet.buses.get(k);
            int cat = b.shown;
            TextView number = numbers.get(k);
            int color = cat >= 0 ? ClassBars.COLORS[cat] : UiKit.MUTED;
            ((GradientDrawable) number.getBackground()).setColor(b == bus ? UiKit.INK : (color & 0xFFFFFF) | 0x16000000);
            ((GradientDrawable) number.getBackground()).setStroke(kit.dp(1), b == bus ? UiKit.INK : (color & 0xFFFFFF) | 0x66000000);
            number.setTextColor(b == bus ? 0xFFFFFFFF : UiKit.INK);
            number.setSelected(b == bus);
            number.setContentDescription(b.name + (b == bus ? ", selected" : "") + (cat >= 0 ? ", " + ClassBars.NAMES[cat] : ""));
        }
        syncVideos();
        showBus();
    }

    /** The selected bus, as the Drive page shows its drive. */
    private void showBus() {
        LiveFleet.Bus b = bus;
        int head = (int) Math.min(b.n - 1, fleet.driveS());
        int shown = b.shown;
        profileV.setText(fleet.saver ? "POWER SAVER" : "BURST");
        UiKit.tint(profileV, fleet.saver ? UiKit.TEAL : UiKit.ORANGE);
        speedV.setText(String.format(Locale.US, "%.0f", b.speed[head]));
        confidenceV.setText(shown < 0 ? "–" : String.format(Locale.US, "%.0f%%", 100 * b.shownConf));
        rateV.setText(String.valueOf(b.perSecond()));

        // the reading shown to the person in the bus
        if (shown < 0) {
            shownV.setText("Waiting");
            shownV.setTextColor(UiKit.MUTED);
            UiKit.tint(shownV, UiKit.SOFT);
        } else {
            shownV.setText(ClassBars.NAMES[shown]);
            shownV.setTextColor(shown >= 4 ? 0xFFFFFFFF : UiKit.INK);
            UiKit.tint(shownV, ClassBars.COLORS[shown]);
        }

        // the jump guard, reading by reading
        List<int[]> steps = b.lastSteps(20);
        int fresh = b.readings - guardShown;
        if (fresh > 0) {
            for (int[] s : steps.subList(Math.max(0, steps.size() - Math.min(fresh, steps.size())), steps.size()))
                guardView.add(s[0], s[1], s[2] == 1, s[3] == 1);
            guardShown = b.readings;
        }

        // its readings per second, once a second
        int sec = (int) fleet.driveS();
        if (sec != lastGraphSecond) { lastGraphSecond = sec; rateLine.add(b.perSecond(5000)); }

        // the QIDK and f(v)
        qidk.limit(fleet.limitC);
        DynamicRate.Point rp = b.ratePoint;
        if (rp != null) fv.set(rp.m, b.rateSpeed, rp.c, b.requestedHz);
    }

    private void select(int id) {
        if (!fleet.ready || fleet.buses.isEmpty()) return;
        LiveFleet.Bus pick = null;
        for (LiveFleet.Bus b : fleet.buses) if (b.id == id) pick = b;
        bus = pick != null ? pick : fleet.buses.get(0);
        busTitle.setText(bus.name);
        // the jump guard view starts again with this bus's last readings
        guardView.clear();
        for (int[] s : bus.lastSteps(20)) guardView.add(s[0], s[1], s[2] == 1, s[3] == 1);
        guardShown = bus.readings;
        rateLine.clear();
        releasePlayers();
        for (int i = 0; i < 2; i++) if (surfaces[i] != null) open(i);
        showBus();
    }

    // ---------------------------------------------------------------------------------------------
    // The selected bus's dashcam, on the fleet clock
    // ---------------------------------------------------------------------------------------------

    private void releasePlayers() {
        for (int i = 0; i < 2; i++) if (players[i] != null) { try { players[i].release(); } catch (Exception ignored) { } players[i] = null; prepared[i] = false; }
    }

    private void open(int which) {
        if (bus == null || surfaces[which] == null) return;
        try {
            MediaPlayer p = new MediaPlayer();
            p.setDataSource((which == 0 ? bus.frontVideo() : bus.rearVideo()).getAbsolutePath());
            p.setSurface(surfaces[which]);
            p.setVolume(0, 0);
            final LiveFleet.Bus forBus = bus;
            p.setOnPreparedListener(mp -> {
                if (forBus != bus) return;
                prepared[which] = true;
                mp.seekTo((int) fleet.videoMs(), MediaPlayer.SEEK_CLOSEST);
                if (!fleet.finished) mp.start();
            });
            p.prepareAsync();
            players[which] = p;
        } catch (Exception ignored) { }
    }

    private void syncVideos() {
        for (int i = 0; i < 2; i++) {
            MediaPlayer p = players[i];
            if (p == null || !prepared[i]) continue;
            if (fleet.finished) { if (p.isPlaying()) p.pause(); continue; }
            if (Math.abs(p.getCurrentPosition() - fleet.videoMs()) > 500) p.seekTo((int) fleet.videoMs(), MediaPlayer.SEEK_CLOSEST);
            if (!p.isPlaying()) p.start();
        }
    }

    private TextureView video(int which) {
        TextureView tv = new TextureView(this);
        tv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {        // fill the frame: crop the 16:9 sides
            float w = r - l, h = b - t;
            if (w <= 0 || h <= 0) return;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(Math.max(1f, (16f / 9f) / (w / h)), 1f, w / 2, h / 2);
            tv.setTransform(m);
        });
        tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { surfaces[which] = new Surface(st); open(which); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                if (players[which] != null) { players[which].release(); players[which] = null; prepared[which] = false; }
                surfaces[which] = null;
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
        return tv;
    }

    // ---------------------------------------------------------------------------------------------
    // Page
    // ---------------------------------------------------------------------------------------------

    private View build() {
        ScrollView[] sv = new ScrollView[1];
        LinearLayout page = kit.page(sv);
        scroll = sv[0];
        sv[0].setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        LinearLayout head = kit.header(page, "Fleet demo", null);
        LinearLayout server = kit.row((LinearLayout) head.getParent(), 12);
        serverBadge = kit.badge(server, "○  FINDING SERVER", 0x26FFFFFF);

        // the laptop server: where the city map is drawn (nothing is mapped on the QIDK)
        LinearLayout srv = kit.card(page, "Laptop server");
        srvState = kit.text(20, UiKit.MUTED, true);
        srvState.setText("Looking for the laptop…");
        srv.addView(srvState);
        status = kit.text(13, UiKit.MUTED, false);
        kit.add(srv, status, -1, 8);

        LinearLayout buses = kit.card(page, "Select a bus");
        buses.setPadding(kit.dp(12), kit.dp(12), kit.dp(12), kit.dp(12));
        for (int r = 0; r < 3; r++) {
            LinearLayout row = kit.row(buses, r == 0 ? 0 : 6);
            for (int k = 0; k < 5; k++) {
                int id = r * 5 + k + 1;
                TextView number = kit.text(15, UiKit.INK, true);
                number.setText(String.format(Locale.US, "%02d", id));
                number.setGravity(Gravity.CENTER);
                number.setBackground(kit.shape(UiKit.SOFT, 10));
                number.setOnClickListener(v -> select(id));
                kit.feedback(number);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, kit.dp(40), 1);
                if (k > 0) lp.setMarginStart(kit.dp(7));
                row.addView(number, lp);
                numbers.add(number);
            }
        }

        // ---- from here on: the Drive page, for the selected bus ----

        // front and rear side by side, and the three numbers under them
        LinearLayout c0 = kit.card(page, null);
        busCard = c0;
        c0.setPadding(kit.dp(2), kit.dp(10), kit.dp(2), kit.dp(8));
        busTitle = kit.text(20, UiKit.INK, true);
        busTitle.setText("Bus 1");
        busTitle.setPadding(kit.dp(10), 0, 0, kit.dp(8));
        c0.addView(busTitle);
        LinearLayout videos = kit.row(c0, 0);
        FrameLayout box = videoBox(videos, 0);
        box.addView(video(0), new FrameLayout.LayoutParams(-1, -1));
        FrameLayout rearBox = videoBox(videos, kit.dp(4));
        rearBox.addView(video(1), new FrameLayout.LayoutParams(-1, -1));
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

        // the reading shown to the person in the bus: the model's answer after the jump guard
        LinearLayout rc = kit.card(page, null);
        rc.setPadding(kit.dp(14), kit.dp(10), kit.dp(14), kit.dp(10));
        LinearLayout rr = kit.row(rc, 0);
        LinearLayout labels = new LinearLayout(this);
        labels.setOrientation(LinearLayout.VERTICAL);
        rr.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        TextView rt = kit.text(14, UiKit.INK, true);
        rt.setText("Reading shown");
        labels.addView(rt);
        TextView sub = kit.text(12, UiKit.MUTED, false);
        sub.setText("jump guard on");
        labels.addView(sub);
        shownV = kit.text(14, UiKit.INK, true);
        shownV.setText("Waiting");
        shownV.setGravity(Gravity.CENTER);
        shownV.setMaxLines(1);
        shownV.setPadding(kit.dp(12), kit.dp(6), kit.dp(12), kit.dp(6));
        shownV.setBackground(kit.shape(UiKit.SOFT, 100));
        rr.addView(shownV);

        // the jump guard at work, reading by reading
        LinearLayout jg = kit.card(page, "Jump guard");
        guardView = new JumpGuardView(this);
        kit.add(jg, guardView, JumpGuardView.heightDp(), 0);

        // its readings: the f(v) calculation, and just under it how many readings it really took
        LinearLayout rateCard = kit.card(page, "Readings");
        fv = new FvView(this, kit);
        kit.add(rateCard, fv, -1, 0);
        LinearLayout rb = kit.box(rateCard, null);
        rateLine = new SparkLine(this, "Readings per second", "/s", "%.2f", UiKit.BLUE, 30);
        kit.add(rb, rateLine, 110, 0);

        // the QIDK: power saver starts 10% above the NPU's temperature when the run began (no slider)
        LinearLayout gaugeCard = kit.card(page, "QIDK");
        gaugeCard.setPadding(kit.dp(14), kit.dp(12), kit.dp(14), kit.dp(8));
        qidk = new QidkPanel(this, kit, QidkStats.FLEET);
        qidk.gauge(gaugeCard, 215);
        qidk.temperature(gaugeCard);

        again = kit.action(page, "Run again", UiKit.BLUE, v -> {
            LiveFleet.restart(this);
            recreate();
        });
        ((LinearLayout.LayoutParams) again.getLayoutParams()).setMargins(kit.dp(16), kit.dp(12), kit.dp(16), 0);
        again.setVisibility(View.GONE);
        kit.home(page);
        // the bus's cards to the same narrow edge as its footage, as on the Drive page
        for (int i = page.indexOfChild(busCard); i >= 0 && i < page.getChildCount(); i++) {
            ViewGroup.LayoutParams lp = page.getChildAt(i).getLayoutParams();
            if (lp instanceof LinearLayout.LayoutParams && ((LinearLayout.LayoutParams) lp).leftMargin == kit.dp(16)) {
                ((LinearLayout.LayoutParams) lp).leftMargin = kit.dp(8);
                ((LinearLayout.LayoutParams) lp).rightMargin = kit.dp(8);
            }
        }
        return sv[0];
    }

    /** Bring the selected bus into view (asked from home). */
    private void openBus() {
        if (busCard != null) scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, busCard.getTop() - kit.dp(12))));
    }

    /** Connected (over Wi-Fi or USB) or still searching. */
    private void showServer(FleetLink link) {
        boolean on = link != null && link.connected;
        String addr = link == null || link.server() == null ? null : link.server().replace("http://", "");
        boolean usb = addr != null && addr.startsWith("localhost");
        srvState.setText(on ? (usb ? "● Connected over USB" : "● Connected over Wi-Fi") : "○ Looking for the laptop…");
        srvState.setTextColor(on ? UiKit.GREEN : UiKit.MUTED);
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
