//============================================================================
// Copyright (c) 2024 Qualcomm Innovation Center, Inc. All rights reserved.
// SPDX-License-Identifier: BSD-3-Clause-Clear
//============================================================================

package com.qcom.aistack_objdetect;

import android.app.Application;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.util.Log;
import org.opencv.android.Utils;
import org.opencv.core.Mat;
import java.util.ArrayList;

public class QNNHelper {
    private final Application mApplication;
    private AssetManager assetManager;

    private float infer_time=0;

    // Constructor
    public QNNHelper(Application application) {
        mApplication = application;
    }
    public float getInfer_time()
    {return infer_time;}

    //Native functions
    public native String queryRuntimes(String backend);
    public native String initQNN(AssetManager assetManager, String backend, String model_name,String nativeDirPath,String perf_profile); // added perfromance profile
    public native int inferQNN(long inputmataddress, int width,int height, float[][]boxcoords, String[] classname);
    // slot: MAIN = the model on the chosen processor, SECOND = a second copy of the same model on another processor
    public static final int MAIN = 0, SECOND = 1;
    public native float[] inferAQI(int slot, long frontMatAddr, long rearMatAddr, float[] weatherData);
    public native float[] inferAQIFull(int slot, long frontMatAddr, long rearMatAddr, float[] weatherData);
    /** Total time (ns) this instance has spent running the model on its processor, excluding image preparation. */
    public native long execNs(int slot);
    public native boolean initQNNSecondary(String backend, String modelName);
    public native void deinitQNNSecondary();
    /** Changes the NPU power profile ("burst", "power_saver") with the model still loaded. */
    public native boolean setPerfProfile(String profile);
    /** QNN profiling for the next model load: 0 off, 1 basic, 2 detailed (every op's NPU cycles). Clears the profile. */
    public static native void setProfilingLevel(int level);
    /** The profile collected since setProfilingLevel, as CSV: event, unit, executions, average. */
    public static native String profileReport();
    private boolean mSecondLoaded = false;

    /** Transformer + ML: AQIFormer on the selected backend (NPU/GPU/CPU) + tree meta-classifier on the CPU. */
    public static final String TRANSFORMER_ML = "libqnn_transformer_ml.so";
    /** The same network in FP16, for the GPU (the GPU back-end does not run the INT8 version). Same accuracy:
     *  71.2% vs 71.8% INT8 on the NPU on the test set, 99% the same answers as FP32 (QIDK_Platform/README.md). */
    public static final String TRANSFORMER_ML_FP16 = "libqnn_transformer_ml_fp16.so";

    /** The single-view network (one photo + weather): INT8 on the NPU, FP16 on the GPU, FP32 on the CPU; see ModelChoice. */
    public static final String TRANSFORMER_SINGLE = "libqnn_transformer_single.so";

    /** The model library to load for a model on a back-end: Transformer + ML is INT8 on the NPU, FP16 elsewhere. */
    public static String libraryFor(String model, String backend) {
        if (TRANSFORMER_SINGLE.equals(model) && !backend.contains("Htp"))
            return backend.contains("Gpu") ? "libqnn_transformer_single_fp16.so" : "libqnn_transformer_single_fp32.so";
        return TRANSFORMER_ML.equals(model) && !backend.contains("Htp") ? TRANSFORMER_ML_FP16 : model;
    }
    private String mCurrentModel = "";
    private AqiPostProcessor mPost, mPostWeather;
    private int mSide = ModelChoice.FRONT;

    /** Single view: which photo it reads (ModelChoice.FRONT / REAR / BOTH). */
    public int side() { return mSide; }

    /** Front, rear or both for the single-view network, without reloading it. */
    public void setSide(int side) { mSide = ModelChoice.clampSide(side); }

    private boolean single() { return TRANSFORMER_SINGLE.equals(mCurrentModel); }
    public native int deinitQNN();


