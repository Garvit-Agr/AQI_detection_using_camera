package com.qcom.aistack_objdetect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The AQI map on the unit: one estimate per area (a 100 m cell) with its uncertainty, updated reading by reading.
 * The same method as the central server (08_City_AQI_Server/cellmap.py), value for value, so the unit works alone
 * when it has no network and agrees with the server when it has.
 *
 * Each cell holds, for the logarithm of the AQI: m (the estimate), P (how unsure, a variance) and q (how fast this
 * cell goes stale, learned per cell). A reading z with its own variance R:
 *   1. P is first grown for the time since the cell's last update (varAt)
 *   2. the estimate moves towards the reading by K = P / (P + R)
 *   3. q is corrected from how far the reading landed from what was expected
 * A surprise (more than 3 standard deviations off) is held back until a second reading, in this cell or one nearby,
 * says the same: then it is a real sudden change and the cell jumps to it. A reading is also applied to the cells
 * around it with extra variance RANGE * (1 - exp(-distance / LENGTH)).
 * Starting values are from the TRAQID drives (time scale 335 s, distance scale 1485 m, range 0.139).
 */
public class AreaMap {

    public static final double REF_LAT = 17.385, REF_LON = 78.4867, M_PER_DEG = 111_320.0;
    public static final double CELL_M = 100, TAU_S = 335, LENGTH_M = 1485, RANGE_VAR = 0.139, PRIOR_VAR = 0.35, SHARE_M = 300;
    public static final double SURPRISE_SD = 3, CONFIRM_S = 600, LEARN_RATE = 0.15, FORGET_S = 12 * 3600;
    public static final int MIN_READS_FOR_GATE = 3;
    private static final double Q0 = RANGE_VAR / TAU_S, Q_MIN = Q0 / 20, Q_MAX = Q0 * 20;
    /** Middle of each CPCB category, for turning the model's 6 probabilities into an AQI value. */
    public static final double[] CATEGORY_AQI = {30, 75, 150, 250, 350, 450};

    public static class Cell {
        public int ix, iy;
        public boolean known;
        public double m, P = PRIOR_VAR, q = Q0, t;
        public int n, events;
        public boolean waiting;                 // copies only: a surprise is held here
        double[] pending;                       // {z, R, t}: a surprise waiting for a second reading

        public double varAt(double now) {
            if (!known) return PRIOR_VAR;
            double dt = Math.max(0, now - t);
            double grown = RANGE_VAR * (1 - Math.exp(-q * dt / RANGE_VAR)) + (PRIOR_VAR - RANGE_VAR) * dt / FORGET_S;
            return Math.min(PRIOR_VAR, P + grown);
        }
        public double aqi() { return Math.exp(m); }
        public double sdAt(double now) { return aqi() * Math.sqrt(varAt(now)); }
        /** 0 = knows nothing, 1 = certain. */
        public double confAt(double now) { return Math.max(0, 1 - varAt(now) / PRIOR_VAR); }
        public double staleS() { return RANGE_VAR / q; }
    }

    /** What a reading did. */
    public enum Result { OK, HELD, EVENT }

    private final Map<Long, Cell> cells = new HashMap<>();
    private final List<double[]> held = new ArrayList<>();     // {t, x, y, z, R, ix, iy}: recent surprises still waiting
    public int readings, surprisesHeld, eventsConfirmed, dropped;

    public static double[] toXy(double lat, double lon) {
        return new double[]{(lon - REF_LON) * M_PER_DEG * Math.cos(Math.toRadians(REF_LAT)), (lat - REF_LAT) * M_PER_DEG};
    }
    public static double[] toLatLon(double x, double y) {
        return new double[]{REF_LAT + y / M_PER_DEG, REF_LON + x / (M_PER_DEG * Math.cos(Math.toRadians(REF_LAT)))};
    }
    public static int category(double aqi) { return aqi <= 50 ? 0 : aqi <= 100 ? 1 : aqi <= 200 ? 2 : aqi <= 300 ? 3 : aqi <= 400 ? 4 : 5; }
    private static long key(int ix, int iy) { return ((long) ix << 32) ^ (iy & 0xffffffffL); }

    /** The model's 6 probabilities as an AQI value and its uncertainty: {aqi, sd}. Mean and spread of log AQI. */
    public static double[] valueOf(double[] probs) {
        double z = 0, v = 0;
        for (int i = 0; i < 6; i++) z += probs[i] * Math.log(CATEGORY_AQI[i]);
        for (int i = 0; i < 6; i++) { double d = Math.log(CATEGORY_AQI[i]) - z; v += probs[i] * d * d; }
        v += 0.05;                              // a category is itself 50-100 points wide: never surer than that
        double aqi = Math.exp(z);
        return new double[]{aqi, aqi * Math.sqrt(v)};
    }

    public synchronized Cell cellAt(double lat, double lon) {
        double[] xy = toXy(lat, lon);
        return cells.get(key((int) Math.floor(xy[0] / CELL_M), (int) Math.floor(xy[1] / CELL_M)));
    }

    private Cell cell(int ix, int iy) {
        Cell c = cells.get(key(ix, iy));
        if (c == null) { c = new Cell(); c.ix = ix; c.iy = iy; cells.put(key(ix, iy), c); }
        return c;
    }

