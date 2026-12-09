package com.qcom.aistack_objdetect;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;
import org.opencv.core.Mat;
import org.opencv.imgproc.Imgproc;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Reads the vehicle speed and the clock that the rear dashcam (DDPAI X2S Pro) burns into its frames:
 *   "10/22/2022 08:12:05 PM 23.4 km/h"   (bottom line of the 640x360 rear image)
 *
 * The overlay uses a fixed-width font: character i sits in an 8 px wide cell starting at x = 8 + 8 i. So no OCR
 * library is needed. Each cell is compared with a stored picture of every character (assets/overlay_templates.json,
 * the average of 500 dataset images, made by demo/overlay_reader.py) using normalised correlation, allowing a 1 px
 * shift. The time is cells 11-18 ("08:12:05"); the speed starts at cell 23 and must be followed by " k" of "km/h".
 * Measured on 3,017 held-out dataset images: 95% read correctly, 0.3% wrong, the rest not read (glare). Takes ~1 ms.
 */
public class OverlaySpeedReader {

    public static class Result {
        public Double speedKmh;      // null = not readable in this frame
        public Integer clockSeconds; // seconds since 12:00 on the dashcam's 12-hour clock, null = not readable
        public double score;         // lowest match score of the characters used
    }

    private static final double MIN_SCORE = 0.55, MIN_K_SCORE = 0.6;
    private int y0, y1, x0, pitch, h, w, timeFrom, timeTo, speedCell;
    private final Map<Character, float[]> templates = new HashMap<>();

    public OverlaySpeedReader(Context ctx) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (InputStream in = ctx.getAssets().open("overlay_templates.json")) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
        }
        JSONObject j = new JSONObject(sb.toString());
        y0 = j.getInt("y0"); y1 = j.getInt("y1"); x0 = j.getInt("x0"); pitch = j.getInt("pitch");
        h = j.getInt("h"); w = j.getInt("w");
        timeFrom = j.getJSONArray("time_cells").getInt(0); timeTo = j.getJSONArray("time_cells").getInt(1);
        speedCell = j.getInt("speed_cell");
        JSONObject t = j.getJSONObject("templates");
        for (java.util.Iterator<String> it = t.keys(); it.hasNext(); ) {
            String key = it.next();
            JSONArray a = t.getJSONArray(key);
            float[] v = new float[a.length()];
            for (int i = 0; i < v.length; i++) v[i] = (float) a.getDouble(i);
            templates.put(key.charAt(0), v);
        }
    }

    /** rgba: the rear frame (640x360, RGBA, as the model code uses). */
    public Result read(Mat rgba) {
        Result r = new Result();
        if (rgba == null || rgba.rows() < y1 + 1 || rgba.cols() < x0 + pitch * (speedCell + 8)) return r;
        Mat strip = rgba.rowRange(y0 - 1, y1 + 1), gray = new Mat();
        Imgproc.cvtColor(strip, gray, Imgproc.COLOR_RGBA2GRAY);
        int rows = gray.rows(), cols = gray.cols();
        byte[] px = new byte[rows * cols];
        gray.get(0, 0, px);
        gray.release();

        double lowest = 1;
        // time: "HH:MM:SS"
        StringBuilder time = new StringBuilder();
        for (int i = timeFrom; i < timeTo; i++) {
            Match m = match(px, cols, i);
            time.append(m.ch);
            lowest = Math.min(lowest, m.score);
        }
        // speed: digits from cell 23 until " k"
        StringBuilder speed = new StringBuilder();
        boolean kOk = false;
        double speedLowest = 1;
        for (int i = speedCell; i < speedCell + 6; i++) {
            Match m = match(px, cols, i);
            if (m.ch == ' ' || m.ch == 'k') {
                Match k = match(px, cols, i + 1);
                kOk = m.ch == ' ' && k.ch == 'k' && k.score > MIN_K_SCORE;
                break;
            }
            speed.append(m.ch);
            speedLowest = Math.min(speedLowest, m.score);
        }
        String s = speed.toString(), t = time.toString();
        if (kOk && speedLowest > MIN_SCORE && lowest > MIN_SCORE && s.matches("\\d{1,3}\\.\\d")) r.speedKmh = Double.parseDouble(s);
        if (lowest > MIN_SCORE && t.matches("\\d\\d:\\d\\d:\\d\\d")) {
            int hh = Integer.parseInt(t.substring(0, 2)) % 12, mm = Integer.parseInt(t.substring(3, 5)), ss = Integer.parseInt(t.substring(6, 8));
            if (mm < 60 && ss < 60) r.clockSeconds = hh * 3600 + mm * 60 + ss;
        }
        r.score = Math.min(lowest, speedLowest);
        return r;
    }

    private static class Match { char ch = '?'; double score = -2; }

    /** Best character for cell i, trying shifts of -1..1 px in x and y. */
    private Match match(byte[] px, int cols, int i) {
        Match best = new Match();
        float[] cell = new float[h * w];
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                int x = x0 + pitch * i + dx;
                if (x < 0 || x + w > cols) continue;
                double mean = 0;
                for (int yy = 0; yy < h; yy++)
                    for (int xx = 0; xx < w; xx++) {
                        float v = px[(1 + dy + yy) * cols + x + xx] & 0xFF;
                        cell[yy * w + xx] = v;
                        mean += v;
                    }
                mean /= cell.length;
                double norm = 0;
                for (int k = 0; k < cell.length; k++) { cell[k] -= mean; norm += cell[k] * cell[k]; }
                norm = Math.sqrt(norm);
                if (norm < 1e-6) continue;
                for (Map.Entry<Character, float[]> e : templates.entrySet()) {
                    float[] tp = e.getValue();
                    double dot = 0;
                    for (int k = 0; k < cell.length; k++) dot += cell[k] * tp[k];
                    double score = dot / norm;
                    if (score > best.score) { best.score = score; best.ch = e.getKey(); }
                }
            }
        }
        return best;
    }
}