    /**
     * This method loads ML models on selected runtime
     */
    public boolean loadingMODELS(String runtime_var, String dlc_name, String perf_profile) {
        if (TRANSFORMER_SINGLE.equals(dlc_name)) setSide(ModelChoice.side(mApplication));
        if (TRANSFORMER_SINGLE.equals(dlc_name) && mPostWeather == null) {
            try {
                mPostWeather = new AqiPostProcessor(mApplication.getAssets().open("postprocess.json"),
                                                    mApplication.getAssets().open("trees_weather.bin"));
            } catch (Exception e) {
                Log.e("QNNHelper", "Failed to load trees_weather.bin", e);
                return false;
            }
        }
        mCurrentModel = dlc_name;
        if (TRANSFORMER_ML.equals(dlc_name) && mPost == null) {
            try {
                mPost = new AqiPostProcessor(mApplication.getAssets().open("postprocess.json"),
                                             mApplication.getAssets().open("trees.bin"));
                Log.i("QNNHelper", "AqiPostProcessor loaded");
            } catch (Exception e) {
                Log.e("QNNHelper", "Failed to load postprocess.json / trees.bin", e);
                return false;
            }
        }
        assetManager = mApplication.getAssets();
        String nativeDirPath = mApplication.getApplicationInfo().nativeLibraryDir;
        try {
            String adspPaths = nativeDirPath + ";/data/local/tmp/dsp_libs;/data/local/tmp/mv_dlc;/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp;/system/vendor/lib/rfsa/adsp;/dsp";
            android.system.Os.setenv("ADSP_LIBRARY_PATH", adspPaths, true);
            Log.i("QNN", "Configured ADSP_LIBRARY_PATH: " + adspPaths);
        } catch (Exception e) {
            Log.e("QNN", "Failed to set ADSP_LIBRARY_PATH via Os.setenv", e);
        }

        String res_query = queryRuntimes(nativeDirPath);
        System.out.println(res_query);

        String init_str = initQNN(assetManager, runtime_var, libraryFor(dlc_name, runtime_var), nativeDirPath, perf_profile);
        System.out.println("RESULT:" + init_str);

        int success_count = init_str.split("success", -1).length - 1;

        if (success_count >= 1) {
            System.out.println("Model built successfully");
            return true;
        }

        return false;
    }


    /*
        This method makes inference on bitmap.
    */
    public int qnnInference(Bitmap modelInputBitmap, int fps, ArrayList<RectangleBox> BBlist) {

        int result=0;

        try{

            Mat inputMat = new Mat();
            Utils.bitmapToMat(modelInputBitmap, inputMat);

            float[][] boxCoords = new float[100][5];  //Stores box coords for all person, MAXLIMIT is 100, last coords i.e. boxCoords[k][4] stores confidence value <-- IMP
            String[] boxnames = new String[100];

            System.out.println("Before inferQNN call ");
            int numhuman = inferQNN(inputMat.getNativeObjAddr(), modelInputBitmap.getWidth(), modelInputBitmap.getHeight(), boxCoords,boxnames);
            System.out.println("After inferQNN call ");
//            Log.i("QNNHelper", "numhuman: " + numhuman);
            System.out.println("numhuman: " + numhuman);

            if (numhuman == -1)
            {
                Log.e("QNNHelper", "Error loading model properly. Return error..");
                return -1;
            }

            for(int k=0;k<numhuman;k++) {
                System.out.println("Entered the BB loop");
                RectangleBox tempbox = new RectangleBox();

                tempbox.top = boxCoords[k][0];
                tempbox.bottom = boxCoords[k][1];
                tempbox.left = boxCoords[k][2];
                tempbox.right = boxCoords[k][3];
                tempbox.fps = fps;
                tempbox.processing_time = String.valueOf(boxCoords[k][4]);
                tempbox.label = boxnames[k];

                BBlist.add(tempbox);
            }

        }catch (Exception e) {
                e.printStackTrace();
        }

        return result;
    }

    private boolean mTta = false;

    /** Turn test-time augmentation on/off (see TestTimeAugmentation). */
    public void setTta(boolean on) { mTta = on; }

