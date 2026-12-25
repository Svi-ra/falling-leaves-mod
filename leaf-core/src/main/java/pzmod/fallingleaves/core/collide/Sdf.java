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
    private float cap = Float.POSITIVE_INFINITY;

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
        check(grid);
        cell = grid.cell;
        solve(grid, minHeight, porousSolid, 0, 0, width, height, 0, 0, width, height);
    }

    /**
     * Distances are clamped to ±{@code metres} from now on (infinite by default). Needed for {@link #update}: with a
     * cap, a change of the obstacles moves the distances only within {@code metres} of it. Takes effect at the next
     * {@link #compute}.
     */
    public void setCap(float metres) {
        cap = metres > 0f ? metres : Float.POSITIVE_INFINITY;
    }

    public float cap() {
        return cap;
    }

    /** Subcells around a change whose capped distance can move with it (cap in subcells, rounded up, plus one). */
    public int reach(float cellSize) {
        return Float.isInfinite(cap) ? Integer.MAX_VALUE / 4 : (int) Math.ceil(cap / cellSize) + 1;
    }

    /**
     * After the obstacles changed only in subcells {@code [i0, i1) × [j0, j1)}: recomputes the distances that can have
     * moved — that rectangle widened by {@link #reach} — from a window widened once more. Exactly what {@link #compute}
     * would give with the same cap (DECISIONS D36); without a cap it is {@link #compute}. No allocation.
     */
    public void update(ObstacleGrid grid, float minHeight, boolean porousSolid, int i0, int j0, int i1, int j1) {
        check(grid);
        cell = grid.cell;
        int m = reach(cell);
        if (m >= width && m >= height) {
            solve(grid, minHeight, porousSolid, 0, 0, width, height, 0, 0, width, height);
            return;
        }
        int ri0 = Math.max(0, i0 - m), rj0 = Math.max(0, j0 - m);
        int ri1 = Math.min(width, i1 + m), rj1 = Math.min(height, j1 + m);
        if (ri0 >= ri1 || rj0 >= rj1) return;
        int wi0 = Math.max(0, ri0 - m), wj0 = Math.max(0, rj0 - m);
        int wi1 = Math.min(width, ri1 + m), wj1 = Math.min(height, rj1 + m);
        solve(grid, minHeight, porousSolid, wi0, wj0, wi1, wj1, ri0, rj0, ri1, rj1);
    }

    /**
     * Moves the distances with the grid (window scrolled by {@code (di, dj)}, as {@link ObstacleGrid#shift}); what
     * scrolled in is "far" until the next {@link #update} over it. No allocation.
     */
    public void shift(int di, int dj) {
        if (di == 0 && dj == 0) return;
        float open = Float.isInfinite(cap) ? FAR : cap;
        boolean fwdJ = dj >= 0, fwdI = di >= 0;
        for (int jj = 0; jj < height; jj++) {
            int j = fwdJ ? jj : height - 1 - jj, sj = j + dj;
            for (int ii = 0; ii < width; ii++) {
                int i = fwdI ? ii : width - 1 - ii, si = i + di;
                distance[i + j * width] = si < 0 || sj < 0 || si >= width || sj >= height ? open : distance[si + sj * width];
            }
        }
    }

    private void check(ObstacleGrid grid) {
        if (grid.width != width || grid.height != height)
            throw new IllegalArgumentException("grid " + grid.width + "x" + grid.height + " vs sdf " + width + "x" + height);
    }

    /**
     * Distances of the subcells in {@code [ri0, ri1) × [rj0, rj1)} from the obstacles in the window
     * {@code [wi0, wi1) × [wj0, wj1)} (which contains it).
     */
    private void solve(ObstacleGrid grid, float minHeight, boolean porousSolid, int wi0, int wj0, int wi1, int wj1,
                       int ri0, int rj0, int ri1, int rj1) {
        float c = cell, top = cap;
        boolean capped = !Float.isInfinite(top);
        // outside: squared distance (in subcells) from every subcell centre to the nearest blocking centre
        for (int j = wj0; j < wj1; j++)
            for (int i = wi0; i < wi1; i++)
                squared[i + j * width] = solid(grid, i, j, minHeight, porousSolid) ? 0f : INF;
        transform2d(wi0, wj0, wi1, wj1);
        for (int j = rj0; j < rj1; j++)
            for (int i = ri0; i < ri1; i++) {
                int k = i + j * width;
                float q = squared[k];
                float v = q == 0f ? 0f : (q >= INF ? FAR : ((float) Math.sqrt(q) - 0.5f) * c);
                distance[k] = capped && v > top ? top : v;
            }
        // inside: distance from blocking centres to the nearest open centre, stored negative
        for (int j = wj0; j < wj1; j++)
            for (int i = wi0; i < wi1; i++)
                squared[i + j * width] = solid(grid, i, j, minHeight, porousSolid) ? INF : 0f;
        transform2d(wi0, wj0, wi1, wj1);
        for (int j = rj0; j < rj1; j++)
            for (int i = ri0; i < ri1; i++) {
                int k = i + j * width;
                if (distance[k] != 0f) continue;
                float q = squared[k];
                float v = q >= INF ? -FAR : -((float) Math.sqrt(q) - 0.5f) * c;
                distance[k] = capped && v < -top ? -top : v;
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

    private void transform2d(int i0, int j0, int i1, int j1) {
        int h = j1 - j0, w = i1 - i0;
        for (int i = i0; i < i1; i++) {
            for (int j = 0; j < h; j++) f[j] = squared[i + (j + j0) * width];
            transform1d(h);
            for (int j = 0; j < h; j++) squared[i + (j + j0) * width] = d[j];
        }
        for (int j = j0; j < j1; j++) {
            int row = j * width + i0;
            System.arraycopy(squared, row, f, 0, w);
            transform1d(w);
            System.arraycopy(d, 0, squared, row, w);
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
