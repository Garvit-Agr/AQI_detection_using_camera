package com.qcom.aistack_objdetect;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The QIDK, live, as one section that is the same on every page that runs a model: a temperature gauge and the
 * headline numbers, where the time of a reading goes, the recent temperatures and NPU load
 * and the current reading's class probabilities. Sensors are read on one background
 * thread once a second; the page feeds QidkStats.
 */
final class QidkPanel {

    private final Activity a;
    private final UiKit ui;
    private final QidkStats stats;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ThermoGauge gauge;
    private TextView rateV, latencyV, busyV, memoryV, modeV;
    private LabStagesView stages;
    private LiveChart heatChart, loadChart;
    private SparkLine rateLine;
    private ClassBars probs;
    private volatile Thread sampler;
    private volatile boolean recording = true;                       // graphs only draw while this is on
    private final java.util.List<Double> rates = new java.util.ArrayList<>();   // readings per second, one a second, while recording
    private LinearLayout rateBox;

    QidkPanel(Activity a, UiKit ui, QidkStats stats) {
        this.a = a;
        this.ui = ui;
        this.stats = stats;
    }

    /** Places the gauge somewhere of the page's choosing (then build() leaves it out). */
    ThermoGauge gauge(LinearLayout parent) { return gauge(parent, 240); }

    ThermoGauge gauge(LinearLayout parent, int heightDp) {
        gauge = new ThermoGauge(a);
        ui.add(parent, gauge, heightDp, 8);
        return gauge;
    }

    /** Places the temperature chart (CPU · NPU · GPU) where the page wants it; build() then leaves it out. */
    LiveChart temperature(LinearLayout parent) {
        LinearLayout box = ui.box(parent, "Temperature");
        heatChart = new LiveChart(a, "°", new String[]{"CPU", "NPU", "GPU"},
                new int[]{UiKit.BLUE, UiKit.RED, UiKit.GREEN})                  // three clearly different hues
                .legend(14).keep(30);
        ui.add(box, heatChart, 220, 0);
        return heatChart;
    }

    /** Places the readings-per-second line (last 30 s) where the page wants it; build() then leaves it out. */
    SparkLine rate(LinearLayout parent) {
        LinearLayout rb = ui.box(parent, null);
        rateBox = rb;
        rateLine = new SparkLine(a, "Readings per second", "/s", "%.1f", UiKit.BLUE, 30);
        ui.add(rb, rateLine, 110, 0);
        return rateLine;
    }

    /** Places the NPU load chart (last 30 s) where the page wants it; build() then leaves it out. */
    LiveChart load(LinearLayout parent) {
        LinearLayout lb = ui.box(parent, "NPU load");
        loadChart = new LiveChart(a, "%", new String[]{"NPU busy"}, new int[]{UiKit.TEAL})
                .range(0, 100).bands("power saver", 0x1A13B5C8).legend(14).keep(30);
        ui.add(lb, loadChart, 190, 0);
        return loadChart;
    }

    /** A small card with only where the time of a reading goes and the readings per second (no live numbers). */
    LinearLayout readings(LinearLayout page) {
        LinearLayout card = ui.card(page, "Readings");
        LinearLayout split = ui.box(card, "Where the time goes");
        stages = new LabStagesView(a).labels(QidkStats.STAGES);
        ui.add(split, stages, 145, 0);
        rate(card);
        return card;
    }

    /** Adds the one QIDK card to the page and returns it, for page controls. */
    LinearLayout build(LinearLayout page) {
        LinearLayout card = ui.card(page, "QIDK · live");
        if (gauge == null) gauge(card);
        modeV = ui.text(12, UiKit.MUTED, true);
        modeV.setText("Waiting for the model");
        ui.add(card, modeV, -1, 4);
        LinearLayout r1 = ui.row(card, 12);
        rateV = ui.stat(r1, "Readings/s", UiKit.BLUE);
        latencyV = ui.stat(r1, "Latency ms", UiKit.PURPLE);
        busyV = ui.stat(r1, "NPU %", UiKit.TEAL);
        memoryV = ui.stat(r1, "RAM MB", UiKit.INK);

        LinearLayout split = ui.box(card, "Where the time goes");
        stages = new LabStagesView(a).labels(QidkStats.STAGES);
        ui.add(split, stages, 145, 0);

        // readings per second: just the number and a thin line of the last 30 s
        if (rateLine == null) rate(card);

        if (heatChart == null) temperature(card);

        if (loadChart == null) load(card);

        LinearLayout pb = ui.box(card, "Class probabilities for the current reading");
        probs = new ClassBars(a);
        ui.add(pb, probs, 185, 0);
        return card;
    }