    /**
     * Same as below, but takes the images as Mats so it can make the 4 TTA views when TTA is on.
     * With TTA the model runs once per view and the class probabilities are averaged.
     */
    public float[] inferAQIAuto(Mat front, Mat rear, float[] weatherData) {
        return inferAQIAuto(MAIN, front, rear, weatherData);
    }

    /** Same, on a chosen instance (MAIN or SECOND). Safe to call from two threads at once, one per slot. */
    public float[] inferAQIAuto(int slot, Mat front, Mat rear, float[] weatherData) {
        if (single()) return inferSingle(slot, front, rear, weatherData, null);
        // haze numbers for the trees: once per sample, from the original photos (not from each TTA view)
        double[] haze = TRANSFORMER_ML.equals(mCurrentModel) ? HazeFeatures.pair(front, rear) : null;
        if (!mTta) return inferAQIAuto(slot, front.getNativeObjAddr(), rear.getNativeObjAddr(), weatherData, haze);
        double[] sum = new double[6];
        int used = 0;
        for (int v = 0; v < TestTimeAugmentation.VIEWS; v++) {
            Mat f = TestTimeAugmentation.view(front, v);
            Mat r = TestTimeAugmentation.view(rear, v);
            float[] out = inferAQIAuto(slot, f.getNativeObjAddr(), r.getNativeObjAddr(), weatherData, haze);
            f.release(); r.release();
            if (out == null || out.length != 6) continue;
            double[] p = softmax(out);
            for (int c = 0; c < 6; c++) sum[c] += p[c];
            used++;
        }
        if (used == 0) return null;
        float[] logAvg = new float[6];      // log of the average, so the UI's softmax gives the average back
        for (int c = 0; c < 6; c++) logAvg[c] = (float) Math.log(Math.max(sum[c] / used, 1e-9));
        return logAvg;
    }

    /** Where the time of one reading goes (ns, summed over the TTA views). */
    public static class Timing {
        public long hazeNs;        // the 12 haze numbers for the trees (CPU)
        public long viewsNs;       // making the TTA views (CPU)
        public long prepareNs;     // resize to 224 × 224, normalise, copy in (CPU, native)
        public long npuNs;         // the NPU call itself
        public long treesNs;       // trees + blend (CPU)
        public int views;
    }

    /** The same answer as inferAQIAuto, with the time of each stage added to t. */
    public float[] inferAQITimed(int slot, Mat front, Mat rear, float[] weatherData, Timing t) {
        if (single()) return inferSingle(slot, front, rear, weatherData, t);
        long a = System.nanoTime();
        double[] haze = TRANSFORMER_ML.equals(mCurrentModel) ? HazeFeatures.pair(front, rear) : null;
        t.hazeNs += System.nanoTime() - a;
        int n = mTta ? TestTimeAugmentation.VIEWS : 1;
        double[] sum = new double[6];
        int used = 0;
        for (int v = 0; v < n; v++) {
            long b = System.nanoTime();
            Mat f = mTta ? TestTimeAugmentation.view(front, v) : front;
            Mat r = mTta ? TestTimeAugmentation.view(rear, v) : rear;
            t.viewsNs += System.nanoTime() - b;
            float[] out = timedOne(slot, f, r, weatherData, haze, t);
            if (mTta) { f.release(); r.release(); }
            t.views++;
            if (out == null || out.length != 6) continue;
            double[] p = softmax(out);
            for (int c = 0; c < 6; c++) sum[c] += p[c];
            used++;
        }
        if (used == 0) return null;
        float[] logAvg = new float[6];
        for (int c = 0; c < 6; c++) logAvg[c] = (float) Math.log(Math.max(sum[c] / used, 1e-9));
        return logAvg;
    }

