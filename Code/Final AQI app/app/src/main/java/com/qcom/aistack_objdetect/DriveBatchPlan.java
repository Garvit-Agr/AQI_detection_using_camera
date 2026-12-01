package com.qcom.aistack_objdetect;

/**
 * One-second sampling windows. f(v) is decided once, at the start of the second, and held for the whole second; the
 * looks in that second are f(v) rounded up to the next whole number (0.6 -> 1, 1.2 -> 2), spread evenly over it.
 */
final class DriveBatchPlan {
    static final class Window {
        final int count;
        final long durationMs;
        Window(int count, long durationMs) { this.count = count; this.durationMs = durationMs; }
        long offsetMs(int index) { return durationMs * index / count; }
    }

    /** Looks in one second for a rate f(v): its ceiling, at least 1. */
    static int looks(double hz) { return Math.max(1, (int) Math.ceil(hz - 1e-9)); }

    Window next(double hz) {
        if (!Double.isFinite(hz) || hz <= 0) throw new IllegalArgumentException("Positive rate required");
        return new Window(looks(hz), 1000);
    }
}
