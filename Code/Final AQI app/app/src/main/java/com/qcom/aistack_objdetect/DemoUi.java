package com.qcom.aistack_objdetect;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.material.card.MaterialCardView;

/** The page pieces of the Project demo pages, in the style of the Live pipeline page. */
class DemoUi {

    private final Activity a;
    private final float density;

    DemoUi(Activity a) {
        this.a = a;
        density = a.getResources().getDisplayMetrics().density;
    }

    int dp(float v) { return Math.round(v * density); }

    TextView text(float sp, int colorRes) {
        TextView t = new TextView(a);
        t.setTextSize(sp);
        t.setTextColor(a.getColor(colorRes));
        return t;
    }

    /** A section: a bold title, a grey explanation, and a white card for the content. */
    LinearLayout section(LinearLayout page, String name, String what) {
        TextView t = text(20, R.color.text_main);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setText(name);
        t.setPadding(0, dp(22), 0, dp(4));
        page.addView(t);
        if (what != null) {
            TextView w = text(13, R.color.text_muted);
            w.setText(what);
            w.setPadding(0, 0, 0, dp(8));
            page.addView(w);
        }
        return card(page);
    }

    LinearLayout card(LinearLayout page) {
        MaterialCardView card = new MaterialCardView(a);
        card.setCardBackgroundColor(a.getColor(R.color.card_bg));
        card.setRadius(dp(14));
        card.setCardElevation(0);
        card.setStrokeWidth(0);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.addView(box);
        page.addView(card);
        return box;
    }

    /** A label over a value. */
    TextView row(LinearLayout parent, String label) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));
        TextView k = text(13, R.color.text_muted);
        k.setText(label);
        TextView v = text(16, R.color.text_main);
        v.setText("–");
        r.addView(k);
        r.addView(v);
        if (parent.getChildCount() > 0) {
            View sep = new View(a);
            sep.setBackgroundColor(a.getColor(R.color.separator));
            parent.addView(sep, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.getResources().getDimensionPixelSize(R.dimen.hairline)));
        }
        parent.addView(r);
        return v;
    }

    TextView line(LinearLayout parent) {
        TextView t = text(14, R.color.text_main);
        t.setPadding(0, dp(8), 0, 0);
        parent.addView(t);
        return t;
    }

    /** A small tile with a big number and a label under it; returns the number's view. */
    TextView stat(LinearLayout row, String label) {
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable g = new GradientDrawable();
        g.setColor(a.getColor(R.color.page_bg));
        g.setCornerRadius(dp(10));
        box.setBackground(g);
        TextView v = text(22, R.color.text_main);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setText("–");
        TextView k = text(12, R.color.text_muted);
        k.setText(label);
        box.addView(v);
        box.addView(k);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(8));
        row.addView(box, lp);
        return v;
    }

    LinearLayout hrow(LinearLayout parent, int topMarginDp) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        parent.addView(r, lp);
        return r;
    }

    /** The six AQI categories as a colour key. */
    LinearLayout legend(LinearLayout parent) {
        LinearLayout r = null;
        for (int k = 0; k < 6; k++) {
            if (k % 3 == 0) r = hrow(parent, k == 0 ? 8 : 4);
            View sw = new View(a);
            GradientDrawable g = new GradientDrawable();
            g.setColor(DemoFleet.AQI_COLORS[k]);
            g.setCornerRadius(dp(2));
            sw.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(10), dp(10));
            lp.setMarginStart(k % 3 == 0 ? 0 : dp(10));
            lp.setMarginEnd(dp(3));
            r.addView(sw, lp);
            TextView t = text(11, R.color.text_muted);
            t.setText(AqiSmoother.NAMES[k]);
            r.addView(t);
        }
        return r;
    }
}