    private float[] timedOne(int slot, Mat front, Mat rear, float[] weatherData, double[] haze, Timing t) {
        long e0 = execNs(slot), c0 = System.nanoTime();
        if (!TRANSFORMER_ML.equals(mCurrentModel)) {
            float[] out = inferAQI(slot, front.getNativeObjAddr(), rear.getNativeObjAddr(), weatherData);
            long npu = execNs(slot) - e0;
            t.npuNs += npu;
            t.prepareNs += System.nanoTime() - c0 - npu;
            return out;
        }
        if (mPost == null) return null;
        double temp = weatherData[0] * 5.61 + 30.99, hum = weatherData[1] * 13.62 + 38.61;
        String season = weatherData[2] < 0.5f ? "Summer" : (weatherData[2] < 1.5f ? "Winter" : "Monsoon");
        float[] w = mPost.weatherInput(temp, hum, season, weatherData[3] > 0.5f ? "Night" : "Day");
        float[] packed = inferAQIFull(slot, front.getNativeObjAddr(), rear.getNativeObjAddr(), w);
        long npu = execNs(slot) - e0;
        t.npuNs += npu;
        t.prepareNs += System.nanoTime() - c0 - npu;
        if (packed == null || packed.length != 267) return null;
        long d0 = System.nanoTime();
        double[] p = mPost.predictProba(java.util.Arrays.copyOfRange(packed, 0, 6), java.util.Arrays.copyOfRange(packed, 6, 9),
                java.util.Arrays.copyOfRange(packed, 9, 11), java.util.Arrays.copyOfRange(packed, 11, 267), w, haze);
        float[] out = new float[6];
        for (int i = 0; i < 6; i++) out[i] = (float) Math.log(Math.max(p[i], 1e-9));
        t.treesNs += System.nanoTime() - d0;
        return out;
    }

    /**
     * The single-view network on the chosen photo (front, rear, or both), once per TTA view; the probabilities are
     * averaged over the views (and photos) and blended with the weather trees.
     */
    private float[] inferSingle(int slot, Mat front, Mat rear, float[] weatherData, Timing t) {
        if (mPostWeather == null) return null;
        float[] w = singleWeather(weatherData);
        Mat[] photos = mSide == ModelChoice.BOTH ? new Mat[]{front, rear} : new Mat[]{mSide == ModelChoice.REAR ? rear : front};
        int views = mTta ? TestTimeAugmentation.VIEWS : 1;
        double[] net = new double[6];
        int photosUsed = 0;
        for (Mat photo : photos) {
            double[] sum = new double[6];
            int used = 0;
            for (int v = 0; v < views; v++) {
                long b = System.nanoTime();
                Mat m = mTta ? TestTimeAugmentation.view(photo, v) : photo;
                if (t != null) t.viewsNs += System.nanoTime() - b;
                long e0 = execNs(slot), c0 = System.nanoTime();
                float[] packed = inferAQIFull(slot, m.getNativeObjAddr(), 0, w);
                if (t != null) {
                    long npu = execNs(slot) - e0;
                    t.npuNs += npu;
                    t.prepareNs += System.nanoTime() - c0 - npu;
                    t.views++;
                }
                if (mTta) m.release();
                if (packed == null || packed.length != 267) continue;
                double[] p = softmax(java.util.Arrays.copyOfRange(packed, 0, 6));
                for (int c = 0; c < 6; c++) sum[c] += p[c];
                used++;
            }
            if (used == 0) continue;
            for (int c = 0; c < 6; c++) net[c] += sum[c] / used;
            photosUsed++;
        }
        if (photosUsed == 0) return null;
        long d0 = System.nanoTime();
        float[] out = singleBlend(net, photosUsed, w);
        if (t != null) t.treesNs += System.nanoTime() - d0;
        return out;
    }

    private float[] singleWeather(float[] weatherData) {
        double temp = weatherData[0] * 5.61 + 30.99, hum = weatherData[1] * 13.62 + 38.61;
        String season = weatherData[2] < 0.5f ? "Summer" : (weatherData[2] < 1.5f ? "Winter" : "Monsoon");
        return mPostWeather.weatherInput(temp, hum, season, weatherData[3] > 0.5f ? "Night" : "Day");
    }

