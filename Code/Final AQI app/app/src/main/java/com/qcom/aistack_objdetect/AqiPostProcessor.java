package com.qcom.aistack_objdetect;

import android.graphics.Bitmap;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * CPU side of the AQIFormer + tree pipeline.
 *
 * NPU (SNPE .dlc) gives: aqi_logits[6], season_logits[3], time_logits[2], last_token[256].
 * This class turns those into the 46 features the trees were trained on (plus 12 haze numbers from the photos), runs the trees,
 * blends with the network's own probabilities and returns the final class.
 *
 * Files (from QIDK_RF_Package): postprocess.json and trees.bin, e.g. in res/raw/.
 */
public class AqiPostProcessor {

    public static final String[] CLASS_NAMES =
            {"Good", "Satisfactory", "Moderate", "Poor", "Very Poor", "Severe"};

    private double meanTemp, scaleTemp, meanHum, scaleHum, alpha;
    private double[] pcaMean;          // [256]
    private double[][] pcaComponents;  // [16][256]
    private float[] imageMean, imageStd;

    private boolean isXgb;
    private int numClasses;
    private double[] baseScore;
    private Tree[] trees;

    private static class Tree {
        int cls;
        int[] left, right, feature;
        double[] threshold;
        double[] value;  // RF: nodes * numClasses class fractions; XGB: one leaf value per node
    }

    public AqiPostProcessor(InputStream postprocessJson, InputStream treesBin) throws Exception {
        loadPostprocess(postprocessJson);
        loadTrees(treesBin);
    }

    // ------------------------------------------------------------------
    // Inputs for the NPU
    // ------------------------------------------------------------------

    /** Weather input tensor [4]: standardized temperature and humidity, season id, day(0)/night(1). */
    public float[] weatherInput(double temperatureC, double humidityPct, String season, String dayOrNight) {
        int seasonId = season.equals("Winter") ? 1 : season.equals("Monsoon") ? 2 : 0;
        int timeId = dayOrNight.equals("Night") ? 1 : 0;
        return new float[]{
                (float) ((temperatureC - meanTemp) / scaleTemp),
                (float) ((humidityPct - meanHum) / scaleHum),
                seasonId,
                timeId
        };
    }

