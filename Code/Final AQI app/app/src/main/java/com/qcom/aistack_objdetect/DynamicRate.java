package com.qcom.aistack_objdetect;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How often the unit looks, decided once a second from everything it knows:
 *
 *     rate = floor + (ceiling - floor) x headroom x need
 *
 *   floor     the slowest rate that still misses no real change (Nyquist): 0.06 + speed / 335 from the TRAQID drives,
 *             with the standing-still part scaled by how fast the areas around here really go stale (learned by
 *             the map: AreaMap.Cell.staleS)
 *   ceiling   the most the unit can do: the camera's frame rate and the measured time of one whole reading
 *   headroom  0..1, what the unit can afford: NPU and CPU temperature against their limits (looking 30 s ahead at
 *             the rate they are rising), and power (car charger, or the battery level)
 *   need      0..1, what one more reading is worth now: the largest of
 *               change   the change watch (the scene is changing)
 *               unsure   the model was not confident in its last reading (counted less where the area is already
 *                        well known from many readings)
 *               map      the areas ahead are uncertain (never read, read long ago, changeable) or high
 *
 * The rate never goes below the floor. It rises quickly and falls slowly, so it does not flap.
 */
public class DynamicRate {

    public static final double NPU_LIMIT_C = 85, CPU_LIMIT_C = 95, BAND_C = 20;     // headroom falls to 0 over the last 20 °C
    public static final long HISTORY_MS = 120_000;
    private static final double UP_S = 2, DOWN_S = 8;

    public static class Inputs {
        public double speedKmh, cameraFps = 30, readingS = 1;       // readingS: measured wall time of one reading
        public double npuC, cpuC;
        public double npuLimitC = NPU_LIMIT_C;
        public boolean charging = true;
        public int batteryPct = -1;
        public double changeScore;                                  // ChangeWatcher: 3 = its trigger level
        public double confidence = -1;                              // of the last reading, -1 = none yet
        public double mapNeed = -1;                                 // 0..1, -1 = no position
        public double areaConf = -1;                                // how sure the map is of the area the unit is in, -1 = no position
        public String mapWhy = "";
        public double localStaleS = Double.NaN;                     // learned around here; NaN = not known yet
    }

    /** One second of the decision, for the screen. */
    public static class Point {
        public long timeMs;
        public double floor, ceiling, headroom, need, rate, target;
        public double m, c; // effective coefficients, including ramping: rate = m * speedKmh + c
        public double needChange, needUnsure, needMap;
        public String needWhy = "", headroomWhy = "", floorWhy = "";
    }

    private final ArrayDeque<Point> history = new ArrayDeque<>();
    private double smoothed = -1, lastNpuC = Double.NaN, npuSlope, readingS = -1;
    private long lastMs;

    public synchronized Point update(Inputs in, long nowMs) {
        double dt = lastMs == 0 ? 1 : Math.max(0.2, (nowMs - lastMs) / 1000.0);
        lastMs = nowMs;
        Point p = new Point();
        p.timeMs = nowMs;

        // floor: Nyquist, its standing-still part following how fast the air here really changes
        double scale = Double.isNaN(in.localStaleS) ? 1 : Math.max(0.5, Math.min(3, AreaMap.TAU_S / in.localStaleS));
        p.floor = 0.06 * scale + in.speedKmh / 335.0;
        p.floorWhy = Double.isNaN(in.localStaleS) ? "Local history not available yet"
                : String.format(Locale.US, "Local history × %.1f: areas here change in ~%.0f s", scale, in.localStaleS);

        // ceiling: measured
        readingS = readingS < 0 ? in.readingS : 0.85 * readingS + 0.15 * in.readingS;     // readings take 3 to 5 looks: average
        p.ceiling = Math.max(p.floor, Math.min(in.cameraFps, 1 / Math.max(0.05, readingS)));

        // headroom: temperature (looking 30 s ahead) and power
        if (in.npuC > 0) {                                           // 0 = the sensor has not been read yet
            if (!Double.isNaN(lastNpuC)) npuSlope = 0.8 * npuSlope + 0.2 * Math.max(-1, Math.min(1, (in.npuC - lastNpuC) / dt));
            lastNpuC = in.npuC;
        }
        double npuAhead = in.npuC + Math.max(0, npuSlope) * 30;
        double hNpu = clamp((in.npuLimitC - npuAhead) / BAND_C), hCpu = clamp((CPU_LIMIT_C - in.cpuC) / BAND_C);
        double hPower = in.charging || in.batteryPct < 0 ? 1 : in.batteryPct >= 50 ? 0.8 : Math.max(0.2, 0.2 + 0.6 * (in.batteryPct - 15) / 35.0);
        p.headroom = Math.min(Math.min(hNpu, hCpu), hPower);
        p.headroomWhy = p.headroom == hNpu && hNpu < 1 ? String.format(Locale.US, "NPU %.0f °C%s (limit %.0f)", in.npuC, npuSlope > 0.05 ? ", rising" : "", in.npuLimitC)
                : p.headroom == hCpu && hCpu < 1 ? String.format(Locale.US, "CPU %.0f °C (limit %.0f)", in.cpuC, CPU_LIMIT_C)
                : hPower < 1 ? (String.format(Locale.US, "on battery, %d%%", in.batteryPct)) : "cool and on external power";

        // need: the largest reason
        p.needChange = clamp((in.changeScore - 1) / (ChangeWatcher.TRIGGER - 1));   // 1 = the scene's usual wobble: no need
        // an unsure reading matters less once the area itself is well known from all its readings
        p.needUnsure = (in.confidence < 0 ? 1 : clamp((0.75 - in.confidence) / 0.35)) * (in.areaConf < 0 ? 1 : 1 - in.areaConf);
        p.needMap = Math.max(0, in.mapNeed);
        p.need = Math.max(p.needChange, Math.max(p.needUnsure, p.needMap));
        p.needWhy = p.need < 0.05 ? "calm scene, sure reading, area known"
                : p.need == p.needMap ? "map: " + in.mapWhy
                : p.need == p.needUnsure ? (in.confidence < 0 ? "no reading yet" : String.format(Locale.US, "last reading only %.0f%% sure", 100 * in.confidence))
                : "the scene is changing";

        p.target = p.floor + (p.ceiling - p.floor) * p.headroom * p.need;
        if (smoothed < 0) smoothed = p.target;
        double tau = p.target > smoothed ? UP_S : DOWN_S;               // up fast, down slowly
        smoothed += (1 - Math.exp(-dt / tau)) * (p.target - smoothed);
        p.rate = Math.max(p.floor, Math.min(p.ceiling, smoothed));
        double mix = p.ceiling > p.floor ? clamp((p.rate - p.floor) / (p.ceiling - p.floor)) : 0;
        p.m = (1 - mix) / 335.0;
        p.c = (1 - mix) * 0.06 * scale + mix * p.ceiling;

        history.addLast(p);
        while (!history.isEmpty() && nowMs - history.peekFirst().timeMs > HISTORY_MS) history.removeFirst();
        return p;
    }

    public synchronized List<Point> history() { return new ArrayList<>(history); }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
}
