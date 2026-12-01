package com.qcom.aistack_objdetect;

/** Small statistics shared by the pages. */
final class StatCharts {

    private StatCharts() { }

    /** Wilson 95% interval of k successes in n tries, as {low, high} in 0..1. */
    static double[] wilson(int k, int n) {
        if (n == 0) return new double[]{Double.NaN, Double.NaN};
        double z = 1.96, p = (double) k / n, z2 = z * z;
        double mid = (p + z2 / (2 * n)) / (1 + z2 / n);
        double half = z * Math.sqrt(p * (1 - p) / n + z2 / (4.0 * n * n)) / (1 + z2 / n);
        return new double[]{Math.max(0, mid - half), Math.min(1, mid + half)};
    }
}