    private void heading(LinearLayout card, String title) {
        TextView t = ui.text(14, UiKit.INK, true);
        t.setText(title);
        ui.add(card, t, -1, 20);
    }

    /** The power-saver limit (gauge marker and temperature line); NaN hides it. */
    void limit(double c) {
        if (gauge != null) gauge.limit(c);
        if (heatChart != null) heatChart.limit(c, Double.isNaN(c) ? "" : String.format(Locale.US, "limit %.0f °C", c));
    }

    /** The box holding the readings-per-second line (after rate() or readings()). */
    LinearLayout rateBox() { return rateBox; }

    /** Graphs draw only while recording (on by default); a page turns it off until its run starts. */
    void recording(boolean on) { recording = on; }

    /** The readings per second of the recording so far, one value a second. */
    synchronized java.util.List<Double> rates() { return new java.util.ArrayList<>(rates); }

    /** A new run: empty charts. */
    void clear() {
        synchronized (this) { rates.clear(); }
        stats.reset();
        for (LiveChart c : new LiveChart[]{heatChart, loadChart}) if (c != null) c.clear();
        if (rateLine != null) rateLine.clear();
    }

    void start() {
        if (sampler != null) return;
        Thread t = new Thread(this::sample, "qidk-panel");
        sampler = t;
        t.start();
    }

    void stop() {
        Thread t = sampler;
        sampler = null;
        if (t != null) t.interrupt();
    }

    private void sample() {
        long last = SystemClock.elapsedRealtime();
        while (sampler == Thread.currentThread()) {
            QidkSensors.Snapshot s = QidkSensors.snapshot(a);
            long now = SystemClock.elapsedRealtime();
            QidkStats.Window w = stats.take(now - last);
            double sec = Math.max(.001, (now - last) / 1000.0);
            last = now;
            boolean saver = stats.saver();
            double requested = stats.requested();
            String mode = stats.mode();
            main.post(() -> show(s, w, sec, saver, requested, mode));
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
        }
    }

    private void show(QidkSensors.Snapshot s, QidkStats.Window w, double sec, boolean saver, double requested, String mode) {
        if (a.isFinishing()) return;
        double rate = w.count / sec, latency = w.count > 0 ? sum(w.stageMs) : Double.NaN;
        if (gauge != null) gauge.set(s.npuC, String.format(Locale.US, "CPU %s°  ·  GPU %s°", whole(s.cpuC), whole(s.gpuC)));
        if (heatChart != null && recording) heatChart.add(new double[]{s.cpuC, s.npuC, s.gpuC}, false);
        if (modeV != null) {                                   // the full card; a page may place only some parts
            if (!mode.isEmpty()) modeV.setText(mode + (saver ? "  ·  POWER SAVER" : ""));
            rateV.setText(String.format(Locale.US, rate >= 10 ? "%.0f" : "%.1f", rate));
            latencyV.setText(Double.isFinite(latency) ? String.format(Locale.US, latency >= 100 ? "%.0f" : "%.1f", latency) : "–");
            busyV.setText(String.format(Locale.US, "%.0f", w.npuBusyPct));
            memoryV.setText(Double.isFinite(s.appMb) ? String.format(Locale.US, "%.0f", s.appMb) : "–");
        }
        if (recording) synchronized (this) { rates.add(rate); }
        if (stages != null && recording && w.count > 0) stages.set(new double[]{w.stageMs[0], w.stageMs[1], w.stageMs[2], w.stageMs[3]}, 1);
        if (loadChart != null && recording) loadChart.add(new double[]{w.npuBusyPct}, saver);
        if (rateLine != null && recording) rateLine.add(rate);
        if (probs != null && w.probs != null) probs.set(w.probs, -1);
    }

    private static double sum(double[] v) {
        double t = 0;
        for (double x : v) if (Double.isFinite(x)) t += x;
        return t;
    }

    private static String whole(double v) { return Double.isFinite(v) ? String.format(Locale.US, "%.0f", v) : "–"; }
}
