package com.qcom.aistack_objdetect;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Watches the camera between readings, cheaply, so a sudden change in the scene is not missed.
 *
 * Four times a second it reads 4 numbers from the newest frame on the CPU (HazeFeatures, ~2 ms):
 *   haze        dark channel: haze lifts the darkest pixels
 *   visibility  contrast of the top third (sky and distance)
 *   brightness  mean brightness
 *   colour      blue / red of the top third (blue sky against a grey-brown one)
 * Each is compared with its own recent normal value (a ~10 s running average) and its usual wobble (running mean
 * absolute deviation). change = how far it is from normal, in units of that wobble. Sharpness is left out on
 * purpose: a bump blurs a frame without the air changing.
 *
 * If any change stays above TRIGGER for 2 checks in a row (0.5 s), it asks for an extra reading at once, unless a
 * reading was taken in the last MIN_GAP_MS. The NPU is idle almost all the time, so the extra reading is cheap.
 */
public class ChangeWatcher {

    public static final String[] NAMES = {"haze", "visibility", "brightness", "colour"};
    private static final int[] FEATURE = {0, 1, 4, 5};          // positions in HazeFeatures.of()
    private static final double[] FLOOR = {0.02, 0.015, 0.03, 0.08};   // smallest wobble that counts, per number
    public static final double TRIGGER = 3.0;
    public static final long PERIOD_MS = 250;
    public static final long MIN_GAP_MS = 5000;
    private static final double BASE_TAU_S = 10, SPREAD_TAU_S = 20;
    public static final long HISTORY_MS = 120_000;

    /** One check. */
    public static class Point {
        public long timeMs;
        public double[] value = new double[NAMES.length];        // the raw numbers
        public double[] change = new double[NAMES.length];       // distance from normal, in wobbles
        public int worst;                                        // which number changed most
        public double score;                                     // its change
    }

    /** A reading: taken by the rule, or triggered by a change (then which number and how much). */
    public static class Reading {
        public long timeMs;
        public boolean triggered;
        public String what = "";
        public double score;
    }

    private final double[] base = new double[NAMES.length], spread = new double[NAMES.length];
    private boolean started;
    private int above;
    private long lastMs;
    private final ArrayDeque<Point> history = new ArrayDeque<>();
    private final ArrayDeque<Reading> readings = new ArrayDeque<>();
    private int triggered, byRule;

    /** Feeds one check (the 6 HazeFeatures of the newest front frame). Returns a reason if a reading should be taken now. */
    public synchronized String add(double[] haze, long nowMs, long lastReadingMs) {
        Point p = new Point();
        p.timeMs = nowMs;
        double dt = started ? Math.max(0.05, (nowMs - lastMs) / 1000.0) : 0;
        lastMs = nowMs;
        for (int i = 0; i < NAMES.length; i++) {
            double x = haze[FEATURE[i]];
            p.value[i] = x;
            if (!started) { base[i] = x; spread[i] = FLOOR[i]; continue; }
            double dev = Math.abs(x - base[i]);
            p.change[i] = dev / Math.max(FLOOR[i], 2 * spread[i]);
            if (p.change[i] > p.score) { p.score = p.change[i]; p.worst = i; }
            // learn what is normal now (a big jump is only half-learned, so a lasting change keeps standing out a while)
            double a = 1 - Math.exp(-dt / BASE_TAU_S), b = 1 - Math.exp(-dt / SPREAD_TAU_S);
            base[i] += (p.change[i] > TRIGGER ? 0.5 * a : a) * (x - base[i]);
            spread[i] += b * (Math.min(dev, 5 * Math.max(FLOOR[i], spread[i])) - spread[i]);
        }
        started = true;
        history.addLast(p);
        while (!history.isEmpty() && nowMs - history.peekFirst().timeMs > HISTORY_MS) history.removeFirst();
        above = p.score > TRIGGER ? above + 1 : 0;
        if (above >= 2 && nowMs - lastReadingMs >= MIN_GAP_MS) {
            above = 0;
            return String.format(java.util.Locale.US, "%s %s %.1f×", NAMES[p.worst],
                    p.value[p.worst] >= base[p.worst] ? "↑" : "↓", p.score);
        }
        return null;
    }

    /** Notes a reading for the graph. */
    public synchronized void addReading(long timeMs, String triggerReason, double score) {
        Reading r = new Reading();
        r.timeMs = timeMs;
        r.triggered = triggerReason != null;
        r.what = triggerReason == null ? "" : triggerReason;
        r.score = score;
        readings.addLast(r);
        if (r.triggered) triggered++; else byRule++;
        while (!readings.isEmpty() && timeMs - readings.peekFirst().timeMs > HISTORY_MS) readings.removeFirst();
    }

    public synchronized List<Point> history() { return new ArrayList<>(history); }
    public synchronized List<Reading> readings() { return new ArrayList<>(readings); }
    public synchronized int triggeredCount() { return triggered; }
    public synchronized int ruleCount() { return byRule; }
    public synchronized Point last() { return history.peekLast(); }
}
