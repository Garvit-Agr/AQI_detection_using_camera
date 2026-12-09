package com.qcom.aistack_objdetect;

import org.opencv.core.Mat;

import java.util.ArrayList;
import java.util.List;

/**
 * The live pipeline's frame store: a fixed number of slots holding only the newest frames of the camera feed.
 * Every new frame goes into a slot; when all slots are full the oldest frame is discarded (its memory freed at once).
 * So however long the camera runs, memory stays at `capacity` frames.
 *
 * A slot holds a front + rear pair (with one camera, the same image is used for both).
 * Readers get copies, so the camera thread can keep replacing slots while the NPU works on a frame.
 */
public class FrameRing {

    public static class Slot {
        public Mat front, rear;          // RGBA; rear == front with one camera
        public long number;              // 1 = the first frame the camera delivered
        public long timeMs;

        public void release() {
            if (front != null) front.release();
            if (rear != null && rear != front) rear.release();
            front = rear = null;
        }

        Slot copy() {
            Slot c = new Slot();
            c.front = front.clone();
            c.rear = rear == front ? c.front : rear.clone();
            c.number = number;
            c.timeMs = timeMs;
            return c;
        }
    }

    private final Slot[] slots;
    private int next, count;
    private long received, discarded;

    public FrameRing(int capacity) { slots = new Slot[capacity]; }

    /** Stores a new frame (the ring now owns the Mats) and discards the oldest one if the ring was full. */
    public synchronized void push(Mat front, Mat rear) {
        Slot old = slots[next];
        if (old != null) { old.release(); discarded++; }
        Slot s = new Slot();
        s.front = front;
        s.rear = rear;
        s.number = ++received;
        s.timeMs = System.currentTimeMillis();
        slots[next] = s;
        next = (next + 1) % slots.length;
        count = Math.min(count + 1, slots.length);
    }

    /** A copy of the newest frame (the caller releases it), or null before the first frame. */
    public synchronized Slot newest() {
        if (count == 0) return null;
        return slots[(next - 1 + slots.length) % slots.length].copy();
    }

    /** Copies of the newest `n` frames, newest first (the caller releases them). */
    public synchronized List<Slot> newest(int n) {
        List<Slot> out = new ArrayList<>();
        for (int k = 1; k <= Math.min(n, count); k++) out.add(slots[(next - k + slots.length) % slots.length].copy());
        return out;
    }

    /** One small picture per slot, oldest first, for showing the store on screen (no full-size copies). */
    public static class Thumb {
        public long number, timeMs;
        public android.graphics.Bitmap bitmap;
    }

    public synchronized List<Thumb> thumbnails(int width) {
        List<Thumb> out = new ArrayList<>();
        for (int k = count; k >= 1; k--) {
            Slot s = slots[(next - k + slots.length) % slots.length];
            if (s == null || s.front == null) continue;
            Mat m = new Mat();
            org.opencv.imgproc.Imgproc.resize(s.front, m,
                    new org.opencv.core.Size(width, Math.max(1, Math.round(width * (float) s.front.rows() / s.front.cols()))));
            Thumb t = new Thumb();
            t.number = s.number;
            t.timeMs = s.timeMs;
            t.bitmap = android.graphics.Bitmap.createBitmap(m.cols(), m.rows(), android.graphics.Bitmap.Config.ARGB_8888);
            org.opencv.android.Utils.matToBitmap(m, t.bitmap);
            m.release();
            out.add(t);
        }
        return out;
    }

    public int capacity() { return slots.length; }
    public synchronized int size() { return count; }
    public synchronized long received() { return received; }
    public synchronized long discarded() { return discarded; }

    public synchronized void clear() {
        for (int i = 0; i < slots.length; i++) { if (slots[i] != null) slots[i].release(); slots[i] = null; }
        count = 0;
        next = 0;
    }
}
