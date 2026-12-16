package pzmod.fallingleaves.core.wind;

/**
 * Deterministic gust pattern travelling with the wind (plan §3.4 "Порывы", like FF D83): the background speed at a
 * point is multiplied by {@link #factor}. Smooth value noise along the wind axis, advected at the wind speed, slowly
 * modulated across it so gust fronts are not infinite straight lines. Pure function of position, time and seed.
 */
public final class Gusts {
    private Gusts() {}

    /**
     * Gust multiplier (≥ 0) at world metres {@code (x, y)} and time {@code t} seconds for background wind
     * {@code (wx, wy)} m/s.
     */
    public static float factor(float x, float y, float t, float wx, float wy, float amplitude, float length, int seed) {
        float speed = (float) Math.sqrt(wx * wx + wy * wy);
        if (speed < 1e-4f || amplitude <= 0f) return 1f;
        float dx = wx / speed, dy = wy / speed;
        float along = (x * dx + y * dy - speed * t) / length;
        float across = (-x * dy + y * dx) / (length * 2.5f);
        float n = noise(along, seed) * (0.6f + 0.4f * noise(across + 0.37f * along, seed ^ 0x5bd1e995));
        return Math.max(0f, 1f + amplitude * n);
    }

    /** Smooth 1D value noise in [-1, 1]. */
    static float noise(float s, int seed) {
        float fl = (float) Math.floor(s);
        int i = (int) fl;
        float t = s - fl;
        t = t * t * (3f - 2f * t);
        float a = lattice(i, seed), b = lattice(i + 1, seed);
        return a + (b - a) * t;
    }

    private static float lattice(int i, int seed) {
        int h = i * 0x27d4eb2d ^ seed * 0x165667b1;
        h ^= h >>> 15;
        h *= 0x85ebca6b;
        h ^= h >>> 13;
        h *= 0xc2b2ae35;
        h ^= h >>> 16;
        return (h & 0xffffff) / (float) 0x7fffff - 1f;
    }
}
