package com.qcom.aistack_objdetect;

/**
 * What the model workers report, collected for the QIDK panel. Any thread may call reading(); the panel takes a
 * one-second window with take(). The last READINGS latencies and confidences are kept for histograms.
 * FLEET is shared by the fleet demo (one model for all buses) and the pages that show it.
 */
final class QidkStats {

    static final QidkStats FLEET = new QidkStats();
    static final int READINGS = 400;

    /** Stage names, in the order reading() takes them. */
    static final String[] STAGES = {"Read image", "Preprocess", "NPU call", "Postprocess"};

    private final double[] stageNs = new double[4];
    private int count;
    private double confSum;
    private final double[] latencyMs = new double[READINGS], confidence = new double[READINGS];
    private int kept, next;
    private double[] lastProbs;
    private volatile double requestedHz = Double.NaN;
    private volatile boolean saver;
    private volatile String mode = "";

    /** One finished reading: the time of each stage (ns) and the class probabilities (may be null). */
    synchronized void reading(long decodeNs, long preNs, long npuNs, long postNs, double[] probs) {
        stageNs[0] += Math.max(0, decodeNs);
        stageNs[1] += Math.max(0, preNs);
        stageNs[2] += Math.max(0, npuNs);
        stageNs[3] += Math.max(0, postNs);
        count++;
        double conf = Double.NaN;
        if (probs != null) {
            conf = 0;
            for (double p : probs) conf = Math.max(conf, p);
            confSum += conf;
            lastProbs = probs.clone();
        }
        latencyMs[next] = (decodeNs + preNs + npuNs + postNs) / 1e6;
        confidence[next] = conf;
        next = (next + 1) % READINGS;
        kept = Math.min(READINGS, kept + 1);
    }

    /** A reading from inferAQITimed: decode time measured by the caller, the rest from the timing. */
    void reading(long decodeNs, long totalInferNs, QNNHelper.Timing t, double[] probs) {
        long post = t.treesNs, npu = t.npuNs;
        reading(decodeNs, Math.max(0, totalInferNs - npu - post), npu, post, probs);
    }

    void requested(double hz) { requestedHz = hz; }
    void saver(boolean on) { saver = on; }
    void mode(String m) { mode = m; }
    double requested() { return requestedHz; }
    boolean saver() { return saver; }
    String mode() { return mode; }

    /** One window of readings. */
    static final class Window {
        int count;
        double[] stageMs = new double[4];      // mean per reading
        double confidence = Double.NaN;        // mean
        double npuBusyPct;                     // NPU time / wall time
        double[] latencies, confidences;       // the last READINGS
        double[] probs;                        // of the newest reading
    }

    /** Everything since the last take(); wallMs is how long that was. */
    synchronized Window take(double wallMs) {
        Window w = new Window();
        w.count = count;
        for (int i = 0; i < 4; i++) w.stageMs[i] = count > 0 ? stageNs[i] / count / 1e6 : Double.NaN;
        w.confidence = count > 0 && confSum > 0 ? confSum / count : Double.NaN;
        w.npuBusyPct = Math.min(100, 100 * stageNs[2] / 1e6 / Math.max(1, wallMs));
        w.latencies = new double[kept];
        w.confidences = new double[kept];
        for (int i = 0; i < kept; i++) {
            int k = (next - kept + i + READINGS) % READINGS;
            w.latencies[i] = latencyMs[k];
            w.confidences[i] = confidence[k];
        }
        w.probs = lastProbs;
        java.util.Arrays.fill(stageNs, 0);
        count = 0;
        confSum = 0;
        return w;
    }

    /** A new run: forget the kept readings. */
    synchronized void reset() {
        java.util.Arrays.fill(stageNs, 0);
        count = 0;
        confSum = 0;
        kept = next = 0;
        lastProbs = null;
    }
}
