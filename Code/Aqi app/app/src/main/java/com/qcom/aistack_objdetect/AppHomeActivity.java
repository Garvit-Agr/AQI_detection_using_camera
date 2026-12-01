package com.qcom.aistack_objdetect;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import java.io.InputStream;

/**
 * The front page: what the project is for (Hyderabad mapped by its buses, as a picture), and the whole system as a
 * tree you can open at any level: the server at the root (Fleet demo), one bus (Drive), and the model inside it
 * (Benchmark). Live camera sits in the ⋮ menu.
 */
public class AppHomeActivity extends AppCompatActivity {
    private UiKit ui;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        ui = new UiKit(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.BG);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(32));
        scroll.addView(page);

        // the ⋮ menu (it sits on the map, top right)
        TextView more = ui.text(26, UiKit.INK, true);
        more.setText("⋮");
        more.setGravity(Gravity.CENTER);
        more.setContentDescription("More: Live camera");
        more.setBackground(ui.shape(0xE6FFFFFF, 100));
        more.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);
            menu.getMenu().add("Live camera");
            menu.setOnMenuItemClickListener(i -> { startActivity(new Intent(this, LiveCameraActivity.class)); return true; });
            menu.show();
        });
        ui.feedback(more);

        // the picture first: Hyderabad if every bus read the air on its route
        FrameLayout hero = new FrameLayout(this);
        hero.setBackground(ui.shape(UiKit.INK, 20));
        hero.setClipToOutline(true);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setImageBitmap(asset("hyd_vision.jpg"));
        img.setContentDescription("Illustration: Hyderabad's main roads coloured by air quality, read by many buses");
        hero.addView(img, new FrameLayout.LayoutParams(-1, -1));
        // the words sit on the map itself: white, see-through, with a soft shadow so they stay readable
        TextView cap = ui.text(22, 0xD9FFFFFF, true);
        cap.setText("Hyderabad AQI,\nmapped by public vehicles");
        cap.setShadowLayer(ui.dp(6), 0, ui.dp(1), 0xB3000000);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        clp.setMargins(ui.dp(16), 0, ui.dp(16), ui.dp(14));
        hero.addView(cap, clp);
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(ui.dp(44), ui.dp(44), Gravity.TOP | Gravity.END);
        mlp.setMargins(0, ui.dp(12), ui.dp(12), 0);
        hero.addView(more, mlp);
        int w = getResources().getDisplayMetrics().widthPixels - ui.dp(40);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, Math.round(w * 0.82f));   // a little shorter than square
        page.addView(hero, hlp);

        // the system as a tree
        LinearLayout treeCard = new LinearLayout(this);
        treeCard.setBackground(ui.shape(0xFFFFFFFF, 20));
        ui.softShadow(treeCard, 2);
        treeCard.addView(new Tree(), new LinearLayout.LayoutParams(-1, ui.dp(440)));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = ui.dp(20);
        page.addView(treeCard, tlp);

        setContentView(scroll);
    }

    private Bitmap asset(String name) {
        try (InputStream in = getAssets().open(name)) { return BitmapFactory.decodeStream(in); }
        catch (Exception e) { return null; }
    }

    /**
     * Server at the root (opens the Fleet demo), a row of bus nodes under it with readings flowing up, and from the
     * highlighted bus (opens Drive) an arrow into a small machine, "Model Testing" (opens Benchmark).
     */
    private class Tree extends View {
        private static final int BUSES = 7, PICKED = 3;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
                text = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF server = new RectF(), machine = new RectF(), r = new RectF();
        private final float d = getResources().getDisplayMetrics().density;
        private final float[] bx = new float[BUSES];
        private float by;

        Tree() {
            super(AppHomeActivity.this);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeCap(Paint.Cap.ROUND);
            line.setStrokeJoin(Paint.Join.ROUND);
            text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            text.setTextAlign(Paint.Align.CENTER);
            small.setTextAlign(Paint.Align.CENTER);
            setContentDescription("The server (opens the Fleet demo), the buses, bus 4 (opens Drive), "
                    + "and Model Testing (opens Benchmark)");
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), cx = w / 2;
            long now = SystemClock.uptimeMillis();
            float t = (now % 2400) / 2400f;

            server.set(cx - 70 * d, 28 * d, cx + 70 * d, 84 * d);
            by = 186 * d;
            float left = 36 * d, right = w - 36 * d, barY = 128 * d;
            for (int i = 0; i < BUSES; i++) bx[i] = left + (right - left) * i / (BUSES - 1);
            float mx = bx[PICKED], mTop = 290 * d;
            machine.set(cx - 130 * d, mTop, cx + 130 * d, mTop + 112 * d);

            // branches, with readings flowing up to the server as dots
            line.setColor(0xFFCED4DE);
            line.setStrokeWidth(3 * d);
            c.drawLine(cx, server.bottom, cx, barY, line);
            c.drawLine(bx[0], barY, bx[BUSES - 1], barY, line);
            for (int i = 0; i < BUSES; i++) c.drawLine(bx[i], barY, bx[i], by - 20 * d, line);
            fill.setColor(UiKit.TEAL);
            for (int i = 0; i < BUSES; i++) {
                float seg1 = by - 20 * d - barY, seg2 = Math.abs(bx[i] - cx), seg3 = barY - server.bottom;
                float s = ((t + i * 0.37f) % 1f) * (seg1 + seg2 + seg3), x, y;
                if (s < seg1) { x = bx[i]; y = by - 20 * d - s; }
                else if (s < seg1 + seg2) { x = bx[i] + Math.signum(cx - bx[i]) * (s - seg1); y = barY; }
                else { x = cx; y = barY - (s - seg1 - seg2); }
                c.drawCircle(x, y, 3.5f * d, fill);
            }

            // from the machine up to the Drive mode label: a thick arrow
            line.setColor(UiKit.INK);
            line.setStrokeWidth(4 * d);
            float tipY = by + 66 * d;
            c.drawLine(mx, mTop - 4 * d, mx, tipY, line);
            Path head = new Path();
            head.moveTo(mx - 9 * d, tipY + 11 * d);
            head.lineTo(mx, tipY - 1 * d);
            head.lineTo(mx + 9 * d, tipY + 11 * d);
            c.drawPath(head, line);

            // server
            fill.setColor(UiKit.INK);
            c.drawRoundRect(server, 18 * d, 18 * d, fill);
            text.setColor(0xFFFFFFFF);
            text.setTextSize(18 * d);
            c.drawText("Server", server.centerX(), server.centerY() + 6 * d, text);

            // buses
            for (int i = 0; i < BUSES; i++) {
                boolean picked = i == PICKED;
                float rad = (picked ? 24 : 17) * d;
                if (picked) {                                        // a soft pulse says this one opens
                    fill.setColor((Math.round(0x55 * (1 - t)) << 24) | (UiKit.TEAL & 0xFFFFFF));
                    c.drawCircle(bx[i], by, rad + 14 * d * t, fill);
                }
                fill.setColor(picked ? UiKit.TEAL : 0xFFE8F6F8);
                c.drawCircle(bx[i], by, rad, fill);
                if (!picked) { line.setColor(UiKit.TEAL); line.setStrokeWidth(1.5f * d); c.drawCircle(bx[i], by, rad, line); }
                text.setColor(picked ? 0xFFFFFFFF : UiKit.TEAL);
                text.setTextSize((picked ? 15 : 12) * d);
                c.drawText(i == BUSES - 1 ? "…" : String.valueOf(i + 1), bx[i], by + 5 * d, text);
            }
            // "Drive mode" as a small teal pill, so it reads as the thing the arrow points to (and opens)
            text.setTextSize(12 * d);
            float pw = text.measureText("Drive mode") + 24 * d;
            r.set(mx - pw / 2, by + 32 * d, mx + pw / 2, by + 56 * d);
            fill.setColor(UiKit.TEAL);
            c.drawRoundRect(r, 12 * d, 12 * d, fill);
            text.setColor(0xFFFFFFFF);
            c.drawText("Drive mode", mx, r.centerY() + 4.5f * d, text);

            drawMachine(c, cx, mTop, now);
            postInvalidateDelayed(33);
        }

        /** The model as a plain device: a dark unit with its name, a status light and a thin bar of work going by. */
        private void drawMachine(Canvas c, float cx, float mTop, long now) {
            fill.setColor(0xFF20242E);
            c.drawRoundRect(machine, 16 * d, 16 * d, fill);
            line.setColor(0xFF3A404E);
            line.setStrokeWidth(1.5f * d);
            r.set(machine.left + 8 * d, machine.top + 8 * d, machine.right - 8 * d, machine.bottom - 8 * d);
            c.drawRoundRect(r, 10 * d, 10 * d, line);
            // the input slot the arrow meets
            fill.setColor(0xFF3A404E);
            c.drawRoundRect(cx - 26 * d, machine.top - 3 * d, cx + 26 * d, machine.top + 3 * d, 3 * d, 3 * d, fill);
            // name
            text.setColor(0xFFFFFFFF);
            text.setTextSize(18 * d);
            c.drawText("Model Testing", cx, machine.top + 48 * d, text);
            small.setColor(0x99FFFFFF);
            small.setTextSize(11 * d);
            c.drawText("Transformer + ML  ·  NPU", cx, machine.top + 66 * d, small);
            // a status light breathing slowly
            float breath = 0.5f + 0.5f * (float) Math.sin(now / 600.0);
            fill.setColor((Math.round(0x80 + 0x7F * breath) << 24) | (UiKit.GREEN & 0xFFFFFF));
            c.drawCircle(machine.right - 24 * d, machine.top + 24 * d, 4 * d, fill);
            // a thin track with a short segment moving along it
            float tl = cx - 70 * d, tr = cx + 70 * d, ty = machine.top + 86 * d;
            line.setColor(0xFF3A404E);
            line.setStrokeWidth(3 * d);
            c.drawLine(tl, ty, tr, ty, line);
            float p = (now % 2200) / 2200f, seg = 30 * d, x0 = tl + (tr - tl - seg) * p;
            line.setColor(UiKit.PURPLE);
            c.drawLine(x0, ty, x0 + seg, ty, line);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (e.getAction() != MotionEvent.ACTION_UP) return super.onTouchEvent(e);
            float x = e.getX(), y = e.getY(), pad = 12 * d;
            Class<?> page = null;
            if (x > server.left - pad && x < server.right + pad && y > server.top - pad && y < server.bottom + pad) page = DemoActivity.class;
            else if (Math.hypot(x - bx[PICKED], y - by) < 36 * d) page = OurDriveActivity.class;
            else if (x > machine.left && x < machine.right && y > machine.top - 20 * d && y < machine.bottom + 12 * d) page = BenchmarkActivity.class;
            if (page != null) { performClick(); startActivity(new Intent(AppHomeActivity.this, page)); }
            return true;
        }

        @Override public boolean performClick() { super.performClick(); return true; }
    }
}
