package com.qcom.aistack_objdetect;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Shared spacing, controls and colours for the evaluation screens, in one ride-app style:
 *   colour    black and white with one brand ink; colour only where it means something
 *             (blue info, green good, amber warning, red danger, and the six AQI class colours)
 *   type      one sans-serif, six sizes (12 14 16 18 20 24) plus one display size (32) for hero numbers;
 *             big text is set slightly tighter
 *   spacing   steps of 4 dp; buttons twice as wide inside as they are tall
 *   depth     soft shadows on cards, stronger ones on what floats (sheets, menus)
 *   states    pressed (shrinks a little), selected, disabled (grey) and loading (spinner)
 */
final class UiKit {

    static final int BG = 0xFFF6F6F6, INK = 0xFF0E0E0E, MUTED = 0xFF6B6B6B, BLUE = 0xFF276EF1, GREEN = 0xFF05944F,
            RED = 0xFFE11900, ORANGE = 0xFFC86E00, PURPLE = 0xFF7356BF, TEAL = 0xFF0E8A8A;
    static final int OUTLINE = 0xFFCFCFCF;                  // card and box borders: clear but quiet
    static final int LINE = 0xFFE8E8E8, SOFT = 0xFFEEEEEE, DISABLED = 0xFFE2E2E2, DISABLED_TEXT = 0xFFA6A6A6;
    static final int[] HEADER = {0xFF000000, 0xFF1F1F1F};
    /** The type scale, in sp: the six working sizes, then the display size. */
    static final float[] TYPE = {12, 14, 16, 18, 20, 24, 32};

    final Activity a;
    final float density;

    UiKit(Activity a) {
        this.a = a;
        density = a.getResources().getDisplayMetrics().density;
        a.getWindow().setStatusBarColor(HEADER[0]);
        a.getWindow().setNavigationBarColor(BG);
        int flags = a.getWindow().getDecorView().getSystemUiVisibility();
        a.getWindow().getDecorView().setSystemUiVisibility(flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
    }

    int dp(float v) { return Math.round(v * density); }

    /** The page: a scroll view with a vertical column inside; returns the column. */
    LinearLayout page(ScrollView[] out) {
        ScrollView s = new ScrollView(a);
        s.setBackgroundColor(BG);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        s.setClipToPadding(false);
        s.setOverScrollMode(View.OVER_SCROLL_NEVER);
        s.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(28));
        s.addView(col);
        out[0] = s;
        return col;
    }

