package com.qcom.aistack_objdetect;

/**
 * The first minute of the demo (video seconds): the map learns one spot (0-24 s), a surprise there is held (~29 s) and
 * confirmed (~38 s), nearby areas, forgetting, then the whole map.
 */
final class DemoTimeline {
    static final double NEARBY_FROM_S = 40, AGE_FROM_S = 44, CITY_FROM_S = 52, END_S = 60;
    static final String[] STEPS = {"Memory", "Nearby", "Forget", "City"};

    private DemoTimeline() { }

    /** Which step (0..3) is on at this video time; 4 = the timeline is over. */
    static int step(double t) {
        return t < NEARBY_FROM_S ? 0 : t < AGE_FROM_S ? 1 : t < CITY_FROM_S ? 2 : t < END_S ? 3 : 4;
    }
}
