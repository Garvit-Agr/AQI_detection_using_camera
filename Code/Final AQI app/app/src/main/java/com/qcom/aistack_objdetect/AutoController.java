package com.qcom.aistack_objdetect;

/**
 * The "brain" of drive mode. Once a second it decides how often to look at the road and how hard the chip works.
 * Nobody touches it: it only reacts to the vehicle's speed (and to heat, as a safety limit).
 *
 *   1. SPEED sets the rate, and nothing else does (the speed of the photo on screen, used at once), by one of two
 *      rules chosen when drive mode starts (both measured on TRAQID, 08_Documentation/Look_Rate):
 *        SPEED_RULE    0.1 + speed (km/h) / 90: one look every 10 s standing, one every 25 m of road.
 *                      150 km/h -> 1.8 / s, 300 km/h -> 3.4 / s.
 *        NYQUIST_RULE  0.06 + speed / 335. Real AQI changes reach down to ~280 m of road and ~50 s standing still
 *                      (shorter ones are lost in the sensor's flicker), so Nyquist needs a look every 140 m and
 *                      every 25 s; with the usual x1.5 margin: every 93 m and every 17 s.
 *                      150 km/h -> 0.5 / s, 300 km/h -> 0.96 / s.
 *        FULL_RULE     stress test: the NPU runs back to back in Burst. On Auto, once the NPU reaches the cutoff set
 *                      on screen (default 90 °C) it drops to Power saver and only 2 looks / s so the chip cools;
 *                      once it is back under 95% of the cutoff it goes back to Burst.
 *   2. The camera caps it: never more looks than frames arriving.
 *   3. Heat is only a safety limit: if the chip gets too hot, look less often until it cools down.
 *   4. From the final rate it picks the cheapest setup that keeps up: NPU power mode and loader threads.
 *      Power modes only change after being wanted HOLD_TICKS seconds in a row, so nothing flickers.
 *      Test-time augmentation (4 views: original + middle band + CLAHE + light blur) is always on.
 *
 * The camera (or video) keeps delivering every frame; the rule only decides which instants the NPU looks at.
 */
public class AutoController {

    /** A look-rate rule: looks per second = minRateHz + speed / (3.6 x spacingM). */
    public static class Rule {
        public final String name, why;
        public final double minRateHz, spacingM;
        public final boolean full;              // full load: look as often as the NPU can
        Rule(String name, double minRateHz, double spacingM, String why) { this(name, minRateHz, spacingM, why, false); }
        Rule(String name, double minRateHz, double spacingM, String why, boolean full) {
            this.name = name; this.minRateHz = minRateHz; this.spacingM = spacingM; this.why = why; this.full = full;
        }
        public double rate(double speedKmh) { return full ? Double.MAX_VALUE : minRateHz + Math.max(0, speedKmh) / 3.6 / spacingM; }
        /** The number speed is divided by: 90 for the speed rule, 335 for Nyquist. */
        public double divisor() { return 3.6 * spacingM; }
    }

    public static final Rule SPEED_RULE = new Rule("Speed rule", 0.1, 25,
            "one look every 10 s standing, one every 25 m of road moving");
    public static final Rule NYQUIST_RULE = new Rule("Nyquist rule", 0.06, 93,
            "real changes reach down to ~280 m and ~50 s, so Nyquist needs a look every 140 m and 25 s; x1.5 margin: every 93 m and 17 s");
    /** Stress test: every frame the camera delivers is wanted, so the NPU works back to back (busy ~100%). */
    public static final Rule FULL_RULE = new Rule("Full load", 0, 1, "the NPU evaluates frames back to back", true);
    // Heat limits. The NPU is what we load; single CPU cores spike briefly (e.g. while decoding an image), so the CPU
    // only counts when it is really hot. Android's own thermal status is checked too.
    static final float NPU_HOT_C = 70f, NPU_VERY_HOT_C = 80f, CPU_HOT_C = 85f, CPU_VERY_HOT_C = 95f;
    static final float FULL_BACK = 0.95f;                     // Auto at full load: Burst again under 95% of the cutoff
    private volatile float fullHotC = 90f;                     // Auto at full load: Power saver from here (the screen's slider)
    static final double FULL_COOL_RATE_HZ = 2;                 // full load: looks / s while cooling down
    static final int HOLD_TICKS = 3;            // seconds a new power mode must be wanted before switching
    static final int TTA_VIEWS = TestTimeAugmentation.VIEWS;

    /** Everything the device senses, gathered once a second. */
    public static class Inputs {
        public double speedKmh;
        public String speedSource = "";        // "GPS", "motion", "demo"
        public boolean moving;
        public double sourceFps = 30;          // frames per second the camera (or video) delivers
        public float npuC, cpuC;
        public int thermalStatus;              // Android: 0 none, 1 light, 2 moderate, 3 severe ...
        public int batteryPct = -1;
        public boolean charging = true;
        public double viewMs = 6;              // measured time of one model run on the NPU
        public double loadMs = 30;             // measured time to load + prepare one image pair on the CPU
    }

