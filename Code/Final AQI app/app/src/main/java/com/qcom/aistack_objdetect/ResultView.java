package com.qcom.aistack_objdetect;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.progressindicator.LinearProgressIndicator;

/**
 * Draws the "Result" card: either one prediction (category, confidence, probability bars)
 * or a benchmark summary (four numbers and per-category accuracy bars).
 */
public class ResultView {

    public static final String[] CATEGORIES = {"Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe"};
    private static final int[] CATEGORY_COLORS = {
            R.color.aqi_good, R.color.aqi_satisfactory, R.color.aqi_moderate,
            R.color.aqi_poor, R.color.aqi_very_poor, R.color.aqi_severe};

    private final Context ctx;
    private final LinearLayout container;

    /** Adds a view (e.g. the benchmark graphs) under what is shown. */
    public void append(android.view.View v, int heightPx) {
        container.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, heightPx));
    }

    public ResultView(Context ctx, LinearLayout container) {
        this.ctx = ctx;
        this.container = container;
    }

    public void clear() {
        container.removeAllViews();
    }

    // ---------------------------------------------------------------------------------------------
    // One prediction
    // ---------------------------------------------------------------------------------------------
    public void showPrediction(float[] probs, int predIdx, String expectedCategory,
                              String modelName, String processor, long latencyMs) {
        clear();
        container.addView(caption("Predicted AQI category"));

        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(badge(predIdx));
        TextView conf = text(String.format("   %.1f%% confident", probs[predIdx] * 100), 16, R.color.text_muted);
        row.addView(conf);
        container.addView(row);

        if (expectedCategory != null) {
            boolean correct = CATEGORIES[predIdx].equalsIgnoreCase(expectedCategory);
            TextView truth = text("True label: " + expectedCategory + "  ·  " + (correct ? "Correct" : "Wrong"),
                    14, correct ? R.color.ok_green : R.color.bad_red);
            truth.setPadding(0, dp(10), 0, 0);
            container.addView(truth);
        }

        container.addView(divider());
        container.addView(caption("Class probabilities"));
        for (int i = 0; i < 6; i++) {
            container.addView(barRow(CATEGORIES[i], probs[i], String.format("%.1f%%", probs[i] * 100), i));
        }

        container.addView(divider());
        container.addView(text(modelName + "  ·  " + processor + "  ·  " + latencyMs + " ms", 13, R.color.text_muted));
    }

    // ---------------------------------------------------------------------------------------------
    // Benchmark
    // ---------------------------------------------------------------------------------------------
    /** Everything one benchmark run measured. */
    public static class Bench {
        public String processor, pipeline;
        public int evaluated, correct, npuSamples, gpuSamples, loaders, npuBusy;
        public float totalSec;
        public double npuMs, gpuMs;                 // one model run (4 views) on that processor, per sample it handled
        public int[] classTotal = new int[6], classCorrect = new int[6];
        public float throughput() { return totalSec > 0 ? evaluated / totalSec : 0; }
    }

    public void showBenchmark(Bench b) {
        clear();
        container.addView(caption("Benchmark · " + b.evaluated + " test samples · " + b.pipeline));

        float acc = 100f * b.correct / Math.max(1, b.evaluated);
        row(stat(String.format("%.1f%%", acc), "ACCURACY", b.correct + " / " + b.evaluated, R.color.ok_green),
            stat(String.format("%.1f /s", b.throughput()), "THROUGHPUT", null, R.color.ios_blue));
        row(stat(String.format("%.1f ms", 1000.0 * b.totalSec / Math.max(1, b.evaluated)), "TIME PER SAMPLE", null, R.color.ios_blue),
            stat(String.format("%.1f ms", b.npuMs), b.processor + " RUN (4 VIEWS)", null, R.color.ios_indigo));
        if (b.gpuSamples > 0)
            row(stat(String.format("%.1f ms", b.gpuMs), "GPU RUN (4 VIEWS)", null, R.color.ios_purple),
                stat(String.format("%,d · %,d", b.npuSamples, b.gpuSamples), "SAMPLES " + b.processor + " · GPU", null, R.color.ios_purple));
        row(stat(String.format("%.1f s", b.totalSec), "TOTAL TIME", null, R.color.ios_orange),
            stat(b.npuBusy + "%", b.processor + " BUSY", null, R.color.ios_orange));
        row(stat(String.valueOf(b.loaders), "CPU LOADER THREADS", null, R.color.ios_gray),
            stat("4", "TTA VIEWS", null, R.color.ios_gray));

        container.addView(divider());
        container.addView(caption("Accuracy per category"));
        for (int k = 0; k < 6; k++) {
            if (b.classTotal[k] == 0) continue;
            float frac = b.classCorrect[k] / (float) b.classTotal[k];
            container.addView(barRow(CATEGORIES[k], frac, b.classCorrect[k] + " / " + b.classTotal[k], k));
        }
    }

    private void row(View... tiles) {
        LinearLayout r = horizontal();
        for (View t : tiles) r.addView(t);
        container.addView(r);
    }

    // ---------------------------------------------------------------------------------------------
    // Small building blocks
    // ---------------------------------------------------------------------------------------------

    /** Category name in a coloured pill. */
    private TextView badge(int idx) {
        TextView t = text(CATEGORIES[idx], 20, 0);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        boolean darkText = idx == 1 || idx == 2;   // Satisfactory / Moderate are light colours
        t.setTextColor(darkText ? 0xFF000000 : 0xFFFFFFFF);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color(CATEGORY_COLORS[idx]));
        bg.setCornerRadius(dp(100));
        t.setBackground(bg);
        t.setPadding(dp(16), dp(7), dp(16), dp(7));
        return t;
    }

    /** "Moderate  [=====     ]  25.6%" */
    private View barRow(String label, float fraction, String value, int colorIdx) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView name = text(label, 14, R.color.text_main);
        name.setLayoutParams(new LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(name);

        LinearProgressIndicator bar = new LinearProgressIndicator(ctx);
        bar.setMax(1000);
        bar.setProgressCompat(Math.round(fraction * 1000), false);
        bar.setIndicatorColor(color(CATEGORY_COLORS[colorIdx]));
        bar.setTrackColor(color(R.color.ios_switch_off));
        bar.setTrackThickness(dp(6));
        bar.setTrackCornerRadius(dp(3));
        bar.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(bar);

        TextView v = text(value, 13, R.color.text_muted);
        v.setGravity(Gravity.END);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(68), LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(v);
        return row;
    }

    /** Big number with a small label under it, on a grey rounded tile (like the iOS Health app). */
    private View stat(String value, String label) { return stat(value, null, label, R.color.text_main); }

    /** A box: small caps title, big value in `colorRes`, grey explanation under it. */
    private View stat(String value, String title, String detail, int colorRes) {
        LinearLayout tile = new LinearLayout(ctx);
        tile.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color(R.color.page_bg));
        bg.setCornerRadius(dp(12));
        tile.setBackground(bg);
        tile.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        tile.setLayoutParams(lp);

        if (title != null) {
            TextView k = text(title, 11, R.color.text_muted);
            k.setTypeface(Typeface.DEFAULT_BOLD);
            k.setLetterSpacing(0.05f);
            tile.addView(k);
        }
        TextView v = text(value, 22, colorRes);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setMaxLines(1);
        v.setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        tile.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(32)));
        if (detail != null) tile.addView(text(detail, 12, R.color.text_muted));
        return tile;
    }

    /** Small grey uppercase heading inside the card. */
    private TextView caption(String s) {
        TextView t = text(s.toUpperCase(java.util.Locale.ROOT), 12, R.color.section_header);
        t.setLetterSpacing(0.03f);
        t.setPadding(0, dp(2), 0, dp(8));
        return t;
    }

    private View divider() {
        View d = new View(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                ctx.getResources().getDimensionPixelSize(R.dimen.hairline));
        lp.setMargins(0, dp(14), 0, dp(12));
        d.setLayoutParams(lp);
        d.setBackgroundColor(color(R.color.separator));
        return d;
    }

    private LinearLayout horizontal() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }

    private TextView text(String s, int sp, int colorRes) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(sp);
        if (colorRes != 0) t.setTextColor(color(colorRes));
        return t;
    }

    private int color(int res) {
        return ContextCompat.getColor(ctx, res);
    }

    private int dp(int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }
}
