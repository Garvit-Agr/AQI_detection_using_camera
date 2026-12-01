package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Process;

import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.File;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The accuracy benchmark as an ASSEMBLY LINE with three stations:
 *
 *   [ 1. LOAD  (4-6 CPU threads) ] --> [ 2. INFER (NPU thread, + GPU thread) ] --> [ 3. SCORE (1 thread) ]
 *     read 2 PNGs, prep input            neural network + tree decision              compare with the truth
 *
 * Why it is faster: loading two PNGs on the CPU takes longer than running the model, so in a single loop the
 * NPU waits. Here the loaders prepare the next samples while the model runs, and the scorer counts in parallel.
 *
 * Two extra ideas:
 *  - NPU + GPU together: a second copy of the model runs on the GPU. Both take the next sample from the SAME
 *    queue, so whichever processor is free takes it and the faster NPU automatically does most of the work.
 *  - Automatic loader count: we start with 4 loader threads. If the queue keeps running empty (loading is the
 *    bottleneck) another loader is added, up to 6. If the queue stays full, the processors are the limit and
 *    more loaders would only add heat. The NPU/GPU threads run at a higher priority than the loaders so they are
 *    never kept waiting by them.
 *
 * Each processor has exactly one thread: a processor is a single unit, so more threads on it would not help.
 * The accuracy is identical in every mode; only the time changes.
 */
public class BenchmarkPipeline {

    public static final String[] CATEGORIES = {"Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe"};
    private static final int QUEUE_SIZE = 8;               // samples waiting between station 1 and 2
    private static final int START_LOADERS = 4, MAX_LOADERS = 6;
    private static final int TUNE_EVERY_MS = 100;          // how often the queue is checked
    private static final int EMPTY_CHECKS_BEFORE_ADDING = 3;
    private static final Object DONE = new Object();       // "no more results" marker for the scorer

    /** One sample, ready for the model. */
    private static class Sample {
        Mat front, rear;
        float[] weather;
        int actualIdx;
        long decodeNs;
    }

    /** What station 2 hands to station 3. */
    private static class Result {
        final int predIdx, actualIdx;
        Result(int p, int a) { predIdx = p; actualIdx = a; }
    }

    public static class Stats {
        public int evaluated, correct;
        public int[] classTotal = new int[6], classCorrect = new int[6];
        public long inferNsTotal;        // time the main processor (NPU) spent computing (summed)
        public long secondNsTotal;       // same for the GPU copy
        public long wallMs;              // wall-clock time of the whole benchmark
        public int mainSamples, secondSamples;   // how many samples the main processor / the GPU handled
        public boolean secondUsed;
        public int loadersUsed;          // loader threads at the end (4..6)
        public long inferMsTotal() { return inferNsTotal / 1_000_000; }
        /** One model run (4 TTA views) on the NPU / GPU, ms per sample that processor handled. */
        public double npuMsPerSample() { return mainSamples > 0 ? inferNsTotal / 1e6 / mainSamples : 0; }
        public double gpuMsPerSample() { return secondSamples > 0 ? secondNsTotal / 1e6 / secondSamples : 0; }
        public int npuBusyPercent() { return wallMs > 0 ? (int) Math.min(100, 100 * (inferNsTotal / 1_000_000) / wallMs) : 0; }
    }

    public interface Progress { void onProgress(int evaluated, int correct); }

    /** Where each reading's time goes, for the QIDK panel (null: not collected). */
    public volatile QidkStats qidk;
    /** Air Node class (row) vs predicted class (column) so far, read live by the page. */
    public final int[][] liveConfusion = new int[6][6];
    /** NPU (main processor) compute time so far, read live by the graph sampler. */
    public final java.util.concurrent.atomic.AtomicLong liveMainNs = new java.util.concurrent.atomic.AtomicLong();
    /** Samples scored and correct so far, updated on every sample (the progress callback only runs every 20). */
    public final AtomicInteger liveDone = new AtomicInteger(), liveCorrect = new AtomicInteger();

    private final String frontDir, rearDir;
    private final QNNHelper helper;

    public BenchmarkPipeline(String frontDir, String rearDir, QNNHelper helper) {
        this.frontDir = frontDir;
        this.rearDir = rearDir;
        this.helper = helper;
    }

    /**
     * parallel=false: one sample at a time. parallel=true: the assembly line; useSecond=true also runs the second
     * copy of the model (loaded with QNNHelper.loadSecond, e.g. on the GPU) next to the main one.
     */
    public Stats run(List<String> rows, boolean parallel, boolean useSecond, Progress progress) throws Exception {
        long start = System.currentTimeMillis();
        Stats stats = parallel ? runParallel(rows, useSecond, progress) : runSequential(rows, progress);
        stats.wallMs = System.currentTimeMillis() - start;
        return stats;
    }

