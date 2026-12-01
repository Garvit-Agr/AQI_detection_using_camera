package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Bundle;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Study tool (not part of the normal app, started over adb):
 *   adb shell am start -n com.qcom.aistack_objdetect/.TtaStudyActivity [--es model libqnn_transformer.so] [--ei start 1600]
 * --ei start N continues from test sample N into a separate file (..._fromN.csv), e.g. after the app was stopped.
 *
 * For every test sample it runs the model on the NPU once per TTA view (original, mirrored, upside down,
 * brighter x1.1, mirrored + darker x0.95), separately, and writes the final class probabilities of each view to
 * files/tta_views_<model>.csv. Any combination of views can then be scored offline by averaging those rows,
 * which is exactly what the app's TTA does, without running the model again.
 */
public class TtaStudyActivity extends AppCompatActivity {

    private TextView text;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        OpenCVLoader.initDebug();
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        text = new TextView(this);
        text.setPadding(48, 120, 48, 48);
        text.setTextSize(16);
        setContentView(text);
        String model = getIntent().getStringExtra("model");
        if (model == null) model = QNNHelper.TRANSFORMER_ML;
        final String m = model;
        final int start = getIntent().getIntExtra("start", 0);
        String vs = getIntent().getStringExtra("views");        // "tta" (default, the app's 5), "original" (1), "extra" (10)
        viewSet = vs == null ? "tta" : vs;
        new Thread(() -> run(m, start), "tta-study").start();
    }

    private void show(String s) { runOnUiThread(() -> text.setText(s)); }

    private static class Sample { Mat front, rear; float[] weather; String id, truth; }

    private String viewSet = "tta";

    /** Number of views in the chosen set. */
    private int viewCount() { return "original".equals(viewSet) ? 1 : "extra".equals(viewSet) ? EXTRA_NAMES.length : TestTimeAugmentation.COLAB_VIEWS; }

    /** Names of the extra views (study only, not used by the app). */
    static final String[] EXTRA_NAMES = {"original", "centre zoom x1.25", "top 60% (sky + horizon)", "middle band (the distance)",
            "gamma brighten 0.7", "contrast x1.2", "CLAHE local contrast", "rotate 3 deg", "shift 8% sideways", "light blur"};

    private Mat view(Mat src, int v) {
        if (!"extra".equals(viewSet)) return TestTimeAugmentation.colabView(src, v);
        int w = src.cols(), h = src.rows();
        Mat out = new Mat();
        switch (v) {
            case 0: return src;
            case 1: src.submat(new org.opencv.core.Rect(w / 10, h / 10, w * 8 / 10, h * 8 / 10)).copyTo(out); break;
            case 2: src.submat(new org.opencv.core.Rect(0, 0, w, h * 6 / 10)).copyTo(out); break;
            case 3: src.submat(new org.opencv.core.Rect(0, h * 15 / 100, w, h * 6 / 10)).copyTo(out); break;
            case 4: {                                               // gamma 0.7: lifts dark areas
                Mat lut = new Mat(1, 256, org.opencv.core.CvType.CV_8U);
                byte[] t = new byte[256];
                for (int i = 0; i < 256; i++) t[i] = (byte) Math.min(255, Math.round(255 * Math.pow(i / 255.0, 0.7)));
                lut.put(0, 0, t);
                org.opencv.core.Core.LUT(src, lut, out);
                lut.release();
                break;
            }
            case 5: {                                               // contrast x1.2 around the image mean
                org.opencv.core.Scalar m = org.opencv.core.Core.mean(src);
                src.convertTo(out, -1, 1.2, 0);
                org.opencv.core.Core.subtract(out, new org.opencv.core.Scalar(0.2 * m.val[0], 0.2 * m.val[1], 0.2 * m.val[2], 0), out);
                break;
            }
            case 6: {                                               // CLAHE on the brightness channel
                Mat rgb = new Mat(), lab = new Mat();
                org.opencv.imgproc.Imgproc.cvtColor(src, rgb, org.opencv.imgproc.Imgproc.COLOR_RGBA2RGB);
                org.opencv.imgproc.Imgproc.cvtColor(rgb, lab, org.opencv.imgproc.Imgproc.COLOR_RGB2Lab);
                java.util.List<Mat> ch = new ArrayList<>();
                org.opencv.core.Core.split(lab, ch);
                org.opencv.imgproc.Imgproc.createCLAHE(2.0, new org.opencv.core.Size(8, 8)).apply(ch.get(0), ch.get(0));
                org.opencv.core.Core.merge(ch, lab);
                org.opencv.imgproc.Imgproc.cvtColor(lab, rgb, org.opencv.imgproc.Imgproc.COLOR_Lab2RGB);
                org.opencv.imgproc.Imgproc.cvtColor(rgb, out, org.opencv.imgproc.Imgproc.COLOR_RGB2RGBA);
                rgb.release(); lab.release(); for (Mat c : ch) c.release();
                break;
            }
            case 7: {
                Mat rot = org.opencv.imgproc.Imgproc.getRotationMatrix2D(new org.opencv.core.Point(w / 2.0, h / 2.0), 3, 1.0);
                org.opencv.imgproc.Imgproc.warpAffine(src, out, rot, src.size(), org.opencv.imgproc.Imgproc.INTER_LINEAR, org.opencv.core.Core.BORDER_REFLECT);
                rot.release();
                break;
            }
            case 8: src.submat(new org.opencv.core.Rect(w * 8 / 100, 0, w * 92 / 100, h)).copyTo(out); break;
            default: org.opencv.imgproc.Imgproc.GaussianBlur(src, out, new org.opencv.core.Size(5, 5), 1.2); break;
        }
        return out;
    }

    private void run(String model, int start) {
        HomeScreenActivity.npuModelChangedElsewhere = true;
        QNNHelper helper = new QNNHelper(getApplication());
        try {
            show("Loading " + model + " on the NPU...");
            if (!helper.loadingMODELS("libQnnHtp.so", model, "burst")) { show("Could not load the model."); return; }
            helper.setTta(false);
            List<String> rows = readTestRows();
            String dir = getFilesDir().getAbsolutePath();
            File out = new File(getExternalFilesDir(null), "tta_views_" + model.replace("lib", "").replace(".so", "")
                    + ("tta".equals(viewSet) ? "" : "_" + viewSet)
                    + (start > 0 ? "_from" + start : "") + ".csv");
            ExecutorService loaders = Executors.newFixedThreadPool(4);
            List<Future<Sample>> pending = new ArrayList<>();
            int next = start;
            long t0 = System.currentTimeMillis();
            try (PrintWriter w = new PrintWriter(out)) {
                StringBuilder head = new StringBuilder("image,truth");
                for (int v = 0; v < viewCount(); v++) for (int c = 0; c < 6; c++) head.append(",v").append(v).append("_p").append(c);
                w.println(head);
                for (int i = start; i < rows.size(); i++) {
                    while (next < rows.size() && next < i + 8) { final String r = rows.get(next++); pending.add(loaders.submit(() -> load(r, dir))); }
                    Sample s = pending.remove(0).get();
                    if (s == null) continue;
                    StringBuilder line = new StringBuilder(s.id + "," + s.truth);
                    boolean ok = true;
                    for (int v = 0; v < viewCount() && ok; v++) {
                        Mat f = view(s.front, v), r = view(s.rear, v);
                        float[] logp = helper.inferAQIAuto(QNNHelper.MAIN, f, r, s.weather);
                        if (v > 0) { f.release(); r.release(); }
                        if (logp == null || logp.length != 6) { ok = false; break; }
                        double[] p = softmax(logp);
                        for (double x : p) line.append(',').append(String.format(java.util.Locale.US, "%.6f", x));
                    }
                    s.front.release();
                    s.rear.release();
                    if (ok) w.println(line);
                    if (i % 25 == 0) show(String.format("TTA study (%s)\n%d / %d samples\n%.0f s\n\n%s", model, i, rows.size(),
                            (System.currentTimeMillis() - t0) / 1000.0, out.getAbsolutePath()));
                }
            }
            loaders.shutdown();
            show(String.format("Done: %d samples in %.0f s\n\n%s", rows.size(), (System.currentTimeMillis() - t0) / 1000.0, out.getAbsolutePath()));
        } catch (Exception e) {
            show("Error: " + e);
        } finally {
            helper.unloadQNN();
        }
    }

    private Sample load(String row, String dir) {
        String[] p = row.split(",");
        if (p.length < 10) return null;
        Bitmap fb = BitmapFactory.decodeFile(dir + "/New_front/" + p[1].trim() + ".png");
        Bitmap rb = BitmapFactory.decodeFile(dir + "/New_rear/" + p[1].trim() + ".png");
        if (fb == null || rb == null) return null;
        Sample s = new Sample();
        s.front = new Mat(); Utils.bitmapToMat(fb, s.front); fb.recycle();
        s.rear = new Mat(); Utils.bitmapToMat(rb, s.rear); rb.recycle();
        s.weather = DriveSources.weather(Double.parseDouble(p[4].trim()), Double.parseDouble(p[5].trim()), p[7].trim(),
                p[8].trim().equalsIgnoreCase("Night"));
        s.id = p[1].trim();
        s.truth = p[9].trim();
        return s;
    }

    private List<String> readTestRows() throws Exception {
        File csv = new File(getFilesDir(), "test_split.csv");
        if (!csv.exists()) {
            try (InputStream is = getAssets().open("test_split.csv"); FileOutputStream fos = new FileOutputStream(csv)) {
                byte[] buf = new byte[8192];
                int len;
                while ((len = is.read(buf)) != -1) fos.write(buf, 0, len);
            }
        }
        List<String> out = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new FileReader(csv))) {
            String line;
            boolean first = true;
            while ((line = br.readLine()) != null) {
                if (first) { first = false; continue; }
                if (!line.trim().isEmpty()) out.add(line);
            }
        }
        return out;
    }

    private static double[] softmax(float[] z) {
        double max = Double.NEGATIVE_INFINITY, total = 0;
        for (float v : z) max = Math.max(max, v);
        double[] e = new double[z.length];
        for (int i = 0; i < z.length; i++) { e[i] = Math.exp(z[i] - max); total += e[i]; }
        for (int i = 0; i < z.length; i++) e[i] /= total;
        return e;
    }
}