    /** Image tensor [224*224*3] in NHWC order, scaled to [0,1] then ImageNet-normalized. */
    public float[] imageInput(Bitmap bitmap) {
        Bitmap scaled = Bitmap.createScaledBitmap(bitmap, 224, 224, true);
        int[] pixels = new int[224 * 224];
        scaled.getPixels(pixels, 0, 224, 0, 0, 224, 224);
        float[] out = new float[224 * 224 * 3];
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            out[i * 3]     = (((p >> 16) & 0xFF) / 255f - imageMean[0]) / imageStd[0];
            out[i * 3 + 1] = (((p >> 8) & 0xFF) / 255f - imageMean[1]) / imageStd[1];
            out[i * 3 + 2] = ((p & 0xFF) / 255f - imageMean[2]) / imageStd[2];
        }
        return out;
    }

    // ------------------------------------------------------------------
    // Final decision from the NPU outputs
    // ------------------------------------------------------------------

    /** Returns the final 6 class probabilities (vision + tree blend). */
    public double[] predictProba(float[] aqiLogits, float[] seasonLogits, float[] timeLogits,
                                 float[] lastToken, float[] weather) {
        return predictProba(aqiLogits, seasonLogits, timeLogits, lastToken, weather, null);
    }

    /**
     * The single-image network: its class probabilities (already averaged over views / photos) blended with the trees,
     * with the network's share given. Only the weather features matter to the weather trees, the rest are neutral.
     */
    public double[] blendNetwork(double[] netProbs, float[] weather, double share) {
        float[] logits = new float[numClasses];
        for (int c = 0; c < numClasses; c++) logits[c] = (float) Math.log(Math.max(netProbs[c], 1e-9));
        float[] token = new float[pcaMean.length];
        for (int i = 0; i < token.length; i++) token[i] = (float) pcaMean[i];
        double[] x = buildFeatures(netProbs, logits, new float[3], new float[2], token, weather, null);
        double[] treeProbs = isXgb ? xgbProba(x) : rfProba(x);
        double[] out = new double[numClasses];
        for (int c = 0; c < numClasses; c++) out[c] = share * netProbs[c] + (1.0 - share) * treeProbs[c];
        return out;
    }

    /** haze: the 12 HazeFeatures of the original front + rear photos (features 46..57), or null for zeros. */
    public double[] predictProba(float[] aqiLogits, float[] seasonLogits, float[] timeLogits,
                                 float[] lastToken, float[] weather, double[] haze) {
        double[] visionProbs = softmax(aqiLogits);
        double[] x = buildFeatures(visionProbs, aqiLogits, seasonLogits, timeLogits, lastToken, weather, haze);
        double[] treeProbs = isXgb ? xgbProba(x) : rfProba(x);

        double[] out = new double[numClasses];
        for (int c = 0; c < numClasses; c++) {
            out[c] = alpha * visionProbs[c] + (1.0 - alpha) * treeProbs[c];
        }
        return out;
    }

    public int predict(float[] aqiLogits, float[] seasonLogits, float[] timeLogits,
                       float[] lastToken, float[] weather) {
        return argmax(predictProba(aqiLogits, seasonLogits, timeLogits, lastToken, weather));
    }

    /** Same order as extract_features.py: 6+6+3+2 + 4 uncertainty + 9 physics + 16 PCA = 46, then 12 haze = 58. */
    private double[] buildFeatures(double[] p, float[] aqiLogits, float[] seasonLogits,
                                   float[] timeLogits, float[] lastToken, float[] weather, double[] haze) {
        double[] x = new double[46 + 2 * HazeFeatures.PER_IMAGE];
        if (haze != null) System.arraycopy(haze, 0, x, 46, haze.length);
        int k = 0;
        for (double v : p) x[k++] = v;
        for (float v : aqiLogits) x[k++] = v;
        for (double v : softmax(seasonLogits)) x[k++] = v;
        for (double v : softmax(timeLogits)) x[k++] = v;

        double first = 0, second = 0;
        for (double v : p) {
            if (v > first) { second = first; first = v; }
            else if (v > second) { second = v; }
        }
        double entropy = 0;
        for (double v : p) entropy -= v * Math.log(Math.max(v, 1e-12));
        x[k++] = first;           // confidence
        x[k++] = first - second;  // margin
        x[k++] = 0.0;             // training produced an extra (max - max) = 0 column; keep it
        x[k++] = entropy;

        double t = weather[0] * scaleTemp + meanTemp;
        double h = weather[1] * scaleHum + meanHum;
        x[k++] = t;
        x[k++] = h;
        x[k++] = t - (100.0 - h) / 5.0;
        x[k++] = (100.0 - h) / 5.0;
        x[k++] = h >= 85.0 ? 1.0 : 0.0;
        x[k++] = (h / 100.0) * Math.exp((17.27 * t) / (t + 237.7));
        x[k++] = t * (h / 100.0);
        x[k++] = weather[2];
        x[k++] = weather[3];

        for (double[] comp : pcaComponents) {
            double s = 0;
            for (int i = 0; i < comp.length; i++) s += (lastToken[i] - pcaMean[i]) * comp[i];
            x[k++] = s;
        }
        return x;
    }

    private double[] rfProba(double[] x) {
        double[] out = new double[numClasses];
        for (Tree t : trees) {
            int n = 0;
            while (t.left[n] != -1) {
                n = (double) (float) x[t.feature[n]] <= t.threshold[n] ? t.left[n] : t.right[n];
            }
            for (int c = 0; c < numClasses; c++) out[c] += t.value[n * numClasses + c];
        }
        for (int c = 0; c < numClasses; c++) out[c] /= trees.length;
        return out;
    }

    private double[] xgbProba(double[] x) {
        double[] margin = baseScore.clone();
        for (Tree t : trees) {
            int n = 0;
            while (t.left[n] != -1) {
                n = (float) x[t.feature[n]] < (float) t.threshold[n] ? t.left[n] : t.right[n];
            }
            margin[t.cls] += t.value[n];
        }
        return softmax(margin);
    }

    // ------------------------------------------------------------------
    // Loading
    // ------------------------------------------------------------------

    private void loadPostprocess(InputStream in) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int r;
        while ((r = in.read(chunk)) != -1) buf.write(chunk, 0, r);
        JSONObject j = new JSONObject(new String(buf.toByteArray(), StandardCharsets.UTF_8));

        meanTemp = j.getDouble("mean_temp");
        scaleTemp = j.getDouble("scale_temp");
        meanHum = j.getDouble("mean_hum");
        scaleHum = j.getDouble("scale_hum");
        alpha = j.getDouble("alpha");
        pcaMean = toDoubles(j.getJSONArray("pca_mean"));
        JSONArray comps = j.getJSONArray("pca_components");
        pcaComponents = new double[comps.length()][];
        for (int i = 0; i < comps.length(); i++) pcaComponents[i] = toDoubles(comps.getJSONArray(i));
        double[] m = toDoubles(j.getJSONArray("image_mean"));
        double[] s = toDoubles(j.getJSONArray("image_std"));
        imageMean = new float[]{(float) m[0], (float) m[1], (float) m[2]};
        imageStd = new float[]{(float) s[0], (float) s[1], (float) s[2]};
    }

    private void loadTrees(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(raw, 1 << 16));
        isXgb = in.readInt() == 1;
        numClasses = in.readInt();
        int numTrees = in.readInt();
        if (isXgb) {
            baseScore = new double[numClasses];
            for (int c = 0; c < numClasses; c++) baseScore[c] = in.readDouble();
        }
        trees = new Tree[numTrees];
        for (int i = 0; i < numTrees; i++) {
            Tree t = new Tree();
            t.cls = in.readInt();
            int n = in.readInt();
            t.left = readInts(in, n);
            t.right = readInts(in, n);
            t.feature = readInts(in, n);
            t.threshold = readDoubles(in, n);
            t.value = readDoubles(in, isXgb ? n : n * numClasses);
            trees[i] = t;
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static int[] readInts(DataInputStream in, int n) throws IOException {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = in.readInt();
        return a;
    }

    private static double[] readDoubles(DataInputStream in, int n) throws IOException {
        double[] a = new double[n];
        for (int i = 0; i < n; i++) a[i] = in.readDouble();
        return a;
    }

    private static double[] toDoubles(JSONArray a) throws Exception {
        double[] d = new double[a.length()];
        for (int i = 0; i < a.length(); i++) d[i] = a.getDouble(i);
        return d;
    }

    private static double[] softmax(float[] z) {
        double[] d = new double[z.length];
        for (int i = 0; i < z.length; i++) d[i] = z[i];
        return softmax(d);
    }

    private static double[] softmax(double[] z) {
        double max = Double.NEGATIVE_INFINITY;
        for (double v : z) max = Math.max(max, v);
        double sum = 0;
        double[] e = new double[z.length];
        for (int i = 0; i < z.length; i++) { e[i] = Math.exp(z[i] - max); sum += e[i]; }
        for (int i = 0; i < z.length; i++) e[i] /= sum;
        return e;
    }

    private static int argmax(double[] a) {
        int best = 0;
        for (int i = 1; i < a.length; i++) if (a[i] > a[best]) best = i;
        return best;
    }
}
