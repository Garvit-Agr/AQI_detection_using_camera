package com.qcom.aistack_objdetect;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A dashcam connected as a USB drive ("mass storage"), for dashcams that have no PC-camera mode. Nearly every dashcam
 * can do this. The dashcam keeps recording clips (usually 1–3 min each) onto its card; this plays the newest finished
 * clip in real time, then the next one, so the pipeline sees the road about one clip late.
 *
 * The folder is picked once with Android's file picker (the drive's DCIM or video folder); the choice is remembered.
 * Dual dashcams write the rear camera as a separate file: a clip whose name differs only in F → R (e.g.
 * 20240101_101500_F.MP4 / ..._R.MP4), or the same name in a folder called Rear / Back, is used as the rear view.
 */
public class DashcamClips {

    private static final String TAG = "DashcamClips";
    private static final long SETTLED_MS = 4000;           // a clip whose size has not changed for this long is finished
    private static final long FRAME_MS = 150;              // about 6–7 frames a second: plenty for the pipeline

    public interface Sink { void frame(Mat front, Mat rear); }

    static class Clip {
        String id, name, folder;
        long modified, size;
        long settledAt;                                   // when this app saw it stop growing (our clock), 0 = still growing
        Uri uri;
    }

    // what each file looked like at the last scan: {size, modified, since when unchanged (our clock)}. The dashcam's own
    // clock (file times) is never compared with ours: it is often off, and FAT file times carry no time zone.
    private final java.util.Map<String, long[]> seen = new java.util.HashMap<>();

    private final Uri tree;
    private long startedAt;
    private volatile String status = "Looking for clips";
    private volatile double delayS = Double.NaN;
    private volatile String playing = "";
    private Thread thread;

    public DashcamClips(Uri tree) { this.tree = tree; }

    public String status() { return status; }
    /** How far behind real time the picture is (s), NaN before the first frame. */
    public double delayS() { return delayS; }

    public void start(Context ctx, Sink sink) {
        if (thread != null) return;
        Context app = ctx.getApplicationContext();
        startedAt = System.currentTimeMillis();
        thread = new Thread(() -> run(app, sink), "dashcam-clips");
        thread.start();
    }

    public void stop() {
        if (thread != null) thread.interrupt();
        thread = null;
    }

