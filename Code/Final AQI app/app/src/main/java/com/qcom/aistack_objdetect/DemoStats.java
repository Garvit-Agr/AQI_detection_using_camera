package com.qcom.aistack_objdetect;

/** The screen's own frame rate on the demo pages (frames drawn per second). */
final class DemoStats {
    static volatile double fps;
    static final long FRAME_NS = 30_000_000L;             // draw at most ~30 times a second
    private static long windowNs;
    private static int frames;

    private DemoStats() { }

    /** Called once per drawn frame with its time (ns). */
    static void frame(long ns) {
        if (windowNs == 0 || ns - windowNs > 3_000_000_000L) { windowNs = ns; frames = 0; return; }
        frames++;
        if (ns - windowNs >= 1_000_000_000L) {
            fps = frames * 1e9 / (ns - windowNs);
            frames = 0;
            windowNs = ns;
        }
    }
}
