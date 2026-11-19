package com.qcom.aistack_objdetect;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;

/** Power, energy and temperature during a benchmark run. */
public class PowerMonitor {

    private static final String TAG = "PowerMonitor";
    private static final int SAMPLE_MS = 100;
    private static final double MIN_REAL_WATTS = 0.5;

    public static class Report {
        public boolean powerAvailable;
        public double idleWatts, runWatts;
        public double energyPerPredictionMj;      // millijoules
        public float npuStartC, npuEndC, cpuStartC, cpuEndC;
        public String powerMode;

        /** How many predictions one watt-hour of battery is worth (3600 J per Wh). */
        public long predictionsPerWh() {
            return energyPerPredictionMj > 0 ? Math.round(3600.0 / (energyPerPredictionMj / 1000.0)) : 0;
        }
    }

    private final Context ctx;
    private final BatteryManager battery;
    private volatile boolean running;
    private Thread sampler;
    private double sumWatts;
    private int samples;
    private final Report report = new Report();

    public PowerMonitor(Context ctx, String powerMode) {
        this.ctx = ctx;
        this.battery = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
        report.powerMode = powerMode;
    }

    /** Step 1: note the start temperatures and start sampling while the benchmark runs. */
    public void startRun() {
        report.npuStartC = npuTemp();
        report.cpuStartC = cpuTemp();
        startSampling();
    }

    /** Step 2: stop and work out the numbers. */
    public Report finishRun(int predictions, long runMs) {
        report.runWatts = stopSampling();
        report.npuEndC = npuTemp();
        report.cpuEndC = cpuTemp();
        // A Snapdragon 8 Gen 3 under NPU load draws watts. Readings below 0.5 W mean the device only has a stub
        // battery (e.g. the QIDK on its power adapter), so we report the power as unavailable instead of guessing.
        report.powerAvailable = report.runWatts >= MIN_REAL_WATTS && report.runWatts > report.idleWatts;
        double extraWatts = Math.max(0, report.runWatts - report.idleWatts);
        if (report.powerAvailable && predictions > 0) report.energyPerPredictionMj = extraWatts * (runMs / 1000.0) / predictions * 1000.0;
        Log.i(TAG, String.format("idle %.3f W, run %.3f W, %.3f mJ/prediction, NPU %.1f->%.1f C, CPU %.1f->%.1f C",
                report.idleWatts, report.runWatts, report.energyPerPredictionMj,
                report.npuStartC, report.npuEndC, report.cpuStartC, report.cpuEndC));
        return report;
    }

    // ---------------------------------------------------------------------------------------------

    private void startSampling() {
        sumWatts = 0;
        samples = 0;
        running = true;
        sampler = new Thread(() -> {
            while (running) {
                double w = watts();
                if (w > 0) { sumWatts += w; samples++; }
                try { Thread.sleep(SAMPLE_MS); } catch (InterruptedException e) { return; }
            }
        }, "power-sampler");
        sampler.start();
    }

    private double stopSampling() {
        running = false;
        try { sampler.join(); } catch (InterruptedException ignored) { }
        return samples > 0 ? sumWatts / samples : 0;
    }

    /** Instant battery power in watts (0 if the device does not report current). */
    private double watts() {
        long microAmps = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        Intent status = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int milliVolts = status != null ? status.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) : 0;
        if (microAmps == Long.MIN_VALUE || microAmps == 0 || milliVolts <= 0) return 0;
        // Sign convention differs between devices (negative = discharging on many), so use the size only.
        return Math.abs(microAmps) / 1e6 * milliVolts / 1e3;
    }

    // ---------------------------------------------------------------------------------------------
    // Temperatures (degrees C) from /sys/class/thermal, found by sensor name
    // ---------------------------------------------------------------------------------------------

    static float npuTemp() {
        return Math.max(zoneTemp("nsphvx-0", false), zoneTemp("nsphmx-0", false));
    }

    static float cpuTemp() {
        return zoneTemp("cpu-", true);   // hottest CPU core
    }

    static float zoneTemp(String name, boolean prefix) {
        float best = 0;
        File[] zones = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zones == null) return 0;
        for (File z : zones) {
            String type = readLine(new File(z, "type"));
            if (type == null || !(prefix ? type.startsWith(name) : type.equals(name))) continue;
            String t = readLine(new File(z, "temp"));
            try { best = Math.max(best, Integer.parseInt(t.trim()) / 1000f); } catch (Exception ignored) { }
        }
        return best;
    }

    private static String readLine(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        } catch (Exception e) {
            return null;
        }
    }
}