    /** Dark gradient header with a title, a subtitle and an optional right-hand badge. */
    LinearLayout header(LinearLayout page, String title, String subtitle) {
        LinearLayout h = new LinearLayout(a);
        h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(dp(20), dp(16), dp(20), dp(20));
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, HEADER);
        g.setCornerRadii(new float[]{0, 0, 0, 0, dp(24), dp(24), dp(24), dp(24)});
        h.setBackground(g);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        h.addView(row);
        TextView back = text(26, 0xFFFFFFFF, false);
        back.setText("‹");
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back to home");
        back.setBackground(shape(0x18FFFFFF, 12));
        back.setOnClickListener(v -> a.finish());
        feedback(back);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(44), dp(44));      // 44: a comfortable thumb target
        blp.setMarginEnd(dp(12));
        row.addView(back, blp);
        TextView t = text(24, 0xFFFFFFFF, true);
        t.setText(title);
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (subtitle != null) {
            TextView s = text(12, 0xFFBDCDDF, false);
            s.setText(subtitle);
            s.setPadding(0, dp(12), 0, 0);
            h.addView(s);
        }
        page.addView(h, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    /** A small rounded label (e.g. "● LIVE") for the header row. */
    TextView badge(LinearLayout headerRow, String s, int color) {
        TextView b = text(10, 0xFFFFFFFF, true);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setMaxLines(2);
        b.setPadding(dp(12), dp(4), dp(12), dp(4));
        b.setMinHeight(dp(28));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(100));
        g.setColor(color);
        b.setBackground(g);
        headerRow.addView(b);
        return b;
    }

    /** A white rounded card with a soft shadow; returns its inner column. */
    LinearLayout card(LinearLayout page, String title) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(0xFFFFFFFF);
        g.setStroke(dp(1), OUTLINE);
        c.setBackground(g);
        softShadow(c, 2);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(12), dp(16), 0);
        page.addView(c, lp);
        if (title != null) {
            TextView t = text(16, INK, true);
            t.setText(title);
            t.setPadding(0, 0, 0, dp(12));
            c.addView(t);
        }
        return c;
    }

    /** An outlined box inside a card, one per graph or group; returns its inner column. */
    LinearLayout box(LinearLayout parent, String title) {
        LinearLayout b = new LinearLayout(a);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(12));
        g.setColor(0xFFFFFFFF);
        g.setStroke(dp(1), OUTLINE);
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        parent.addView(b, lp);
        if (title != null) {
            TextView t = text(14, INK, true);
            t.setText(title);
            t.setPadding(0, 0, 0, dp(8));
            b.addView(t);
        }
        return b;
    }

    TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        float size = size(sp);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (size >= 24) {                                     // display text: a little tighter, lines at ~115%
            t.setLetterSpacing(-0.025f);
            t.setLineSpacing(0, 1.15f);
        } else {
            t.setLineSpacing(dp(4), 1);
        }
        if (android.os.Build.VERSION.SDK_INT >= 26) t.setFontFeatureSettings("tnum");
        return t;
    }

    /** The nearest size on the type scale (TYPE). */
    static float size(float sp) {
        float best = TYPE[0];
        for (float s : TYPE) if (Math.abs(s - sp) < Math.abs(best - sp) || (Math.abs(s - sp) == Math.abs(best - sp) && s > best)) best = s;
        return best;
    }

    /** Low, wide shadows: elevation for depth, with a light shadow colour so it reads as soft. */
    void softShadow(View v, int elevationDp) {
        v.setElevation(dp(elevationDp));
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            v.setOutlineAmbientShadowColor(0x33000000);
            v.setOutlineSpotShadowColor(elevationDp >= 8 ? 0x55000000 : 0x26000000);
        }
    }

    LinearLayout row(LinearLayout parent, int topDp) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topDp);
        parent.addView(r, lp);
        return r;
    }

    /** A big number with a small label under it, sharing a row equally. */
    TextView stat(LinearLayout row, String label, int color) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setPadding(dp(4), dp(12), dp(4), dp(12));
        c.setBackground(shape(SOFT, 12));
        TextView v = text(24, color, true);
        v.setText("–");
        v.setGravity(Gravity.CENTER);
        c.addView(v);
        TextView l = text(12, MUTED, false);
        l.setText(label);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(4), 0, 0);
        c.addView(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(8));
        row.addView(c, lp);
        return v;
    }

    /** A pill button; on = filled black. */
    TextView pill(LinearLayout row, String s, View.OnClickListener l) {
        TextView b = text(14, INK, true);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(8), dp(16), dp(8));
        b.setMinHeight(dp(48));
        b.setMaxLines(2);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(100));
        g.setColor(SOFT);
        b.setBackground(g);
        b.setOnClickListener(l);
        feedback(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(8));
        row.addView(b, lp);
        return b;
    }

    /** Selected pills are black whatever colour the page names; colour is kept for meaning (badges, charts). */
    static void pillOn(TextView b, boolean on, int color) {
        ((GradientDrawable) b.getBackground()).setColor(on ? INK : SOFT);
        b.setTextColor(on ? 0xFFFFFFFF : INK);
        b.setSelected(on);
    }

    /** One option of a segmented control: the selected one is a white pill lifted off the grey track. */
    void segmentOn(TextView b, boolean on) {
        ((GradientDrawable) b.getBackground()).setColor(on ? 0xFFFFFFFF : 0x00FFFFFF);
        b.setTextColor(on ? INK : MUTED);
        b.setElevation(on ? dp(1) : 0);
        b.setSelected(on);
    }

    /**
     * The big call-to-action button: black (red stays red, for stopping). Five states: default, pressed (shrinks),
     * disabled (grey, via setEnabled) and loading (busy()).
     */
    TextView action(LinearLayout parent, String s, int color, View.OnClickListener l) {
        TextView b = text(18, 0xFFFFFFFF, true);
        b.setText(s);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(32), dp(16), dp(32), dp(16));
        int fill = color == RED ? RED : INK;
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(100));
        g.setColor(new ColorStateList(states, new int[]{DISABLED, fill}));
        b.setTextColor(new ColorStateList(states, new int[]{DISABLED_TEXT, 0xFFFFFFFF}));
        b.setBackground(g);
        softShadow(b, 3);
        b.setOnClickListener(l);
        feedback(b);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        parent.addView(b, lp);
        return b;
    }

    /** Asked before the model changes; false keeps the old one (e.g. while a run is going). */
    interface ModelChange { boolean change(int model, int side); }

    /**
     * The model picker (ModelChoice, saved for the whole app) and the camera input under it:
     *   2 cameras      the double-view models read the front and rear photo together
     *   Front / Rear   Single view reads that one photo
     *   Both           Single view reads each photo on its own and averages the two answers
     * Picking a camera input moves to the model that can use it.
     */
    void modelSwitch(LinearLayout parent, ModelChange l) { modelSwitch(parent, l, false); }

    void modelSwitch(LinearLayout parent, ModelChange l, boolean frontOnly) {
        TextView[] m = new TextView[ModelChoice.NAMES.length];
        // camera choices only matter for Single view: the other models always read front + rear together
        String[] inputs = frontOnly ? new String[]{"Front"} : new String[]{"Front", "Rear", "Both"};
        TextView[] in = new TextView[inputs.length];
        LinearLayout r1 = row(parent, 0), r2 = row(parent, 8);
        TextView sideLabel = text(12, MUTED, true);
        sideLabel.setText("Camera input");
        sideLabel.setPadding(0, dp(16), 0, 0);
        parent.addView(sideLabel);
        LinearLayout r3 = row(parent, 8);
        r3.setPadding(dp(4), dp(4), dp(4), dp(4));
        r3.setBackground(shape(SOFT, 100));
        TextView note = text(12, MUTED, false);
        note.setPadding(0, dp(8), 0, 0);
        parent.addView(note);
        Runnable show = () -> {
            int model = ModelChoice.model(a), side = ModelChoice.side(a);
            boolean single = model == ModelChoice.SINGLE;
            for (int k = 0; k < m.length; k++) pillOn(m[k], k == model, BLUE);
            for (int k = 0; k < in.length; k++) segmentOn(in[k], k == side);
            int vis = single ? View.VISIBLE : View.GONE;
            sideLabel.setVisibility(vis);
            r3.setVisibility(vis);
            note.setVisibility(vis);
            note.setText(side == ModelChoice.BOTH ? "Front and rear read one by one, answers averaged"
                    : ModelChoice.SIDES[side] + " camera only");
        };
        for (int k = 0; k < m.length; k++) {
            final int model = k;
            m[k] = pill(k < 2 ? r1 : r2, ModelChoice.NAMES[k], v -> {
                if (model == ModelChoice.model(a) || !l.change(model, ModelChoice.side(a))) return;
                ModelChoice.set(a, model, frontOnly ? ModelChoice.FRONT : ModelChoice.side(a));
                show.run();
            });
            m[k].setTextSize(12);                                   // five names share two rows: the small size keeps words whole
            m[k].setPadding(dp(4), dp(8), dp(4), dp(8));
        }
        for (int k = 0; k < in.length; k++) {
            final int choice = k;
            in[k] = pill(r3, inputs[k], v -> {
                if (ModelChoice.model(a) != ModelChoice.SINGLE || choice == ModelChoice.side(a)
                        || !l.change(ModelChoice.SINGLE, choice)) return;
                ModelChoice.set(a, ModelChoice.SINGLE, choice);
                show.run();
            });
            in[k].setMinHeight(dp(40));
            in[k].setTextSize(12);
            in[k].setMaxLines(1);
            in[k].setPadding(dp(4), dp(4), dp(4), dp(4));
            ((LinearLayout.LayoutParams) in[k].getLayoutParams()).setMarginStart(k == 0 ? 0 : dp(4));
        }
        show.run();
    }

    /** Loading state: a spinner in front of the label, and no taps until it is done. */
    void busy(TextView b, boolean on) {
        Drawable spin = null;
        if (on) {
            spin = new Spinner(b.getCurrentTextColor(), dp(2));
            int size = Math.round(b.getTextSize());
            spin.setBounds(0, 0, size, size);
        }
        b.setCompoundDrawablesRelative(spin, null, null, null);
        b.setCompoundDrawablePadding(dp(8));
        b.setClickable(!on);
    }

    /** A turning arc, drawn and re-drawn by itself while it is on screen. */
    static final class Spinner extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        Spinner(int color, float width) { p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(width); p.setStrokeCap(Paint.Cap.ROUND); }
        @Override public void draw(Canvas c) {
            float inset = p.getStrokeWidth();
            r.set(getBounds().left + inset, getBounds().top + inset, getBounds().right - inset, getBounds().bottom - inset);
            float turn = (android.os.SystemClock.uptimeMillis() % 900) / 900f * 360;
            c.drawArc(r, turn, 270, false, p);
            invalidateSelf();
        }
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * A dark gradient over the lower part of footage, under any text placed on it: the picture stays bright at the
     * top and the text stays readable at the bottom. Add it after the video and before the labels.
     */
    View scrim(FrameLayout box) {
        View v = new View(a);
        v.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xB3000000, 0x00000000}));
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.BOTTOM));
        v.post(() -> { ViewGroup.LayoutParams lp = v.getLayoutParams(); lp.height = box.getHeight() / 2; v.setLayoutParams(lp); });
        return v;
    }

    static void tint(TextView b, int color) { ((GradientDrawable) b.getBackground()).setColor(color); }

    GradientDrawable shape(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    /** Touch feedback: a ripple, and the control shrinks a little while pressed. */
    void feedback(View v) {
        v.setForeground(new RippleDrawable(ColorStateList.valueOf(0x1A000000), null, shape(0xFFFFFFFF, 12)));
        StateListAnimator s = new StateListAnimator();
        s.addState(new int[]{android.R.attr.state_pressed}, press(v, 0.97f, 90));
        s.addState(new int[]{}, press(v, 1f, 160));
        v.setStateListAnimator(s);
    }

    private static ObjectAnimator press(View v, float scale, long ms) {
        ObjectAnimator o = ObjectAnimator.ofPropertyValuesHolder(v, PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, scale));
        o.setDuration(ms);
        return o;
    }

    /** The caller adds the panels; this adds a compact switch above them. */
    void tabs(LinearLayout parent, String[] labels, View[] panels) {
        if (labels.length != panels.length || panels.length == 0) throw new IllegalArgumentException("Tab panels");
        LinearLayout nav = row(parent, 0);
        nav.setPadding(dp(4), dp(4), dp(4), dp(4));
        nav.setBackground(shape(SOFT, 100));
        TextView[] buttons = new TextView[labels.length];
        for (int k = 0; k < labels.length; k++) {
            final int index = k;
            buttons[k] = pill(nav, labels[k], v -> {
                for (int j = 0; j < panels.length; j++) {
                    panels[j].setVisibility(j == index ? View.VISIBLE : View.GONE);
                    segmentOn(buttons[j], j == index);
                }
            });
            buttons[k].setMinHeight(dp(40));
            buttons[k].setPadding(dp(4), dp(4), dp(4), dp(4));      // segments share the track: labels need the width
            buttons[k].setMaxLines(1);
            buttons[k].setEllipsize(TextUtils.TruncateAt.END);
            ((LinearLayout.LayoutParams) buttons[k].getLayoutParams()).setMarginStart(k == 0 ? 0 : dp(4));
            for (int j = 0; j < panels.length; j++) panels[j].setVisibility(j == 0 ? View.VISIBLE : View.GONE);
            segmentOn(buttons[k], k == 0);
        }
    }

    /** Secondary controls stay close by without competing with the footage. */
    LinearLayout disclosure(LinearLayout parent, String title) {
        LinearLayout nav = row(parent, 0);
        nav.setMinimumHeight(dp(48));
        TextView label = text(14, INK, true);
        label.setText(title);
        nav.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView arrow = text(20, INK, false);
        arrow.setText("＋");
        arrow.setPadding(dp(10), 0, dp(4), 0);
        nav.addView(arrow);
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(10), 0, dp(2));
        body.setVisibility(View.GONE);
        parent.addView(body, new LinearLayout.LayoutParams(-1, -2));
        nav.setOnClickListener(v -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            arrow.setText(open ? "−" : "＋");
            nav.setContentDescription(title + (open ? ", expanded" : ", collapsed"));
        });
        feedback(nav);
        return body;
    }

    void add(ViewGroup parent, View v, int heightDp, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, heightDp < 0 ? -2 : dp(heightDp));
        lp.topMargin = dp(topDp);
        parent.addView(v, lp);
    }

    /** "Home" link at the bottom of a page. */
    void home(LinearLayout page) {
        TextView h = text(16, INK, true);
        h.setText("‹  Home");
        h.setGravity(Gravity.CENTER);
        h.setPadding(0, dp(20), 0, dp(8));
        h.setOnClickListener(v -> a.finish());
        page.addView(h, new LinearLayout.LayoutParams(-1, -2));
    }
}