    /** One reading (t in seconds, sd in AQI points). */
    public synchronized Result add(double t, double lat, double lon, double aqi, double sd) {
        aqi = Math.max(1, aqi);
        double z = Math.log(aqi), R = Math.max(0.004, (sd / aqi) * (sd / aqi));
        readings++;
        double[] xy = toXy(lat, lon);
        int ix = (int) Math.floor(xy[0] / CELL_M), iy = (int) Math.floor(xy[1] / CELL_M);
        Cell c = cell(ix, iy);
        c.n++;
        Result what = update(c, t, z, R, true);
        if (what == Result.HELD) what = confirmNearby(c, t, z, R, xy);
        if (what != Result.HELD) share(ix, iy, t, z, R, xy);
        return what;
    }

    private Result update(Cell c, double t, double z, double R, boolean direct) {
        if (!c.known) { c.known = true; c.m = z; c.P = Math.min(PRIOR_VAR, R); c.t = t; return Result.OK; }
        double P = c.varAt(t), v = z - c.m, S = P + R;
        if (direct && c.n > MIN_READS_FOR_GATE && Math.abs(v) > SURPRISE_SD * Math.sqrt(S)) {
            double[] p = c.pending;
            if (p != null && t - p[2] <= CONFIRM_S && Math.abs(z - p[0]) <= 2 * Math.sqrt(R + p[1])) {
                double w1 = 1 / p[1], w2 = 1 / R;                // a second reading agrees: jump to the two together
                c.m = (p[0] * w1 + z * w2) / (w1 + w2); c.P = 1 / (w1 + w2); c.t = t;
                c.q = Math.min(Q_MAX, c.q * 2);
                c.pending = null; c.events++; eventsConfirmed++;
                return Result.EVENT;
            }
            if (p != null) dropped++;
            c.pending = new double[]{z, R, t};
            surprisesHeld++;
            return Result.HELD;
        }
        if (direct && c.pending != null) { c.pending = null; dropped++; }
        double K = P / S;
        c.m += K * v; c.P = (1 - K) * P; c.t = t;
        if (direct) {
            double nis = Math.min(9, v * v / S);                 // 1 on average if q is right
            c.q = Math.min(Q_MAX, Math.max(Q_MIN, c.q * Math.exp(LEARN_RATE * (nis - 1))));
        }
        return Result.OK;
    }

    /** A moving bus is in the next cell by its next reading: a recent surprise close by that says the same confirms it. */
    private Result confirmNearby(Cell c, double t, double z, double R, double[] xy) {
        for (Iterator<double[]> it = held.iterator(); it.hasNext(); ) if (t - it.next()[0] > CONFIRM_S) it.remove();
        for (double[] h : held) {
            Cell other = cell((int) h[5], (int) h[6]);
            if (other != c && Math.hypot(h[1] - xy[0], h[2] - xy[1]) <= 250 && Math.abs(z - h[3]) <= 2 * Math.sqrt(R + h[4])) {
                jump(other, h[3], h[4], t);
                jump(c, z, R, t);
                held.remove(h);
                eventsConfirmed++;
                return Result.EVENT;
            }
        }
        held.add(new double[]{t, xy[0], xy[1], z, R, c.ix, c.iy});
        return Result.HELD;
    }

    private static void jump(Cell c, double z, double R, double t) {
        c.known = true; c.m = z; c.P = R; c.t = t;
        c.q = Math.min(Q_MAX, c.q * 2);
        c.pending = null; c.events++;
    }

    private void share(int ix, int iy, double t, double z, double R, double[] xy) {
        int k = (int) (SHARE_M / CELL_M) + 1;
        for (int dx = -k; dx <= k; dx++) for (int dy = -k; dy <= k; dy++) {
            if (dx == 0 && dy == 0) continue;
            double d = Math.hypot((ix + dx + 0.5) * CELL_M - xy[0], (iy + dy + 0.5) * CELL_M - xy[1]);
            if (d > SHARE_M) continue;
            update(cell(ix + dx, iy + dy), t, z, R + RANGE_VAR * (1 - Math.exp(-d / LENGTH_M)) + 0.02, false);
        }
    }

    /** Known cells whose centre is within `radiusM` of a place (for drawing). */
    public synchronized List<Cell> near(double lat, double lon, double radiusM) {
        double[] xy = toXy(lat, lon);
        List<Cell> out = new ArrayList<>();
        for (Cell c : cells.values())
            if (c.known && Math.hypot((c.ix + 0.5) * CELL_M - xy[0], (c.iy + 0.5) * CELL_M - xy[1]) <= radiusM) out.add(c);
        return out;
    }

    public synchronized int cellsRead() { int n = 0; for (Cell c : cells.values()) if (c.n > 0) n++; return n; }

    /** A copy of every known cell (safe to draw while readings keep coming). */
    public synchronized List<Cell> known() {
        List<Cell> out = new ArrayList<>();
        for (Cell c : cells.values()) {
            if (!c.known) continue;
            Cell k = new Cell();
            k.ix = c.ix; k.iy = c.iy; k.known = true; k.m = c.m; k.P = c.P; k.q = c.q; k.t = c.t; k.n = c.n; k.events = c.events;
            k.waiting = c.pending != null;
            out.add(k);
        }
        return out;
    }

    /** A copy of one cell, or null. */
    public synchronized Cell copyAt(double lat, double lon) {
        Cell c = cellAt(lat, lon);
        if (c == null) return null;
        Cell k = new Cell();
        k.ix = c.ix; k.iy = c.iy; k.known = c.known; k.m = c.m; k.P = c.P; k.q = c.q; k.t = c.t; k.n = c.n; k.events = c.events;
        k.waiting = c.pending != null;
        return k;
    }
}