    // ------------------------------------------------------------------------------------------------------
    // Sequential: load -> infer -> score, one sample at a time (the original behaviour)
    // ------------------------------------------------------------------------------------------------------
    private Stats runSequential(List<String> rows, Progress progress) {
        Stats stats = new Stats();
        long[] ns = new long[1];
        for (String row : rows) {
            Sample s = load(row);
            if (s == null) continue;
            Result r = infer(s, QNNHelper.MAIN, ns);
            if (r == null) continue;
            stats.mainSamples++;
            score(r, stats, progress);
        }
        stats.inferNsTotal = ns[0];
        stats.loadersUsed = 0;
        return stats;
    }

    // ------------------------------------------------------------------------------------------------------
    // Parallel: the assembly line
    // ------------------------------------------------------------------------------------------------------
    private Stats runParallel(List<String> rows, boolean useSecond, Progress progress) throws Exception {
        final Stats stats = new Stats();
        final BlockingQueue<Sample> toInfer = new ArrayBlockingQueue<>(QUEUE_SIZE);   // station 1 -> 2
        final BlockingQueue<Object> toScore = new ArrayBlockingQueue<>(64);           // station 2 -> 3
        final AtomicInteger nextRow = new AtomicInteger(0);
        final AtomicInteger runningLoaders = new AtomicInteger(0);
        final List<Thread> loaders = new java.util.concurrent.CopyOnWriteArrayList<>();   // the tuner adds to it

        // Station 1: LOAD. Each loader keeps taking the next unprocessed row. Normal priority.
        Runnable loaderJob = () -> {
            try {
                int i;
                while ((i = nextRow.getAndIncrement()) < rows.size()) {
                    Sample s = load(rows.get(i));
                    if (s != null) toInfer.put(s);          // waits when the processors are the bottleneck (good)
                }
            } catch (InterruptedException ignored) {
            } finally {
                runningLoaders.decrementAndGet();
            }
        };
        for (int t = 0; t < START_LOADERS; t++) startLoader(loaders, runningLoaders, loaderJob);

        // "Loading is over" = every row was taken and every loader has finished
        java.util.function.BooleanSupplier loadingOver = () -> nextRow.get() >= rows.size() && runningLoaders.get() == 0;

        // Automatic loader count: add a loader when the queue keeps running empty
        Thread tuner = new Thread(() -> {
            int emptyChecks = 0;
            try {
                while (!loadingOver.getAsBoolean()) {
                    Thread.sleep(TUNE_EVERY_MS);
                    emptyChecks = toInfer.isEmpty() ? emptyChecks + 1 : 0;
                    if (emptyChecks >= EMPTY_CHECKS_BEFORE_ADDING && loaders.size() < MAX_LOADERS && nextRow.get() < rows.size()) {
                        startLoader(loaders, runningLoaders, loaderJob);
                        emptyChecks = 0;
                    }
                }
            } catch (InterruptedException ignored) { }
        }, "benchmark-tuner");
        tuner.setDaemon(true);
        tuner.start();

        // Station 3: SCORE. One thread counts the results.
        Thread scorer = new Thread(() -> {
            try {
                Object o;
                while ((o = toScore.take()) != DONE) score((Result) o, stats, progress);
            } catch (InterruptedException ignored) { }
        }, "benchmark-scorer");
        scorer.setDaemon(true);
        scorer.start();

        // Station 2: INFER. One thread per processor, all taking from the same queue.
        long[] mainNs = new long[1], secondNs = new long[1];
        int[] mainCount = new int[1], secondCount = new int[1];
        Thread second = null;
        if (useSecond) {
            second = new Thread(() -> inferLoop(toInfer, toScore, loadingOver, QNNHelper.SECOND, secondNs, secondCount), "benchmark-gpu");
            second.start();
        }
        int oldPriority = Process.getThreadPriority(Process.myTid());
        try {
            inferLoop(toInfer, toScore, loadingOver, QNNHelper.MAIN, mainNs, mainCount);   // this thread drives the NPU
            if (second != null) second.join();
            toScore.put(DONE);
            scorer.join();
        } finally {
            Process.setThreadPriority(oldPriority);
            tuner.interrupt();
            for (Thread t : loaders) t.interrupt();
        }
        stats.inferNsTotal = mainNs[0];
        stats.secondNsTotal = secondNs[0];
        stats.mainSamples = mainCount[0];
        stats.secondSamples = secondCount[0];
        stats.secondUsed = useSecond;
        stats.loadersUsed = loaders.size();
        return stats;
    }

