package pzmod.fallingleaves.core.leaf;

/**
 * How wet the lying leaves are as a whole, 0..1 (DECISIONS D40): follows the rain over game hours, never in steps.
 * The rate depends on the rain's intensity without a threshold and itself changes gradually, so the ground neither
 * jumps nor flickers when a shower starts, stops or hovers around drizzle. Everything that draws or simulates leaves
 * reads this one value.
 */
public final class GroundWetness {
    /** Dry to soaked in the heaviest rain, game hours (half the rain: twice as long). */
    public static final float WETTING_H = 1f;
    /** Soaked to dry without rain, game hours. */
    public static final float DRYING_H = 12f;
    /** Rain of this intensity stops the drying altogether. */
    private static final float NO_DRYING_RAIN = 0.1f;
    /** Time constant with which the rate follows the rain, game hours. */
    private static final float EASE_H = 0.1f;
    /** Longest step, game hours: a long jump of the clock (sleep) is walked through in these. */
    private static final float STEP_H = 0.05f;

    private float value;
    private float rate;

    public float value() {
        return value;
    }

    /** Starts from {@code wet} (world loaded). */
    public void reset(float wet) {
        value = wet >= 0f ? Math.min(1f, wet) : 0f;
        rate = 0f;
    }

    /** {@code hours} of game time passed under rain of intensity {@code rain} (0..1). */
    public void advance(double hours, float rain) {
        if (!(hours > 0.0)) return;
        hours = Math.min(hours, 48.0);
        float r = rain >= 0f ? Math.min(1f, rain) : 0f;
        float target = r / WETTING_H - Math.max(0f, 1f - r / NO_DRYING_RAIN) / DRYING_H;
        while (hours > 0.0) {
            float h = (float) Math.min(hours, STEP_H);
            hours -= STEP_H;
            rate += (target - rate) * (1f - (float) Math.exp(-h / EASE_H));
            value += rate * h;
            // at an end only the outward rate stops; the inward one must be free to build up
            if (value >= 1f) {
                value = 1f;
                rate = Math.min(rate, 0f);
            } else if (value <= 0f) {
                value = 0f;
                rate = Math.max(rate, 0f);
            }
        }
    }
}
