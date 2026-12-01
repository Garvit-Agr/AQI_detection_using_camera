package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;
import java.io.File;
import java.util.Arrays;
import java.util.Locale;

/** Interactive hardware measurements using the installed photo workload. */
final class DeviceLabPanel {
    private final AppCompatActivity host;
    static { System.loadLibrary("objectdetectionYoloNas"); }
    private final Handler main = new Handler(Looper.getMainLooper());
    private UiKit ui;
    private TextView throughput, latency, temperature, status, profile, limitText, fullButton, adaptiveButton;
    private LiveChart heat, rates, times, cpu;
    private LabStagesView stages;
    private volatile boolean active, adaptive = true;
    private volatile int limitC = 75;
    private Thread worker;
    private final Object samples = new Object();
    private long completed;
    private double totalNs, readNs, preNs, npuNs, postNs;
    private volatile double targetHz = 10;
    private volatile String power = "burst";
    private long lastSample, lastCpu;

    DeviceLabPanel(AppCompatActivity host) { this.host = host; }

    LinearLayout build() {
        ui = new UiKit(host);
        LinearLayout page = new LinearLayout(host);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout controls = ui.card(page, null);
        TextView model = ui.text(13, UiKit.INK, true);
        model.setText(ModelChoice.label(ModelChoice.model(host), ModelChoice.side(host)));
        controls.addView(model);
        LinearLayout buttons = ui.row(controls, 12);
        fullButton = ui.pill(buttons, "Full Load", v -> { adaptive = false; paintMode(); });
        adaptiveButton = ui.pill(buttons, "Adaptive", v -> { adaptive = true; paintMode(); });
        LinearLayout limit = ui.row(controls, 14);
        TextView label = ui.text(12, UiKit.MUTED, true); label.setText("Power saver at");
        limit.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        limitText = ui.text(18, UiKit.RED, true); limit.addView(limitText);
        SeekBar slider = new SeekBar(host); slider.setMax(60); slider.setProgress(limitC - 35);
        slider.setContentDescription("Power saver temperature limit");
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar b, int value, boolean user) { limitC = value + 35; limitText.setText(limitC + " °C"); heat.limit(limitC, "Limit"); }
            public void onStartTrackingTouch(SeekBar b) { }
            public void onStopTrackingTouch(SeekBar b) { }
        });
        ui.add(controls, slider, 40, 6); limitText.setText(limitC + " °C");
        LinearLayout metrics = ui.card(page, null);
        LinearLayout nums = ui.row(metrics, 0);
        throughput = ui.stat(nums, "Inferences / s", UiKit.BLUE);
        latency = ui.stat(nums, "Latency · ms", UiKit.PURPLE);
        temperature = ui.stat(nums, "NPU · °C", UiKit.RED);
        LinearLayout info = ui.row(metrics, 12);
        status = ui.text(11, UiKit.MUTED, false); status.setText("Loading workload…");
        info.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        profile = ui.badge(info, "LOADING", UiKit.BLUE);
        heat = chart(page, "Chip temperatures", "°C", new String[]{"NPU", "CPU", "GPU"}, new int[]{UiKit.RED, UiKit.ORANGE, UiKit.PURPLE}, 185);
        heat.limit(limitC, "Limit");
        rates = chart(page, "Inference rate", "/s", new String[]{"Completed", "Requested"}, new int[]{UiKit.BLUE, UiKit.TEAL}, 170);
        rates.bands("Adaptive", 0x152864E8);
        LinearLayout breakdown = ui.card(page, "Where the time goes");
        stages = new LabStagesView(host); ui.add(breakdown, stages, 155, 0);
        times = chart(page, "Processing latency", "ms", new String[]{"Total", "NPU call"}, new int[]{UiKit.PURPLE, UiKit.BLUE}, 170);
        cpu = chart(page, "App CPU activity", "%", new String[]{"One core = 100%"}, new int[]{UiKit.ORANGE}, 160);
        TextView note = ui.text(11, UiKit.MUTED, false);
        note.setText("Fixed weather input for repeatable timing. Latency includes file decode and processing; pacing waits are excluded.");
        ui.add(ui.card(page, null), note, -1, 0);
        paintMode(); return page;
    }

    private LiveChart chart(LinearLayout page, String title, String unit, String[] names, int[] colors, int height) {
        LiveChart chart = new LiveChart(host, unit, names, colors);
        ui.add(ui.card(page, title), chart, height, 0); return chart;
    }
    private void paintMode() {
        UiKit.pillOn(fullButton, !adaptive, UiKit.BLUE);
        UiKit.pillOn(adaptiveButton, adaptive, UiKit.GREEN);
    }
    void start() {
        if (active) return;
        active = true;
        if (worker == null || !worker.isAlive()) startWorker();
        lastSample = SystemClock.elapsedRealtime(); lastCpu = Process.getElapsedCpuTime();
        main.postDelayed(tick, 1000);
    }
    boolean stop() {
        active = false; main.removeCallbacks(tick);
        if (worker != null) worker.interrupt();
        try { if (worker != null) worker.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return worker == null || !worker.isAlive();
    }
    private void startWorker() { worker = new Thread(this::work, "device-lab"); worker.start(); }
    private void say(String s) { main.post(() -> status.setText(s)); }
    private void work() {
        QNNHelper helper = new QNNHelper(host.getApplication());
        try {
            File front = new File(host.getFilesDir(), "New_front"), rear = new File(host.getFilesDir(), "New_rear");
            String[] names = front.list((dir, name) -> new File(rear, name).isFile() && (name.endsWith(".png") || name.endsWith(".jpg")));
            if (names == null || names.length == 0) { say("Benchmark photos are missing"); return; }
            Arrays.sort(names);
            if (!helper.loadingMODELS("libQnnHtp.so", ModelChoice.lib(host), "burst")) throw new IllegalStateException("NPU model could not load");
            power = "burst";
            helper.setTta(true);
            float[] weather = DriveSources.weather(28, 50, "Winter", false);
            DynamicRate rule = new DynamicRate();
            int index = 0; double readingS = .1, confidence = -1;
            long decisionAt = 0, nextDue = 0; boolean saver = false, previousAdaptive = adaptive;
            int previousLimit = limitC;
            while (active && !Thread.currentThread().isInterrupted()) {
                long now = SystemClock.elapsedRealtime();
                if (previousAdaptive != adaptive || previousLimit != limitC) { nextDue = now; decisionAt = 0; previousAdaptive = adaptive; previousLimit = limitC; }
                if (now - decisionAt >= 1000) {
                    double npu = validTemp(PowerMonitor.npuTemp()), cpuC = validTemp(PowerMonitor.cpuTemp());
                    boolean nextSaver = adaptive && Double.isFinite(npu) && (saver ? npu >= limitC - 4 : npu >= limitC);
                    String nextPower = nextSaver ? "power_saver" : "burst";
                    if (!nextPower.equals(power)) {
                        if (!helper.setPerfProfile(nextPower)) throw new IllegalStateException("Power profile change failed");
                        power = nextPower;
                    }
                    saver = nextSaver;
                    DynamicRate.Inputs in = new DynamicRate.Inputs();
                    in.readingS = readingS; in.cameraFps = 1000; in.npuLimitC = limitC;
                    in.npuC = Double.isFinite(npu) ? npu : 0; in.cpuC = Double.isFinite(cpuC) ? cpuC : 0;
                    in.confidence = confidence;
                    targetHz = adaptive ? rule.update(in, now).rate : 1 / Math.max(.001, readingS);
                    decisionAt = now;
                }
                if (adaptive && now < nextDue) { Thread.sleep(Math.min(50, nextDue - now)); continue; }
                long start = System.nanoTime();
                Mat f = null, r = null;
                try {
                    String name = names[(int)((index++ * 37L) % names.length)];
                    f = load(new File(front, name)); r = load(new File(rear, name));
                    long decoded = System.nanoTime();
                    QNNHelper.Timing t = new QNNHelper.Timing();
                    float[] out = helper.inferAQITimed(QNNHelper.MAIN, f, r, weather, t);
                    long elapsed = System.nanoTime() - start;
                    if (out == null || out.length != 6) throw new IllegalStateException("No inference output");
                    double max = -Double.MAX_VALUE, sum = 0;
                    for (float v : out) max = Math.max(max, v);
                    for (float v : out) sum += Math.exp(v - max);
                    confidence = 1 / sum; readingS = .85 * readingS + .15 * elapsed / 1e9;
                    synchronized (samples) {
                        completed++; totalNs += elapsed; readNs += decoded - start;
                        npuNs += t.npuNs; postNs += t.treesNs;
                        preNs += Math.max(0, elapsed - (decoded - start) - t.npuNs - t.treesNs);
                    }
                } finally { if (f != null) f.release(); if (r != null) r.release(); }
                nextDue = SystemClock.elapsedRealtime() + (adaptive
                        ? Math.max(0, (long)(1000 / Math.max(.06, targetHz) - (System.nanoTime() - start) / 1e6)) : 0);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.e("DeviceLab", "Workload failed", e); say(e.getMessage());
        } finally {
            helper.unloadQNN();
            boolean interrupted = Thread.currentThread().isInterrupted();
            if (interrupted) main.postDelayed(() -> { if (active && !worker.isAlive()) startWorker(); }, 150);
        }
    }
    private static Mat load(File file) {
        Bitmap bitmap = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bitmap == null) throw new IllegalStateException("Could not read " + file.getName());
        Mat mat = new Mat();
        try { Utils.bitmapToMat(bitmap, mat); return mat; }
        finally { bitmap.recycle(); }
    }
    private static double validTemp(double t) { return t > 0 && t < 150 ? t : Double.NaN; }
    private static String number(double v) { return Double.isFinite(v) ? String.format(Locale.US, "%.1f", v) : "–"; }
    private final Runnable tick = new Runnable() {
        public void run() {
            if (!active) return;
            long now = SystemClock.elapsedRealtime(), cpuNow = Process.getElapsedCpuTime();
            double dt = Math.max(.001, (now - lastSample) / 1000.0), count, total, read, pre, npu, post;
            synchronized (samples) {
                count = completed; total = totalNs; read = readNs; pre = preNs; npu = npuNs; post = postNs;
                completed = 0; totalNs = readNs = preNs = npuNs = postNs = 0;
            }
            double npuC = validTemp(PowerMonitor.npuTemp());
            throughput.setText(number(count / dt)); latency.setText(count > 0 ? number(total / count / 1e6) : "–"); temperature.setText(number(npuC));
            profile.setText(power.equals("power_saver") ? "SAVER" : "BURST"); UiKit.tint(profile, power.equals("power_saver") ? UiKit.GREEN : UiKit.ORANGE);
            if (count > 0) status.setText("NPU · measured on this device");
            heat.add(new double[]{npuC, validTemp(PowerMonitor.cpuTemp()), validTemp(DriveSensors.gpuTemp())}, power.equals("power_saver"));
            rates.add(new double[]{count / dt, targetHz}, adaptive);
            times.add(new double[]{count > 0 ? total / count / 1e6 : Double.NaN, count > 0 ? npu / count / 1e6 : Double.NaN}, false);
            cpu.add(new double[]{(cpuNow - lastCpu) / (dt * 10)}, false);
            if (count > 0) stages.set(new double[]{read, pre, npu, post}, count * 1e6);
            lastSample = now; lastCpu = cpuNow;
            Log.i("DeviceLab", String.format(Locale.US, "mode=%s profile=%s fps=%.2f target=%.2f npu=%.1f latency=%.2f", adaptive ? "adaptive" : "full", power, count / dt, targetHz, npuC, count > 0 ? total / count / 1e6 : 0));
            main.postDelayed(this, 1000);
        }
    };
}
