package com.qcom.aistack_objdetect;

import android.content.Context;
import android.util.Log;

import org.opencv.core.Mat;
import org.opencv.core.MatOfInt;
import org.opencv.imgcodecs.Imgcodecs;
import org.opencv.imgproc.Imgproc;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Dataset collection: while it is on, once a second the newest camera frame(s) and everything known at that moment
 * are saved, in the same shape as TRAQID (one image pair + one row of readings):
 *
 *   <app files>/drives/drive_<date>_<time>/
 *       front/000001.jpg ...      rear/000001.jpg ...  (rear only with two cameras)
 *       drive.csv                 one row per saved frame
 *
 * Columns: frame, time, epoch_ms, lat, lon, speed_kmh, temp_c, hum_pct, pm25, pm10, aqi, aqi_cat, weather_source,
 * pred_cat, pred_conf. Empty = not known at that moment (no GPS fix, no PM sensor ...).
 * Pull a drive with:  adb pull /sdcard/Android/data/com.qcom.aistack_objdetect/files/drives
 */
public class DriveRecorder {

    private static final String TAG = "DriveRecorder";
    private static final long MIN_FREE_BYTES = 1L << 30;         // stop with 1 GB left, the QIDK needs room to run
    private static final MatOfInt JPEG_95 = new MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 95);

    public static class Row {
        public Double lat, lon, speedKmh, tempC, humPct, pm25, pm10, aqi;
        public int aqiCat = -1, predCat = -1;
        public double predConf;
        public String weatherSource = "";
    }

    private File dir;
    private PrintWriter csv;
    private int saved;
    private volatile boolean on;
    private volatile String note = "";

    public synchronized String start(Context ctx) {
        if (on) return null;
        try {
            File root = new File(ctx.getExternalFilesDir(null), "drives");
            dir = new File(root, "drive_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()));
            if (!new File(dir, "front").mkdirs()) return "Could not create " + dir;
            new File(dir, "rear").mkdirs();
            if (dir.getUsableSpace() < MIN_FREE_BYTES) return "Not enough free storage to record.";
            csv = new PrintWriter(new FileWriter(new File(dir, "drive.csv")));
            csv.println("frame,time,epoch_ms,lat,lon,speed_kmh,temp_c,hum_pct,pm25,pm10,aqi,aqi_cat,weather_source,pred_cat,pred_conf");
            saved = 0;
            note = "";
            on = true;
            return null;
        } catch (Exception e) {
            Log.e(TAG, "start", e);
            return "Could not start recording: " + e.getMessage();
        }
    }

    public synchronized void stop() {
        on = false;
        if (csv != null) { csv.close(); csv = null; }
    }

    public boolean isOn() { return on; }
    public synchronized int saved() { return saved; }
    public String note() { return note; }
    public synchronized String folder() { return dir == null ? "" : dir.getName(); }

    /** Saves one frame pair (RGBA; rear may be null with one camera) and its row. */
    public synchronized void save(Mat front, Mat rear, Row r) {
        if (!on || csv == null) return;
        if (dir.getUsableSpace() < MIN_FREE_BYTES) {
            note = "Stopped: storage almost full";
            stop();
            return;
        }
        long now = System.currentTimeMillis();
        String name = String.format(Locale.US, "%06d.jpg", saved + 1);
        if (!write(new File(dir, "front/" + name), front)) return;
        if (rear != null) write(new File(dir, "rear/" + name), rear);
        String[] cats = BenchmarkPipeline.CATEGORIES;
        csv.println(String.join(",", String.valueOf(saved + 1),
                new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(now)), String.valueOf(now),
                f(r.lat, 6), f(r.lon, 6), f(r.speedKmh, 1), f(r.tempC, 2), f(r.humPct, 1), f(r.pm25, 1), f(r.pm10, 1), f(r.aqi, 1),
                r.aqiCat >= 0 ? cats[r.aqiCat] : "", r.weatherSource,
                r.predCat >= 0 ? cats[r.predCat] : "", r.predCat >= 0 ? String.format(Locale.US, "%.3f", r.predConf) : ""));
        csv.flush();                                             // a power cut in the car loses at most one row
        saved++;
    }

    private static boolean write(File file, Mat rgba) {
        Mat bgr = new Mat();
        try {
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR);
            return Imgcodecs.imwrite(file.getAbsolutePath(), bgr, JPEG_95);
        } catch (Exception e) {
            Log.w(TAG, "could not save " + file, e);
            return false;
        } finally {
            bgr.release();
        }
    }

    private static String f(Double v, int decimals) {
        return v == null || v.isNaN() ? "" : String.format(Locale.US, "%." + decimals + "f", v);
    }
}
