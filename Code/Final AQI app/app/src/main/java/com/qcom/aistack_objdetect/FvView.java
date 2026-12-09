package com.qcom.aistack_objdetect;

import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * The look rate as a small sum anyone can follow: four tiles, m × v + c = f(v), each with what it is under it.
 * The result tile is filled; the others are soft. Under f(v) it shows the looks it takes in this second: f(v)
 * rounded up to a whole number (0.6 -> 1). Used by Drive and by each bus in the Fleet demo.
 */
final class FvView extends LinearLayout {

    private final UiKit ui;
    private final TextView m, v, c, f;
    private TextView fSub;

    FvView(Context ctx, UiKit ui) {
        super(ctx);
        this.ui = ui;
        setOrientation(VERTICAL);
        TextView title = ui.text(13, UiKit.MUTED, true);
        title.setText("f(v) = m × v + c   ·   how often it looks");
        addView(title);
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LayoutParams rlp = new LayoutParams(-1, -2);
        rlp.topMargin = ui.dp(10);
        addView(row, rlp);
        m = tile(row, "m", "per km/h", false);
        sign(row, "×");
        v = tile(row, "v", "km/h now", false);
        sign(row, "+");
        c = tile(row, "c", "base", false);
        sign(row, "=");
        f = tile(row, "f(v)", "looks / s", true);
        fSub = lastSub;
    }

    /** The current coefficients, the speed, and the rate they give. */
    void set(double mv, double speed, double cv, double rate) {
        m.setText(String.format(Locale.US, "%.4f", mv));
        v.setText(String.format(Locale.US, "%.0f", speed));
        c.setText(String.format(Locale.US, "%.2f", cv));
        f.setText(String.format(Locale.US, "%.2f", rate));
        int looks = DriveBatchPlan.looks(rate);
        fSub.setText(String.format(Locale.US, "→ %d / s", looks));
        setContentDescription(String.format(Locale.US, "f of v: %.4f times %.0f km/h plus %.2f equals %.2f, so %d readings this second",
                mv, speed, cv, rate, looks));
    }

    private TextView tile(LinearLayout row, String name, String what, boolean result) {
        LinearLayout t = new LinearLayout(getContext());
        t.setOrientation(VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8));
        t.setBackground(ui.shape(result ? UiKit.BLUE : UiKit.SOFT, 12));
        TextView n = ui.text(11, result ? 0xCCFFFFFF : UiKit.MUTED, true);
        n.setText(name);
        n.setGravity(Gravity.CENTER);
        t.addView(n);
        TextView value = ui.text(17, result ? 0xFFFFFFFF : UiKit.INK, true);
        value.setText("–");
        value.setGravity(Gravity.CENTER);
        value.setMaxLines(1);
        t.addView(value);
        TextView w = ui.text(10, result ? 0xCCFFFFFF : UiKit.MUTED, false);
        w.setText(what);
        w.setGravity(Gravity.CENTER);
        w.setMaxLines(1);
        t.addView(w);
        lastSub = w;
        row.addView(t, new LayoutParams(0, -2, result ? 1.2f : 1f));
        return value;
    }

    private TextView lastSub;

    private void sign(LinearLayout row, String s) {
        TextView t = ui.text(16, UiKit.MUTED, true);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        row.addView(t, new LayoutParams(ui.dp(18), -2));
    }
}