    private void run(Context ctx, Sink sink) {
        String last = "";
        long lastModified = 0;
        while (!Thread.currentThread().isInterrupted()) {
            try {
                List<Clip> clips = list(ctx.getContentResolver());
                long now = System.currentTimeMillis();
                for (Clip c : clips) {
                    long[] was = seen.get(c.id);
                    if (was == null || was[0] != c.size || was[1] != c.modified) seen.put(c.id, was = new long[]{c.size, c.modified, now});
                    c.settledAt = now - was[2] >= SETTLED_MS ? was[2] : 0;
                }
                // finished front clips, oldest first (by the dashcam's own times, which are in order among themselves)
                List<Clip> front = new ArrayList<>();
                for (Clip c : clips) if (!isRear(c) && c.settledAt > 0) front.add(c);
                front.sort((a, b) -> a.modified != b.modified ? Long.compare(a.modified, b.modified) : a.name.compareTo(b.name));
                if (front.isEmpty()) {
                    status = clips.isEmpty() ? "No video clips in the chosen folder. Pick the dashcam's video folder." : "Waiting for the dashcam to finish its first clip";
                    Thread.sleep(2000);
                    continue;
                }
                // the next clip after the one played; at the start, the newest one
                Clip next = null;
                if (lastModified == 0) next = front.get(front.size() - 1);
                else for (Clip c : front) if ((c.modified > lastModified || (c.modified == lastModified && c.name.compareTo(playing) > 0)) && !c.id.equals(last)) { next = c; break; }
                if (next == null) {
                    status = String.format(Locale.US, "Waiting for the next clip (played %s)", playing);
                    Thread.sleep(1000);
                    continue;
                }
                play(ctx, next, rearOf(next, clips), sink);
                last = next.id;
                lastModified = next.modified;
            } catch (InterruptedException e) {
                return;
            } catch (SecurityException e) {
                status = "No access to the dashcam folder any more. Pick it again.";
                try { Thread.sleep(3000); } catch (InterruptedException ie) { return; }
            } catch (Exception e) {
                Log.w(TAG, "clips", e);
                status = "Could not read the dashcam (" + e.getClass().getSimpleName() + "), retrying";
                try { Thread.sleep(2000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    /** Plays one clip in real time (and its rear clip at the same moments). */
    private void play(Context ctx, Clip c, Clip rear, Sink sink) throws Exception {
        MediaMetadataRetriever f = new MediaMetadataRetriever(), r = rear == null ? null : new MediaMetadataRetriever();
        try {
            f.setDataSource(ctx, c.uri);
            if (r != null) r.setDataSource(ctx, rear.uri);
            String d = f.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long length = d == null ? 60_000 : Long.parseLong(d);
            playing = c.name;
            long t0 = System.currentTimeMillis();
            while (!Thread.currentThread().isInterrupted()) {
                long pos = System.currentTimeMillis() - t0;
                if (pos >= length) break;
                Bitmap fb = f.getFrameAtTime(pos * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
                Bitmap rb = r == null ? null : r.getFrameAtTime(pos * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
                if (fb != null) {
                    Mat fm = toMat(fb);
                    sink.frame(fm, rb == null ? fm : toMat(rb));
                    // the clip stopped growing at settledAt (or before, if it was already there when the page opened):
                    // this frame was recorded (length - pos) before that
                    delayS = (System.currentTimeMillis() - c.settledAt + length - pos) / 1000.0;
                    status = String.format(Locale.US, "Dashcam clip %s%s  ·  %s%.0f s behind live", c.name,
                            rear != null ? " + rear" : "", c.settledAt <= startedAt + SETTLED_MS ? "at least " : "", delayS);
                }
                long wait = FRAME_MS - (System.currentTimeMillis() - t0 - pos);
                if (wait > 0) Thread.sleep(wait);
            }
        } finally {
            try { f.release(); } catch (Exception ignored) { }
            try { if (r != null) r.release(); } catch (Exception ignored) { }
        }
    }

    private static Mat toMat(Bitmap b) {
        Mat m = new Mat();
        Utils.bitmapToMat(b, m);
        b.recycle();
        return m;
    }

    // ---- the folder ----

    private static final String[] COLS = {DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE};

    /** Every video file in the chosen folder and up to 3 folders below it. */
    private List<Clip> list(ContentResolver cr) {
        List<Clip> out = new ArrayList<>();
        ArrayDeque<Object[]> todo = new ArrayDeque<>();               // {document id, folder name, depth}
        todo.add(new Object[]{DocumentsContract.getTreeDocumentId(tree), "", 0});
        while (!todo.isEmpty()) {
            Object[] dir = todo.poll();
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, (String) dir[0]);
            try (Cursor c = cr.query(children, COLS, null, null, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        if ((int) dir[2] < 3) todo.add(new Object[]{id, name, (int) dir[2] + 1});
                        continue;
                    }
                    String lower = name == null ? "" : name.toLowerCase(Locale.US);
                    boolean video = (mime != null && mime.startsWith("video/")) || lower.endsWith(".mp4") || lower.endsWith(".mov")
                            || lower.endsWith(".ts") || lower.endsWith(".avi") || lower.endsWith(".mkv");
                    if (!video) continue;
                    Clip k = new Clip();
                    k.id = id; k.name = name; k.folder = (String) dir[1]; k.modified = c.getLong(3); k.size = c.getLong(4);
                    k.uri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    out.add(k);
                }
            }
        }
        return out;
    }

    private static boolean isRear(Clip c) {
        String f = c.folder.toLowerCase(Locale.US);
        if (f.contains("rear") || f.contains("back")) return true;
        String base = c.name.replaceFirst("\\.[^.]+$", "");
        return base.endsWith("R") || base.endsWith("_R") || base.toLowerCase(Locale.US).endsWith("rear");
    }

    /** The rear clip recorded with this front clip, or null. */
    private static Clip rearOf(Clip front, List<Clip> all) {
        String base = front.name.replaceFirst("\\.[^.]+$", "");
        String ext = front.name.substring(base.length());
        String rearName = base.endsWith("F") ? base.substring(0, base.length() - 1) + "R" + ext : null;
        for (Clip c : all) {
            if (c == front || !isRear(c)) continue;
            if (rearName != null && c.name.equals(rearName)) return c;
            if (c.name.equals(front.name)) return c;                     // same name in a Rear / Back folder
        }
        return null;
    }
}
