package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;

import org.opencv.android.OpenCVLoader;
import org.opencv.android.Utils;
import org.opencv.core.Mat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Recorded drive: the model run on a drive recorded by the car's dashcam (front + rear), read from memory.
 *
 * The QIDK takes one camera, so a drive is recorded on the dashcam's SD card and processed here afterwards. Copy the
 * card to the laptop, make the plan there (08_City_AQI_Server/drive_tool.py prepare: which clip and second to read,
 * its true time from the GPS log, the weather from the sensor node, the position), and push the folder:
 *     adb push <drive folder>/. /sdcard/Android/data/com.qcom.aistack_objdetect/files/recorded/<name>/
 * Each planned moment: the front and rear frames are decoded from the clips, the model runs on the NPU (Transformer +
 * ML, 4 TTA views, trees), and one row goes to readings.csv in the same folder: the plan's columns, the class, how sure,
 * the 6 probabilities, and the time it took (decode, NPU, total). An interrupted run carries on where it stopped.
 * Then: drive_tool.py map readings.csv draws the drive on the map and compares the sampling rules.
 * Without a plan.csv, every front clip is read once a second with default weather and no position.
 *
 * adb: am start -n com.qcom.aistack_objdetect/.RecordedDriveActivity --es drive <name> [--ez autorun true]
 */
public class RecordedDriveActivity extends AppCompatActivity {

    static { System.loadLibrary("objectdetectionYoloNas"); }

    private static final String TAG = "RecordedDrive";
    private static final String[] CATS = BenchmarkPipeline.CATEGORIES;

