package com.qcom.aistack_objdetect;

import android.content.Context;

/**
 * Which model reads the photos, saved for the whole app. The double-view models always read the front and rear
 * photo together ("2 cameras"); Single view reads the front, the rear, or both one after the other and averages them (SIDES).
 */
public final class ModelChoice {
    public static final String[] NAMES = {"Transformer + ML", "Single view (Transformer+ML)", "Transformer", "ResNet-50", "MobileNetV3"};
    public static final String[] LIBS = {QNNHelper.TRANSFORMER_ML, QNNHelper.TRANSFORMER_SINGLE, "libqnn_transformer.so",
            "libqnn_resnet.so", "libqnn_mobilenet.so"};
    public static final int TRANSFORMER_ML = 0, SINGLE = 1;
    public static final int FRONT = 0, REAR = 1, BOTH = 2;
    public static final String[] SIDES = {"Front", "Rear", "Both"};
    /** Network share of the blend for the single-view network on the front / rear / both photos (the rest: the weather trees). */
    static final double[] SINGLE_ALPHA = {0.20, 0.45, 0.50};

    private ModelChoice() { }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("aqi_model", Context.MODE_PRIVATE);
    }

    /** The app uses Transformer + ML everywhere (no other model is offered any more). */
    public static int model(Context c) { return TRANSFORMER_ML; }
    public static int side(Context c) { return FRONT; }
    static int clampSide(int side) { return side == REAR || side == BOTH ? side : FRONT; }
    public static void set(Context c, int model, int side) { }

    public static String lib(Context c) { return LIBS[model(c)]; }

    /** "Single view (Transformer+ML) · front" or the model's name. */
    public static String label(int model, int side) { return model == SINGLE ? NAMES[SINGLE] + " · " + SIDES[side].toLowerCase() : NAMES[model]; }

    /** A short tag for file names. */
    public static String tag(int model, int side) {
        return new String[]{"transformer_ml", "single", "transformer", "resnet", "mobilenet"}[model] + (model == SINGLE ? "_" + SIDES[side].toLowerCase() : "");
    }
}
