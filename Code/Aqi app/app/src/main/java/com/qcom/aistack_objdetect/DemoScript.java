package com.qcom.aistack_objdetect;

/** Timed steps for the first minute of the demo. */
final class DemoScript {
    static final double SURPRISE_FROM_S = 13, NEARBY_FROM_S = 24, AGE_FROM_S = 34, CITY_FROM_S = 46, END_S = 60;
    static final String[] STEPS = {"Memory", "Surprise", "Nearby", "Forget", "City"};

    private DemoScript() { }

    /** Which step (0..4) is on at this video time; 5 = the script is over. */
    static int step(double t) {
        return t < SURPRISE_FROM_S ? 0 : t < NEARBY_FROM_S ? 1 : t < AGE_FROM_S ? 2 : t < CITY_FROM_S ? 3 : t < END_S ? 4 : 5;
    }
}
