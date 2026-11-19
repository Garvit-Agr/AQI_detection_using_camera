package com.qcom.aistack_objdetect;

import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.Rect;
import org.opencv.core.Scalar;
import org.opencv.core.Size;
import org.opencv.imgproc.CLAHE;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.List;

/** Test-time augmentation: 4 views per image pair, probabilities averaged. */
public class TestTimeAugmentation {

    public static final int VIEWS = 4;
    public static final int COLAB_VIEWS = 5;

    // ImageNet mean per channel in 0..255 (R, G, B, and 0 for the alpha channel of the RGBA Mat)
    private static final double[] MEAN = {0.485 * 255, 0.456 * 255, 0.406 * 255, 0};

    // One CLAHE for the whole app: making a new one on every call leaks native memory (the TTA study ran out of it).
    private static final CLAHE CLAHE_8x8 = Imgproc.createCLAHE(2.0, new Size(8, 8));

    /** Returns view number {@code v} (0..3) of an RGBA image, always a new Mat. */
    public static Mat view(Mat rgba, int v) {
        Mat out = new Mat();
        int w = rgba.cols(), h = rgba.rows();
        if (v == 0) {
            rgba.copyTo(out);                                   // the original image itself
        } else if (v == 1) {
            Mat band = rgba.submat(new Rect(0, h * 15 / 100, w, h * 6 / 10));    // middle band
            band.copyTo(out);
            band.release();   // a submat keeps the whole photo alive until the GC runs: free it now
        } else if (v == 2) {
            clahe(rgba, out);
        } else {
            Imgproc.GaussianBlur(rgba, out, new Size(5, 5), 1.2);
        }
        return out;
    }

    /** CLAHE on the L (brightness) channel of Lab, colours unchanged. */
    private static void clahe(Mat rgba, Mat out) {
        Mat rgb = new Mat(), lab = new Mat();
        List<Mat> ch = new ArrayList<>();
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB);
        Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab);
        Core.split(lab, ch);
        synchronized (CLAHE_8x8) { CLAHE_8x8.apply(ch.get(0), ch.get(0)); }   // NPU and GPU loaders may call at once
        Core.merge(ch, lab);
        Imgproc.cvtColor(lab, rgb, Imgproc.COLOR_Lab2RGB);
        Imgproc.cvtColor(rgb, out, Imgproc.COLOR_RGB2RGBA);
        rgb.release();
        lab.release();
        for (Mat c : ch) c.release();
    }

    /** The old Colab view number {@code v} (0..4) of an RGBA image. View 0 is the image itself (not a copy). */
    public static Mat colabView(Mat rgba, int v) {
        if (v == 0) return rgba;
        Mat out = new Mat();
        if (v == 1 || v == 4) Core.flip(rgba, out, 1);        // horizontal flip
        else if (v == 2) Core.flip(rgba, out, 0);             // vertical flip
        else rgba.copyTo(out);
        if (v == 3) scaleAroundMean(out, 1.1);
        if (v == 4) scaleAroundMean(out, 0.95);
        return out;
    }

    /** p' = k * p + (1 - k) * mean, clipped to 0..255 */
    private static void scaleAroundMean(Mat img, double k) {
        Scalar offset = new Scalar((1 - k) * MEAN[0], (1 - k) * MEAN[1], (1 - k) * MEAN[2], 0);
        Core.multiply(img, new Scalar(k, k, k, 1), img);
        Core.add(img, offset, img);
    }
}