    /** sum of n photos' probabilities -> their average, blended with the weather trees, as log probabilities. */
    private float[] singleBlend(double[] sum, int n, float[] w) {
        double[] net = new double[6];
        for (int c = 0; c < 6; c++) net[c] = sum[c] / n;
        double[] p = mPostWeather.blendNetwork(net, w, ModelChoice.SINGLE_ALPHA[mSide]);
        float[] out = new float[6];
        for (int i = 0; i < 6; i++) out[i] = (float) Math.log(Math.max(p[i], 1e-9));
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

    /**
     * Single entry point for the AQI models. For Transformer + ML it returns log(final probabilities) so that the
     * softmax the UI applies gives back exactly the blended (network + trees) probabilities.
     * weatherData uses the app's scaling: {(temp-30.99)/5.61, (hum-38.61)/13.62, season(0 Summer,1 Winter,2 Monsoon), day(0)/night(1)}.
     */
    public float[] inferAQIAuto(long frontMatAddr, long rearMatAddr, float[] weatherData) {
        return inferAQIAuto(MAIN, frontMatAddr, rearMatAddr, weatherData);
    }

    public float[] inferAQIAuto(int slot, long frontMatAddr, long rearMatAddr, float[] weatherData) {
        return inferAQIAuto(slot, frontMatAddr, rearMatAddr, weatherData, null);
    }

    private float[] inferAQIAuto(int slot, long frontMatAddr, long rearMatAddr, float[] weatherData, double[] haze) {
        if (single()) {                                                // no TTA here: these callers pass native images
            long[] photos = mSide == ModelChoice.BOTH ? new long[]{frontMatAddr, rearMatAddr}
                    : new long[]{mSide == ModelChoice.REAR ? rearMatAddr : frontMatAddr};
            float[] w = singleWeather(weatherData);
            double[] net = new double[6];
            int n = 0;
            for (long a : photos) {
                float[] packed = inferAQIFull(slot, a, 0, w);
                if (packed == null || packed.length != 267) continue;
                double[] p = softmax(java.util.Arrays.copyOfRange(packed, 0, 6));
                for (int c = 0; c < 6; c++) net[c] += p[c];
                n++;
            }
            return n == 0 ? null : singleBlend(net, n, w);
        }
        if (!TRANSFORMER_ML.equals(mCurrentModel)) return inferAQI(slot, frontMatAddr, rearMatAddr, weatherData);
        if (mPost == null) return null;
        double temp = weatherData[0] * 5.61 + 30.99;
        double hum = weatherData[1] * 13.62 + 38.61;
        String season = weatherData[2] < 0.5f ? "Summer" : (weatherData[2] < 1.5f ? "Winter" : "Monsoon");
        String dayNight = weatherData[3] > 0.5f ? "Night" : "Day";
        float[] w = mPost.weatherInput(temp, hum, season, dayNight);   // exact scaler the network/trees were trained with
        float[] packed = inferAQIFull(slot, frontMatAddr, rearMatAddr, w);
        if (packed == null || packed.length != 267) return null;
        float[] aqi = java.util.Arrays.copyOfRange(packed, 0, 6);
        float[] seasonLogits = java.util.Arrays.copyOfRange(packed, 6, 9);
        float[] timeLogits = java.util.Arrays.copyOfRange(packed, 9, 11);
        float[] token = java.util.Arrays.copyOfRange(packed, 11, 267);
        double[] p = mPost.predictProba(aqi, seasonLogits, timeLogits, token, w, haze);
        float[] out = new float[6];
        for (int i = 0; i < 6; i++) out[i] = (float) Math.log(Math.max(p[i], 1e-9));
        return out;
    }

    /** Loads a second copy of the current model on another processor (e.g. "libQnnGpu.so" next to the NPU). */
    public boolean loadSecond(String backend) {
        unloadSecond();
        mSecondLoaded = initQNNSecondary(backend, libraryFor(mCurrentModel, backend));
        Log.i("QNNHelper", "second copy on " + backend + ": " + mSecondLoaded);
        return mSecondLoaded;
    }

    public void unloadSecond() {
        if (mSecondLoaded) deinitQNNSecondary();
        mSecondLoaded = false;
    }

    public int unloadQNN() {
        unloadSecond();
        int result = 0;
        result = deinitQNN();
        return result;
    }

}