    private static void startLoader(List<Thread> loaders, AtomicInteger running, Runnable job) {
        running.incrementAndGet();
        Thread t = new Thread(job, "benchmark-loader-" + loaders.size());
        t.setDaemon(true);
        loaders.add(t);
        t.start();
    }

    /** One processor's worker: take the next sample, run the model, pass the result on. Higher priority than loaders. */
    private void inferLoop(BlockingQueue<Sample> in, BlockingQueue<Object> out, java.util.function.BooleanSupplier loadingOver,
                           int slot, long[] ns, int[] count) {
        try { Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY); } catch (Exception ignored) { }
        try {
            while (true) {
                Sample s = in.poll(20, TimeUnit.MILLISECONDS);
                if (s == null) {
                    if (loadingOver.getAsBoolean() && in.isEmpty()) return;
                    continue;
                }
                Result r = infer(s, slot, ns);
                if (r != null) { count[0]++; out.put(r); }
            }
        } catch (InterruptedException ignored) { }
    }

    // ------------------------------------------------------------------------------------------------------
    // The three stations (shared by all modes)
    // ------------------------------------------------------------------------------------------------------

    /** Station 1: read the two PNGs and the weather values of one CSV row. Returns null if the row is unusable. */
    private Sample load(String row) {
        String[] parts = row.split(",");
        if (parts.length < 10) return null;
        String id = parts[1].trim();
        long started = System.nanoTime();
        File f = new File(frontDir + id + ".png"), r = new File(rearDir + id + ".png");
        if (!f.exists() || !r.exists()) return null;

        Bitmap fb = BitmapFactory.decodeFile(f.getAbsolutePath());
        Bitmap rb = BitmapFactory.decodeFile(r.getAbsolutePath());
        if (fb == null || rb == null) {
            if (fb != null) fb.recycle();
            if (rb != null) rb.recycle();
            return null;
        }
        Sample s = new Sample();
        s.front = new Mat();
        Utils.bitmapToMat(fb, s.front);
        fb.recycle();
        s.rear = new Mat();
        Utils.bitmapToMat(rb, s.rear);
        rb.recycle();
        s.decodeNs = System.nanoTime() - started;

        float temp = 25f, hum = 60f;
        try { temp = Float.parseFloat(parts[4].trim()); } catch (Exception ignored) { }
        try { hum = Float.parseFloat(parts[5].trim()); } catch (Exception ignored) { }
        float season = parts[7].trim().equalsIgnoreCase("Summer") ? 0f : parts[7].trim().equalsIgnoreCase("Winter") ? 1f : 2f;
        float night = parts[8].trim().equalsIgnoreCase("Night") ? 1f : 0f;
        s.weather = new float[]{(temp - 30.99f) / 5.61f, (hum - 38.61f) / 13.62f, season, night};

        s.actualIdx = -1;
        for (int k = 0; k < 6; k++) if (CATEGORIES[k].equalsIgnoreCase(parts[9].trim())) s.actualIdx = k;
        return s;
    }

    /** Station 2: run the model on one processor (MAIN = the chosen one, SECOND = the GPU copy). */
    private Result infer(Sample s, int slot, long[] ns) {
        long t0 = System.nanoTime();
        QidkStats q = qidk;
        QNNHelper.Timing timing = q != null ? new QNNHelper.Timing() : null;
        float[] logits = q != null ? helper.inferAQITimed(slot, s.front, s.rear, s.weather, timing)
                : helper.inferAQIAuto(slot, s.front, s.rear, s.weather);
        long took = System.nanoTime() - t0;
        if (q != null && logits != null && logits.length == 6) q.reading(s.decodeNs, took, timing, DemoFleet.softmax(logits));
        ns[0] += took;                                                // each worker has its own counter
        if (slot == QNNHelper.MAIN) liveMainNs.addAndGet(took);
        s.front.release();
        s.rear.release();
        if (logits == null || logits.length != 6) return null;
        int best = 0;
        for (int k = 1; k < 6; k++) if (logits[k] > logits[best]) best = k;
        return new Result(best, s.actualIdx);
    }

    /** Station 3: compare with the ground truth and update the counters. */
    private void score(Result r, Stats stats, Progress progress) {
        boolean match = r.predIdx == r.actualIdx;
        if (match) stats.correct++;
        if (r.actualIdx >= 0) {
            liveConfusion[r.actualIdx][r.predIdx]++;
            stats.classTotal[r.actualIdx]++;
            if (match) stats.classCorrect[r.actualIdx]++;
        }
        stats.evaluated++;
        liveCorrect.set(stats.correct);
        liveDone.set(stats.evaluated);
        if (progress != null && stats.evaluated % 20 == 0) progress.onProgress(stats.evaluated, stats.correct);
    }
}
