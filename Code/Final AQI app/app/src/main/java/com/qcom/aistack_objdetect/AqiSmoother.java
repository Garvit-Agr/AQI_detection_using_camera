package com.qcom.aistack_objdetect;

/**
 * The memory behind the Predicted card, over the 6 CPCB categories (Good, Satisfactory, Moderate, Poor, Very Poor,
 * Severe). It is a jump guard:
 *
 *   - Normally the card shows the newest reading. On TRAQID the sensor label itself flips between neighbours
 *     (Satisfactory <-> Moderate) every few photos, so averaging old readings only made the card lag behind
 *     (QIDK drive, 4 runs, 171 looks: Bayes filter 56.7%, this guard 66.1%, single readings 67.3%).
 *   - A reading 2 or more categories away from the card (e.g. Good -> Moderate) is almost never real, so it is held
 *     back: the card changes only when the next reading agrees that the air really moved that far.
 *   - After a long gap (2 min or 300 m of road since the last reading) the old answer no longer means much, so even
 *     a big jump is taken at once.
 */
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