    private DemoUi ui;
    private File root;
    private String drive;
    private LinearLayout driveList;
    private TextView status, planLine, sDone, sRate, sMs, sEta;
    private ImageView preview;
    private ProgressBar progress;
    private LinearLayout strip;
    private MaterialButton runButton;
    private volatile boolean running;
    private Thread worker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        OpenCVLoader.initDebug();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        ui = new DemoUi(this);
        root = new File(getExternalFilesDir(null), "recorded");
        if (!root.exists()) root.mkdirs();
        android.content.Intent in = getIntent();
        drive = in != null ? in.getStringExtra("drive") : null;
        setContentView(buildPage());
        listDrives();
        HomeScreenActivity.npuModelChangedElsewhere = true;
        if (drive != null && in.getBooleanExtra("autorun", false)) start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        running = false;
        if (worker != null) worker.interrupt();
    }

    // ---------------------------------------------------------------------------------------------
    // The plan: one row per moment to read
    // ---------------------------------------------------------------------------------------------

    static class Sample {
        String[] row;               // the plan's own columns, written back unchanged
        String front, rear;         // clip paths relative to the drive folder
        long videoMs;
        double temp = 28, hum = 50;
        String season = "Monsoon";
        boolean night;
        int index;
    }

    private List<String> header = new ArrayList<>();

    /** plan.csv if there is one, else every front clip once a second. */
    private List<Sample> plan(File dir) throws Exception {
        File p = new File(dir, "plan.csv");
        List<Sample> out = new ArrayList<>();
        if (p.exists()) {
            try (BufferedReader br = new BufferedReader(new FileReader(p))) {
                header = new ArrayList<>(Arrays.asList(br.readLine().split(",", -1)));
                int iF = header.indexOf("clip_front"), iR = header.indexOf("clip_rear"), iV = header.indexOf("video_ms"),
                        iT = header.indexOf("temp_c"), iH = header.indexOf("hum_pct"), iS = header.indexOf("season"), iN = header.indexOf("night");
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.trim().isEmpty()) continue;
                    String[] c = line.split(",", -1);
                    Sample s = new Sample();
                    s.row = c;
                    s.index = out.size();
                    s.front = c[iF];
                    s.rear = iR >= 0 ? c[iR] : "";
                    s.videoMs = Long.parseLong(c[iV]);
                    if (iT >= 0 && !c[iT].isEmpty()) s.temp = Double.parseDouble(c[iT]);
                    if (iH >= 0 && !c[iH].isEmpty()) s.hum = Double.parseDouble(c[iH]);
                    if (iS >= 0 && !c[iS].isEmpty()) s.season = c[iS];
                    if (iN >= 0 && !c[iN].isEmpty()) s.night = c[iN].equals("1") || c[iN].equalsIgnoreCase("true");
                    out.add(s);
                }
            }
            return out;
        }
        // no plan: every front clip, once a second
        header = new ArrayList<>(Arrays.asList("sample", "clip_front", "clip_rear", "video_ms"));
        List<File> clips = new ArrayList<>();
        collect(dir, clips, 0);
        clips.sort((a, b) -> a.getPath().compareTo(b.getPath()));
        for (File f : clips) {
            if (isRear(f)) continue;
            File r = rearOf(f, clips);
            long len = duration(f);
            String rel = relative(dir, f), relR = r == null ? "" : relative(dir, r);
            for (long t = 500; t < len; t += 1000) {
                Sample s = new Sample();
                s.index = out.size();
                s.front = rel; s.rear = relR; s.videoMs = t;
                s.row = new String[]{String.valueOf(s.index), rel, relR, String.valueOf(t)};
                out.add(s);
            }
        }
        return out;
    }

    private static void collect(File dir, List<File> out, int depth) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { if (depth < 3) collect(f, out, depth + 1); continue; }
            String n = f.getName().toLowerCase(Locale.US);
            if (n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".ts") || n.endsWith(".avi") || n.endsWith(".mkv")) out.add(f);
        }
    }

    static boolean isRear(File f) {
        String p = f.getParentFile() == null ? "" : f.getParentFile().getName().toLowerCase(Locale.US);
        if (p.contains("rear") || p.contains("back")) return true;
        String base = f.getName().replaceFirst("\\.[^.]+$", "");
        return base.endsWith("_R") || base.endsWith("R") || base.toLowerCase(Locale.US).endsWith("rear");
    }

    private static File rearOf(File front, List<File> all) {
        String base = front.getName().replaceFirst("\\.[^.]+$", ""), ext = front.getName().substring(base.length());
        String rearName = base.endsWith("F") ? base.substring(0, base.length() - 1) + "R" + ext : null;
        for (File c : all) if (c != front && isRear(c) && (c.getName().equals(rearName) || c.getName().equals(front.getName()))) return c;
        return null;
    }

    private static long duration(File f) {
        MediaMetadataRetriever m = new MediaMetadataRetriever();
        try {
            m.setDataSource(f.getAbsolutePath());
            String d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) {
            return 0;
        } finally {
            try { m.release(); } catch (Exception ignored) { }
        }
    }

    private static String relative(File dir, File f) { return dir.toURI().relativize(f.toURI()).getPath(); }

    // ---------------------------------------------------------------------------------------------
    // Processing
    // ---------------------------------------------------------------------------------------------

    private void start() {
        if (running || drive == null) return;
        running = true;
        runButton.setText("Stop");
        worker = new Thread(this::process, "recorded-drive");
        worker.start();
    }

    private void stopRun() {
        running = false;
        if (worker != null) worker.interrupt();
    }

    private void say(String s) { runOnUiThread(() -> status.setText(s)); }

    private void process() {
        File dir = new File(root, drive);
        QNNHelper helper = new QNNHelper(getApplication());
        MediaMetadataRetriever mf = null, mr = null;
        String openF = null, openR = null;
        try {
            List<Sample> plan = plan(dir);
            if (plan.isEmpty()) { say("No clips found in " + dir.getAbsolutePath()); return; }
            File out = new File(dir, "readings.csv");
            Set<Integer> done = done(out);
            boolean fresh = !out.exists() || done.isEmpty();
            say("Loading the model on the NPU…");
            if (!helper.loadingMODELS("libQnnHtp.so", QNNHelper.TRANSFORMER_ML, "burst")) { say("Could not load the model on the NPU."); return; }
            helper.setTta(true);
            try (PrintWriter w = new PrintWriter(new FileWriter(out, !fresh))) {
                if (fresh) {
                    StringBuilder h = new StringBuilder(String.join(",", header));
                    h.append(",pred_class,pred_index,confidence");
                    for (String c : CATS) h.append(",p_").append(c.replace(' ', '_'));
                    h.append(",value,sd,decode_ms,npu_ms,total_ms");
                    w.println(h);
                }
                long t0 = System.currentTimeMillis();
                int n = 0, total = plan.size();
                for (Sample s : plan) {
                    if (!running || Thread.currentThread().isInterrupted()) break;
                    if (done.contains(s.index)) continue;
                    long a = System.nanoTime();
                    if (!s.front.equals(openF)) {
                        if (mf != null) mf.release();
                        mf = new MediaMetadataRetriever();
                        mf.setDataSource(new File(dir, s.front).getAbsolutePath());
                        openF = s.front;
                    }
                    boolean hasRear = s.rear != null && !s.rear.isEmpty();
                    if (hasRear && !s.rear.equals(openR)) {
                        if (mr != null) mr.release();
                        mr = new MediaMetadataRetriever();
                        mr.setDataSource(new File(dir, s.rear).getAbsolutePath());
                        openR = s.rear;
                    }
                    Bitmap fb = mf.getFrameAtTime(s.videoMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST);
                    Bitmap rb = hasRear ? mr.getFrameAtTime(s.videoMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST) : null;
                    if (fb == null) continue;
                    Bitmap shown = fb.copy(Bitmap.Config.ARGB_8888, false);
                    Mat f = toMat(fb), r = rb != null ? toMat(rb) : f;            // no rear clip: the front is used for both
                    long decode = System.nanoTime() - a;
                    QNNHelper.Timing tm = new QNNHelper.Timing();
                    float[] logits = helper.inferAQITimed(QNNHelper.MAIN, f, r, DriveSources.weather(s.temp, s.hum, s.season, s.night), tm);
                    long totalNs = System.nanoTime() - a;
                    f.release();
                    if (r != f) r.release();
                    if (logits == null) continue;
                    double[] p = DemoFleet.softmax(logits);
                    int cat = DemoFleet.argmax(p);
                    double[] v = AreaMap.valueOf(p);
                    StringBuilder row = new StringBuilder(String.join(",", s.row));
                    row.append(',').append(CATS[cat]).append(',').append(cat).append(String.format(Locale.US, ",%.4f", p[cat]));
                    for (double x : p) row.append(String.format(Locale.US, ",%.5f", x));
                    row.append(String.format(Locale.US, ",%.1f,%.1f,%.1f,%.1f,%.1f", v[0], v[1], decode / 1e6, tm.npuNs / 1e6, totalNs / 1e6));
                    w.println(row);
                    n++;
                    done.add(s.index);
                    final int doneN = done.size(), c = cat;
                    final double conf = p[cat], ms = totalNs / 1e6, perS = n * 1000.0 / Math.max(1, System.currentTimeMillis() - t0);
                    runOnUiThread(() -> {
                        preview.setImageBitmap(shown);
                        progress.setProgress((int) (1000L * doneN / total));
                        sDone.setText(String.format(Locale.US, "%,d / %,d", doneN, total));
                        sRate.setText(String.format(Locale.US, "%.1f/s", perS));
                        sMs.setText(String.format(Locale.US, "%.0f ms", ms));
                        sEta.setText(DemoFleet.clock((total - doneN) / Math.max(0.01, perS)));
                        addToStrip(c, conf);
                        status.setText(String.format(Locale.US, "%s  ·  %s, %.0f%% sure", s.front, CATS[c], 100 * conf));
                    });
                }
                w.flush();
            }
            say(done.size() >= plan.size() ? "Done  ·  readings.csv is in the drive folder" : "Stopped  ·  Run again to carry on");
        } catch (Exception e) {
            Log.e(TAG, "processing failed", e);
            say("Failed: " + e.getMessage());
        } finally {
            try { if (mf != null) mf.release(); if (mr != null) mr.release(); } catch (Exception ignored) { }
            helper.unloadQNN();
            running = false;
            runOnUiThread(() -> runButton.setText("Process"));
        }
    }

    /** The samples already in readings.csv (to carry on after a stop). */
    private Set<Integer> done(File out) {
        Set<Integer> s = new HashSet<>();
        if (!out.exists()) return s;
        try (BufferedReader br = new BufferedReader(new FileReader(out))) {
            String line = br.readLine();
            while ((line = br.readLine()) != null) {
                int k = line.indexOf(',');
                if (k > 0) try { s.add(Integer.parseInt(line.substring(0, k))); } catch (NumberFormatException ignored) { }
            }
        } catch (Exception ignored) { }
        return s;
    }

    private static Mat toMat(Bitmap b) {
        Mat m = new Mat();
        Utils.bitmapToMat(b, m);
        b.recycle();
        return m;
    }

    private void addToStrip(int cat, double conf) {
        View v = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(ui.dp(2));
        g.setColor(DemoFleet.AQI_COLORS[cat]);
        v.setBackground(g);
        v.setAlpha(0.35f + 0.65f * (float) Math.min(1, conf));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ui.dp(22), 1);
        lp.setMarginEnd(ui.dp(2));
        strip.addView(v, lp);
        while (strip.getChildCount() > 40) strip.removeViewAt(0);
    }

    // ---------------------------------------------------------------------------------------------

    private void listDrives() {
        driveList.removeAllViews();
        File[] ds = root.listFiles(File::isDirectory);
        if (ds == null || ds.length == 0) {
            TextView t = ui.text(13, R.color.text_muted);
            t.setText("No drives yet. Push one to " + root.getAbsolutePath());
            driveList.addView(t);
            return;
        }
        Arrays.sort(ds);
        if (drive == null) drive = ds[ds.length - 1].getName();
        for (File d : ds) {
            TextView t = ui.text(15, R.color.text_main);
            boolean on = d.getName().equals(drive);
            t.setText((on ? "●  " : "○  ") + d.getName() + (new File(d, "readings.csv").exists() ? "   (readings saved)" : ""));
            t.setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            t.setPadding(0, ui.dp(8), 0, ui.dp(8));
            t.setOnClickListener(v -> { if (!running) { drive = d.getName(); listDrives(); } });
            driveList.addView(t);
        }
        File dir = new File(root, drive);
        planLine.setText(new File(dir, "plan.csv").exists() ? "plan.csv found: times, weather and positions from the laptop"
                : "No plan.csv: every front clip once a second, default weather, no positions");
    }

    private View buildPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setDescendantFocusability(android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        scroll.setBackgroundColor(getColor(R.color.page_bg));
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(ui.dp(16), ui.dp(20), ui.dp(16), ui.dp(32));
        scroll.addView(page);

        TextView title = ui.text(30, R.color.text_main);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Recorded drive");
        page.addView(title);
        TextView sub = ui.text(14, R.color.text_muted);
        sub.setText("The dashcam's front + rear footage, read from memory, through the model on the NPU");
        page.addView(sub);

        LinearLayout d = ui.card(page);
        ((LinearLayout.LayoutParams) ((View) d.getParent()).getLayoutParams()).topMargin = ui.dp(12);
        driveList = new LinearLayout(this);
        driveList.setOrientation(LinearLayout.VERTICAL);
        d.addView(driveList);
        planLine = ui.text(12, R.color.text_muted);
        d.addView(planLine);
        runButton = new MaterialButton(this);
        runButton.setText("Process");
        runButton.setAllCaps(false);
        runButton.setTextSize(16);
        runButton.setCornerRadius(ui.dp(12));
        runButton.setOnClickListener(v -> { if (running) stopRun(); else start(); });
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(52));
        bp.topMargin = ui.dp(10);
        d.addView(runButton, bp);

        LinearLayout c = ui.card(page);
        ((LinearLayout.LayoutParams) ((View) c.getParent()).getLayoutParams()).topMargin = ui.dp(12);
        preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(0xFF000000);
        int w = getResources().getDisplayMetrics().widthPixels - ui.dp(60);
        c.addView(preview, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, w * 9 / 16));
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(8));
        pp.topMargin = ui.dp(10);
        c.addView(progress, pp);
        strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(22));
        sp.topMargin = ui.dp(10);
        c.addView(strip, sp);
        LinearLayout r1 = ui.hrow(c, 10);
        sDone = ui.stat(r1, "readings");
        sRate = ui.stat(r1, "speed");
        LinearLayout r2 = ui.hrow(c, 8);
        sMs = ui.stat(r2, "per reading");
        sEta = ui.stat(r2, "left");
        status = ui.text(12, R.color.text_muted);
        status.setPadding(0, ui.dp(8), 0, 0);
        c.addView(status);

        MaterialButton home = new MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle);
        home.setText("Home");
        home.setAllCaps(false);
        home.setTextSize(17);
        home.setOnClickListener(v -> finish());
        page.addView(home);
        return scroll;
    }
}
