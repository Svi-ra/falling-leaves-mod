package pzmod.fallingleaves.core.collide;

/**
 * Signed distance to the obstacles of an {@link ObstacleGrid} (plan §3.5): positive in open air, negative inside a
 * blocking subcell, zero on the subcell edge, in metres. Exact Euclidean distance transform by Felzenszwalb &amp;
 * Huttenlocher ("Distance Transforms of Sampled Functions", 2012): a 1D lower envelope of parabolas over rows, then
 * columns — the CPU counterpart of the jump-flooding {@code DistanceTransform} in PixelFlow, but exact.
 *
 * <p>Leaves use it for a cheap contact test and to push particles out of walls along {@link #gradient}. One instance
 * per grid size; {@link #compute} does not allocate.
 */
public final class Sdf {
    private static final float INF = 1e20f;
    /** Reported when the grid has no obstacle at all (or no open subcell): "far away". */
    public static final float FAR = 1e6f;

    public final int width;
    public final int height;
    private float cell = 1f;

    private final float[] distance;
    private final float[] squared;
    private final float[] f;
    private final float[] d;
    private final int[] v;
    private final float[] z;

    public Sdf(int width, int height) {
        this.width = width;
        this.height = height;
        distance = new float[width * height];
        squared = new float[width * height];
        int n = Math.max(width, height);
        f = new float[n];
        d = new float[n];
        v = new int[n];
        z = new float[n + 1];
    }

    /** Recomputes from the subcells of {@code grid} that {@link ObstacleGrid#blocks block} at {@code minHeight}. */
    public void compute(ObstacleGrid grid, float minHeight) {
        compute(grid, minHeight, false);
    }

    /**
     * Recomputes from the subcells at least {@code minHeight} tall; with {@code porousSolid} porous ones (chain-link
     * fences, hedges) count as solid too — for leaves, which a fence catches although the wind passes through it.
     */
    public void compute(ObstacleGrid grid, float minHeight, boolean porousSolid) {
        if (grid.width != width || grid.height != height)
            throw new IllegalArgumentException("grid " + grid.width + "x" + grid.height + " vs sdf " + width + "x" + height);
        cell = grid.cell;
        // outside: squared distance (in subcells) from every subcell centre to the nearest blocking centre
        for (int j = 0; j < height; j++)
            for (int i = 0; i < width; i++)
                squared[i + j * width] = solid(grid, i, j, minHeight, porousSolid) ? 0f : INF;
        transform2d();
        for (int k = 0; k < squared.length; k++)
            distance[k] = squared[k] >= INF ? FAR : (squared[k] == 0f ? 0f : (float) Math.sqrt(squared[k]) - 0.5f);
        // inside: distance from blocking centres to the nearest open centre, stored negative
        for (int j = 0; j < height; j++)
            for (int i = 0; i < width; i++)
                squared[i + j * width] = solid(grid, i, j, minHeight, porousSolid) ? INF : 0f;
        transform2d();
        for (int k = 0; k < squared.length; k++) {
            if (distance[k] == 0f)
                distance[k] = squared[k] >= INF ? -FAR : -((float) Math.sqrt(squared[k]) - 0.5f);
            if (distance[k] != FAR && distance[k] != -FAR)
                distance[k] *= cell;
        }
    }

    private static boolean solid(ObstacleGrid grid, int i, int j, float minHeight, boolean porousSolid) {
        if (!porousSolid) return grid.blocks(i, j, minHeight);
        float h = grid.obstacleHeight(i, j);
        return h > 0f && h >= minHeight;
    }

    /** Signed distance at subcell {@code (i, j)} in metres. */
    public float at(int i, int j) {
        return distance[i + j * width];
    }

    /** Bilinear signed distance at local metres {@code (x, y)}, clamped to the grid. */
    public float sample(float x, float y) {
        float gx = x / cell - 0.5f, gy = y / cell - 0.5f;
        int i0 = clamp((int) Math.floor(gx), 0, width - 1), j0 = clamp((int) Math.floor(gy), 0, height - 1);
        int i1 = Math.min(i0 + 1, width - 1), j1 = Math.min(j0 + 1, height - 1);
        float tx = clamp01(gx - i0), ty = clamp01(gy - j0);
        float a = at(i0, j0) + (at(i1, j0) - at(i0, j0)) * tx;
        float b = at(i0, j1) + (at(i1, j1) - at(i0, j1)) * tx;
        return a + (b - a) * ty;
    }

    /**
     * Writes the unit direction of steepest distance increase at subcell {@code (i, j)} (away from the nearest
     * obstacle) into {@code out[0..1]}; zero where the field is flat.
     */
    public void gradient(int i, int j, float[] out) {
        float gx = at(Math.min(i + 1, width - 1), j) - at(Math.max(i - 1, 0), j);
        float gy = at(i, Math.min(j + 1, height - 1)) - at(i, Math.max(j - 1, 0));
        float len = (float) Math.sqrt(gx * gx + gy * gy);
        if (len < 1e-9f) {
            out[0] = 0f;
            out[1] = 0f;
        } else {
            out[0] = gx / len;
            out[1] = gy / len;
        }
    }

    private void transform2d() {
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < height; j++) f[j] = squared[i + j * width];
            transform1d(height);
            for (int j = 0; j < height; j++) squared[i + j * width] = d[j];
        }
        for (int j = 0; j < height; j++) {
            int row = j * width;
            System.arraycopy(squared, row, f, 0, width);
            transform1d(width);
            System.arraycopy(d, 0, squared, row, width);
        }
    }

    /** 1D squared distance transform of {@code f[0..n)} into {@code d[0..n)} (lower envelope of parabolas). */
    private void transform1d(int n) {
        int k = -1;
        for (int q = 0; q < n; q++) {
            if (f[q] >= INF) continue;
            if (k < 0) {
                k = 0;
                v[0] = q;
                z[0] = -INF;
                z[1] = INF;
                continue;
            }
            float s = intersect(q, v[k]);
            while (s <= z[k]) { // terminates: z[0] = -INF
                k--;
                s = intersect(q, v[k]);
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = INF;
        }
        if (k < 0) {
            for (int q = 0; q < n; q++) d[q] = INF;
            return;
        }
        int m = 0;
        for (int q = 0; q < n; q++) {
            while (z[m + 1] < q) m++;
            float dq = q - v[m];
            d[q] = dq * dq + f[v[m]];
        }
    }

    /** Abscissa where the parabolas rooted at {@code q} and {@code p} (q &gt; p) intersect. */
    private float intersect(int q, int p) {
        return ((f[q] + (float) q * q) - (f[p] + (float) p * p)) / (2f * (q - p));
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
