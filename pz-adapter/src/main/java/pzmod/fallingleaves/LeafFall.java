package pzmod.fallingleaves;

/**
 * How hard a tree sheds its leaves, from the season and the tree's own timing (plan §3.8). Pure, unit-tested.
 * <p>
 * Vanilla turns a deciduous tree's sprite in autumn by its square's {@code magicNum} m ∈ [0, 1)
 * ({@code ErosionCategory.currentSeason}, RECON §5): with D = season length and d = day of the season, the tree shows
 * summer leaves while d &lt; (D/2)·m, autumn leaves until d &lt; D/2 + (D/2)·m, and is bare after. Its own phase
 * {@code s = (d − (D/2)·m) / (D/2)} is therefore 0 when it turns and 1 when it goes bare. Leaves fall from a little before
 * the turn, most of all just before the tree goes bare, and a thin tail follows the bare sprite:
 * <pre>
 *   s &lt; 1:  smoothstep((s − START) / (1 − START))       START = −0.25
 *   s ≥ 1:  (1 − (s − 1)/TAIL)²                        TAIL  = 0.3
 * </pre>
 */
final class LeafFall {
    /** ErosionSeason.SEASON_AUTUMN (RECON §5). */
    static final int AUTUMN = 4;
    static final float START = -0.25f;
    static final float TAIL = 0.3f;

    private LeafFall() {}

    /** The tree's autumn phase (0 = turns autumn-coloured, 1 = goes bare) for season progress {@code p = d / D}. */
    static float phase(float progress, float magic) {
        return (progress - 0.5f * magic) / 0.5f;
    }

    /** Shedding intensity 0..1 at phase {@code s}. */
    static float intensity(float s) {
        if (s >= 1f) {
            float t = 1f - (s - 1f) / TAIL;
            return t <= 0f ? 0f : t * t;
        }
        float t = (s - START) / (1f - START);
        if (t <= 0f) return 0f;
        return t * t * (3f - 2f * t);
    }

    /** ErosionSeason.SEASON_WINTER (RECON §5). */
    static final int WINTER = 5;
    /** Area under {@link #intensity} over the phase, ∫ = (1 − START)/2 + TAIL/3. */
    static final float AREA = (1f - START) * 0.5f + TAIL / 3f;

    /**
     * Share of a tree's season of leaves lying under it now (warm start, plan §3.10): every leaf it shed so far
     * ({@link #intensity} over the season, normalised so the whole autumn sheds 1), each rotted away with the half-life
     * of the lying leaves. In winter the autumn's leaves keep rotting; other seasons have none. Pure.
     *
     * @param seasonDays    length of the season in days ({@code ErosionSeason.getSeasonDays})
     * @param halfLifeDays  half-life of a lying leaf ({@code LeafParams.rotHalfLifeDays})
     */
    static float lying(int season, float progress, float magic, float seasonDays, float halfLifeDays) {
        if (season != AUTUMN && season != WINTER) return 0f;
        float days = Math.max(1f, seasonDays);
        double lambda = Math.log(2) / Math.max(0.1f, halfLifeDays) * days; // per unit of progress
        float p = season == AUTUMN ? clamp01(progress) : 1f;
        final int steps = 96;
        double sum = 0.0, dq = p / steps;
        for (int k = 0; k < steps; k++) {
            double q = (k + 0.5) * dq;
            sum += intensity(phase((float) q, magic)) * Math.exp(-lambda * (p - q)) * dq;
        }
        // phase(q) = (q − m/2)/0.5, so dq = 0.5·dphase: the whole autumn integrates to 0.5·AREA
        double f = sum / (0.5 * AREA);
        if (season == WINTER) f *= Math.exp(-lambda * clamp01(progress));
        return (float) Math.max(0.0, Math.min(1.0, f));
    }

    /** Share of its season's leaves a tree sheds per game day at {@link #intensity} {@code in}; {@link #lying} is its integral. */
    static float perDay(float in, float seasonDays) {
        return in / (0.5f * AREA * Math.max(1f, seasonDays));
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    /**
     * Colour stage of a falling leaf 0..255 (green-yellow → yellow → orange/red → brown) for a tree at phase {@code s},
     * with {@code jitter} ∈ [0, 1) for variety.
     */
    static int colour(float s, float jitter) {
        float c = (s + 0.25f) / 1.5f * 200f + jitter * 55f;
        return c <= 0f ? 0 : (c >= 255f ? 255 : (int) c);
    }
}