    /** What the controller decided. */
    public static class Decision {
        public double rateHz = 0.1;            // looks (model evaluations) per second
        public double speedRateHz;             // what the rule asks for at this speed
        public String profile = "power_saver"; // NPU power mode
        public int loaders = 1;                // CPU threads preparing images
        public boolean tta = true;             // 2-view test-time augmentation, always on
        public double npuBusy;                 // expected fraction of each second the NPU works
        public boolean fullThrottled;          // full load, cooling down: only rateHz looks / s
        public String reason = "";
    }

    private final Decision current = new Decision();
    private String wantedProfile = current.profile;
    private int profileTicks;
    private boolean first = true;
    private boolean fullThrottled;

    public Decision current() { return current; }

    private volatile Rule rule = SPEED_RULE;

    public void setRule(Rule r) { rule = r; }

    public Rule rule() { return rule; }

    /** Full load on Auto: the NPU temperature at which Burst gives way to Power saver. */
    public void setFullCutoff(float c) { fullHotC = c; }

    public Decision update(Inputs in) {
        StringBuilder why = new StringBuilder();
        // 1. The rate: speed only
        Rule r = rule;
        double speedRate = r.full ? in.sourceFps : r.rate(in.speedKmh);
        double rate = speedRate;
        if (r.full) why.append(r.name).append(": ").append(r.why);
        else why.append(String.format(java.util.Locale.US, "%s: %.2f + %.0f km/h / %.0f = %.2f looks / s (%s)",
                r.name, r.minRateHz, in.speedKmh, r.divisor(), speedRate, r.why));

        // 2. Camera and 3. heat limits
        // NPU and CPU temperatures only: on the QIDK dev board Android's thermal status reads "severe" whenever its skin
        // sensor passes ~40 °C, even idle with the NPU at 43 °C, which would cap every drive at 0.2 looks / s
        boolean veryHot = in.npuC >= NPU_VERY_HOT_C || in.cpuC >= CPU_VERY_HOT_C;
        boolean hot = veryHot || in.npuC >= NPU_HOT_C || in.cpuC >= CPU_HOT_C;
        double cap = in.sourceFps;
        if (rate > cap) { rate = cap; why.append(", capped at the camera's frames"); }
        if (r.full) {
            // NPU temperature only: Android's thermal status stays "severe" long after a hot run, and the CPU always
            // runs hot here because it prepares the views; a gap between the two limits keeps the mode from flickering
            if (in.npuC >= fullHotC) fullThrottled = true;
            else if (in.npuC < fullHotC * FULL_BACK) fullThrottled = false;
            if (fullThrottled) {
                rate = FULL_COOL_RATE_HZ;                  // Power saver alone does not cool it at full load: ease off too
                why.append(String.format(java.util.Locale.US, "; NPU %.0f °C, Power saver and %.0f looks / s until under %.0f °C",
                        in.npuC, FULL_COOL_RATE_HZ, fullHotC * FULL_BACK));
            }
        }
        else if (veryHot) { rate = Math.min(rate, 0.2); why.append("; very hot, safety cap 0.2 / s"); }
        else if (hot) { rate = Math.min(rate, 1.0); why.append("; hot, safety cap 1 / s"); }

        // 4. Cheapest setup that keeps up
        double viewMs = in.viewMs > 0 ? in.viewMs : 6;
        double busy = Math.min(1, rate * TTA_VIEWS * viewMs / 1000.0);
        String wantProfile = r.full ? (fullThrottled ? "power_saver" : "burst")
                : (hot || busy < 0.6) ? "power_saver" : "burst";
        int loaders = (int) Math.ceil(rate * in.loadMs / 1000.0 / 0.6);   // each loader at most 60% busy
        loaders = Math.max(1, Math.min(4, loaders));

        // Hold before switching power modes (no flicker); full load switches at once (its two limits already stop flicker)
        if (first || r.full) {
            current.profile = wantProfile;
            profileTicks = 0;
            first = false;
        } else if (!wantProfile.equals(current.profile)) {
            profileTicks = wantProfile.equals(wantedProfile) ? profileTicks + 1 : 1;
            wantedProfile = wantProfile;
            if (profileTicks >= HOLD_TICKS) { current.profile = wantProfile; profileTicks = 0; }
        } else profileTicks = 0;

        current.rateHz = rate;
        current.fullThrottled = r.full && fullThrottled;
        current.speedRateHz = speedRate;
        current.loaders = loaders;
        current.tta = true;
        current.npuBusy = busy;
        current.reason = why.toString();
        return current;
    }
}
