package com.qcom.aistack_objdetect;

import org.opencv.core.Core;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.opencv.core.MatOfDouble;
import org.opencv.core.Rect;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;

import java.util.ArrayList;
import java.util.List;

/**
 * Haze / visibility numbers read straight from a photo, as extra inputs for the tree model (features 46..57: six for
 * the front photo, six for the rear). Computed on the photo shrunk to 320 x 180:
 *
 *   dark          mean of the dark channel (min of R, G, B, 7 x 7 minimum filter): haze lifts the darkest pixels
 *   contrast_top  spread of the brightness in the top third (the sky and the distance)
 *   sharp         variance of the Laplacian x 1000: how crisp the edges are
 *   sat           mean colour saturation
 *   bright        mean brightness
 *   blue_red_top  blue / red in the top third: a blue sky against a grey-brown one
 *
 * Must stay the same as the training script (haze_features.py), value for value: the trees were trained on its numbers.
 */
public class HazeFeatures {

    public static final int PER_IMAGE = 6;
    private static final Mat KERNEL_7 = Mat.ones(7, 7, CvType.CV_8U);

    /** The 12 numbers for a front + rear pair (RGBA Mats). */
    public static double[] pair(Mat front, Mat rear) {
        double[] out = new double[2 * PER_IMAGE];
        System.arraycopy(of(front), 0, out, 0, PER_IMAGE);
        System.arraycopy(rear == front ? out : of(rear), 0, out, PER_IMAGE, PER_IMAGE);
        return out;
    }

    public static double[] of(Mat rgba) {
        Mat small = new Mat(), rgb = new Mat(), gray = new Mat(), grayF = new Mat(), lap = new Mat(), hsv = new Mat(), dark = new Mat();
        List<Mat> ch = new ArrayList<>();
        MatOfDouble mean = new MatOfDouble(), std = new MatOfDouble();
        try {
            Imgproc.resize(rgba, small, new Size(320, 180), 0, 0, Imgproc.INTER_AREA);
            Imgproc.cvtColor(small, rgb, Imgproc.COLOR_RGBA2RGB);
            Core.split(rgb, ch);                                           // R, G, B
            Core.min(ch.get(0), ch.get(1), dark);
            Core.min(dark, ch.get(2), dark);
            Imgproc.erode(dark, dark, KERNEL_7);
            double darkMean = Core.mean(dark).val[0] / 255.0;

            Imgproc.cvtColor(rgb, gray, Imgproc.COLOR_RGB2GRAY);
            Rect top = new Rect(0, 0, 320, 60);
            Mat grayTop = gray.submat(top);
            Core.meanStdDev(grayTop, mean, std);
            double contrast = std.get(0, 0)[0] / 255.0;
            grayTop.release();

            gray.convertTo(grayF, CvType.CV_32F, 1.0 / 255.0);
            Imgproc.Laplacian(grayF, lap, CvType.CV_32F);
            Core.meanStdDev(lap, mean, std);
            double s = std.get(0, 0)[0];
            double sharp = s * s * 1000;

            Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV);
            double sat = Core.mean(hsv).val[1] / 255.0;
            double bright = Core.mean(gray).val[0] / 255.0;

            Mat rTop = ch.get(0).submat(top), bTop = ch.get(2).submat(top);
            double blueRed = (Core.mean(bTop).val[0] / 255.0 + 0.02) / (Core.mean(rTop).val[0] / 255.0 + 0.02);
            rTop.release();
            bTop.release();
            return new double[]{darkMean, contrast, sharp, sat, bright, blueRed};
        } finally {
            for (Mat m : new Mat[]{small, rgb, gray, grayF, lap, hsv, dark, mean, std}) m.release();
            for (Mat m : ch) m.release();
        }
    }
}
