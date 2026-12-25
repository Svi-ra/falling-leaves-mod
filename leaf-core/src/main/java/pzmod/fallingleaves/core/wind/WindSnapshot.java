package pzmod.fallingleaves.core.wind;

/**
 * Read-only copy of a {@link WindField} for other threads (plan §3.4 "Поток"): the worker fills a spare snapshot with
 * {@link #copyFrom} and publishes it (double buffer); the main and render threads only {@link #sample}. Holds
 * cell-centred velocity, the shelter height and the gust parameters, so it also answers above the ground layer.
 */
public final class WindSnapshot implements WindSampler {
    /** Below this fraction of the shelter height the near-ground field applies unchanged. */
    public static final float WAKE_TOP = 0.6f;
    /** From this fraction of the shelter height up the wind is the free stream. */
    public static final float FREE_FROM = 1.3f;

    public final int nx;
    public final int ny;
    public final float cell;
    private final float[] cu;
    private final float[] cv;
    private final float[] shelter;

    private float originX;
    private float originY;
    private float time;
    private float bgX;
    private float bgY;
    private float gustAmplitude;
    private float gustLength;
    private int seed;

    public WindSnapshot(int nx, int ny, float cell) {
        this.nx = nx;
        this.ny = ny;
        this.cell = cell;
        cu = new float[nx * ny];
        cv = new float[nx * ny];
        shelter = new float[nx * ny];
    }

    public static WindSnapshot of(WindField f) {
        WindSnapshot s = new WindSnapshot(f.nx, f.ny, f.cell);
        s.copyFrom(f);
        return s;
    }

    /** Copies the field's current state; no allocation. */
    public void copyFrom(WindField f) {
        if (f.nx != nx || f.ny != ny || f.cell != cell) throw new IllegalArgumentException("snapshot size mismatch");
        f.copyCenters(cu, cv, shelter);
        originX = f.originX();
        originY = f.originY();
        time = f.time();
        bgX = f.backgroundX();
        bgY = f.backgroundY();
        gustAmplitude = f.params.gustAmplitude;
        gustLength = f.params.gustLength;
        seed = f.seed();
    }

    public float time() { return time; }

    /**
     * Wind at world metres {@code (x, y)} and height {@code z} above the floor into {@code out[0..1]}: the field near
     * the ground, blending to the free stream (background × gust) as {@code z} rises past the local shelter height
     * {@code h = max(shelter, 0.5 m)}: the field up to {@link #WAKE_TOP}·h (a building's wake is calm almost to its
     * roof), smoothstep to the free stream at {@link #FREE_FROM}·h (plan §3.4 "Высота", DECISIONS D21). Outside the
     * window: free stream.
     */
    @Override
    public void sample(float x, float y, float z, float[] out) {
        float gx = (x - originX) / cell - 0.5f, gy = (y - originY) / cell - 0.5f;
        if (gx < -0.5f || gy < -0.5f || gx > nx - 0.5f || gy > ny - 0.5f) {
            float g = Gusts.factor(x, y, time, bgX, bgY, gustAmplitude, gustLength, seed);
            out[0] = bgX * g;
            out[1] = bgY * g;
            return;
        }
        if (gx < 0f) gx = 0f; else if (gx > nx - 1) gx = nx - 1;
        if (gy < 0f) gy = 0f; else if (gy > ny - 1) gy = ny - 1;
        int i0 = Math.min((int) gx, nx - 2), j0 = Math.min((int) gy, ny - 2);
        float tx = gx - i0, ty = gy - j0;
        int k = i0 + j0 * nx;
        float fieldX = lerp2(cu, k, tx, ty), fieldY = lerp2(cv, k, tx, ty);
        float h = Math.max(lerp2(shelter, k, tx, ty), 0.5f);
        float t = (z / h - WAKE_TOP) / (FREE_FROM - WAKE_TOP);
        if (t <= 0f) { // near the ground the free stream has no part: its gust noise is most of the cost (D43)
            out[0] = fieldX;
            out[1] = fieldY;
            return;
        }
        float g = Gusts.factor(x, y, time, bgX, bgY, gustAmplitude, gustLength, seed);
        float freeX = bgX * g, freeY = bgY * g;
        if (t > 1f) t = 1f;
        float blend = t * t * (3f - 2f * t);
        out[0] = fieldX + (freeX - fieldX) * blend;
        out[1] = fieldY + (freeY - fieldY) * blend;
    }

    private float lerp2(float[] a, int k, float tx, float ty) {
        float top = a[k] + (a[k + 1] - a[k]) * tx;
        float bot = a[k + nx] + (a[k + nx + 1] - a[k + nx]) * tx;
        return top + (bot - top) * ty;
    }
}
