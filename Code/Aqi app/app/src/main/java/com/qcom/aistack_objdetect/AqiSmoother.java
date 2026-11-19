package com.qcom.aistack_objdetect;

/** Jump guard over the 6 CPCB classes: a jump of 2+ classes waits for a second reading. */
public class AqiSmoother {

    public static final String[] NAMES = BenchmarkPipeline.CATEGORIES;
    public static final String[] RANGES = {"AQI 0-50", "AQI 51-100", "AQI 101-200", "AQI 201-300", "AQI 301-400", "AQI 401+"};
    private static final int N = 6;
    private static final int BIG_JUMP = 2;              // categories at once that need a second reading to agree
    private static final double TIME_SCALE_S = 120;     // after ~2 min the old answer no longer guards...
    private static final double DISTANCE_SCALE_M = 300; // ...or after ~300 m of road

    private double[] shown = new double[N];             // probabilities of the reading the card shows
    private int card = -1;                              // category on the card
    private int held = -1;                              // a big jump waiting for a second reading
    private long lastMs;

    /** Adds one new reading (6 probabilities). metres = distance driven since the previous reading. */
    public double[] update(double[] p, long nowMs, double metres) {
        int c = argmax(p);
        double sinceS = card < 0 ? 0 : (nowMs - lastMs) / 1000.0;
        boolean longGap = sinceS >= TIME_SCALE_S || metres >= DISTANCE_SCALE_M;
        if (card < 0 || longGap || Math.abs(c - card) < BIG_JUMP) {
            accept(p, c);                                   // first reading, after a long gap, or a small step
        } else if (held >= 0 && Math.abs(c - held) < BIG_JUMP) {
            accept(p, c);                                   // a second reading agrees: the big change is real
        } else {
            held = c;                                       // hold the big jump back for one reading
        }
        lastMs = nowMs;
        return shown.clone();
    }

    private void accept(double[] p, int c) {
        shown = p.clone();
        card = c;
        held = -1;
    }

    public int best() { return Math.max(card, 0); }

    /** The class of a big jump waiting for a second reading, or -1. */
    public int held() { return held; }

    public double confidence() { return card < 0 ? 0 : shown[card]; }

    private static int argmax(double[] p) {
        int b = 0;
        for (int i = 1; i < p.length; i++) if (p[i] > p[b]) b = i;
        return b;
    }
}
