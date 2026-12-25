package pzmod.fallingleaves.core.deposit;

import java.util.Arrays;

/**
 * How sheltered each floor subcell of a {@link DepositGrid} is, 0 (open, flat) .. 1 (against a wall, in a corner)
 * — DECISIONS D31. From every subcell with a floor, eight rays (axes and diagonals) look out to {@code radius}; a
 * ray that meets a barrier at distance {@code r} adds {@code 1 − r/radius}, and the sum over the rays divided by
 * {@link #FULL} (clamped to 1) is the shelter. A ray's barrier is its first rise of more than {@code step} (curb, the
 * foot of a raised lawn, a car body) or a subcell without floor (wall, fence); drops (roof edges) are not. A
 * straight wall gives ~1 right at its foot, ~0.7 at half a metre and fades out at {@code radius}; an inside corner
 * sees five rays blocked and stays near 1 further out.
 *
 * <p>Leaves grip harder in shelter: the wind has to be stronger to lift or push them there.
 * Recomputed with the obstacles; no allocation after construction.
 */
public final class ShelterMap {
    /** Summed ray occlusion that counts as fully sheltered (a straight wall at its foot gives ~2.7). */
    public static final float FULL = 2.5f;
    private static final int[] DI = {1, -1, 0, 0, 1, 1, -1, -1};
    private static final int[] DJ = {0, 0, 1, -1, 1, -1, 1, -1};

    public final int width;
    public final int height;
    private final float[] shelter;
    /** Scratch: per direction, subcells to the first barrier along it. */
    private final int[] steps;

    public ShelterMap(int width, int height) {
        this.width = width;
        this.height = height;
        shelter = new float[width * height];
        steps = new int[width * height];
    }

    /**
     * Recomputes from the floors of {@code d} (same size) in eight linear sweeps, one per direction: walking against
     * the direction, the distance to the first barrier is 1 where the next subcell rises by more than {@code step}
     * (or has no floor), else one more than the next subcell's. Linear in the grid size, independent of the radius.
     */
    public void compute(DepositGrid d, float radius, float step) {
        check(d);
        solve(d, radius, step, 0, 0, width, height, 0, 0, width, height);
    }

    /** Subcells around a change of the floors whose shelter can move with it. */
    public static int reach(float radius, float cellSize) {
        return (int) Math.ceil(radius / cellSize) + 3;
    }

    /**
     * After the floors changed only in {@code [i0, i1) × [j0, j1)}: recomputes the shelter within {@link #reach} of
     * that rectangle from a window widened once more — exactly what {@link #compute} gives (DECISIONS D36). No
     * allocation.
     */
    public void update(DepositGrid d, float radius, float step, int i0, int j0, int i1, int j1) {
        check(d);
        int m = reach(radius, d.cell);
        int ri0 = Math.max(0, i0 - m), rj0 = Math.max(0, j0 - m);
        int ri1 = Math.min(width, i1 + m), rj1 = Math.min(height, j1 + m);
        if (ri0 >= ri1 || rj0 >= rj1) return;
        solve(d, radius, step, Math.max(0, ri0 - m), Math.max(0, rj0 - m), Math.min(width, ri1 + m),
                Math.min(height, rj1 + m), ri0, rj0, ri1, rj1);
    }

    /** Moves the shelter with the grid (window scrolled by {@code (di, dj)}); what scrolled in is 0. No allocation. */
    public void shift(int di, int dj) {
        if (di == 0 && dj == 0) return;
        boolean fwdJ = dj >= 0, fwdI = di >= 0;
        for (int jj = 0; jj < height; jj++) {
            int j = fwdJ ? jj : height - 1 - jj, sj = j + dj;
            for (int ii = 0; ii < width; ii++) {
                int i = fwdI ? ii : width - 1 - ii, si = i + di;
                shelter[i + j * width] = si < 0 || sj < 0 || si >= width || sj >= height ? 0f : shelter[si + sj * width];
            }
        }
    }

    private void check(DepositGrid d) {
        if (d.width != width || d.height != height)
            throw new IllegalArgumentException("deposit " + d.width + "x" + d.height + " vs shelter " + width + "x" + height);
    }

    /**
     * Eight linear sweeps over the window {@code [wi0, wi1) × [wj0, wj1)}, one per direction: walking against the
     * direction, the distance to the first barrier is 1 where the next subcell rises by more than {@code step} (or
     * has no floor), else one more than the next subcell's; the window's edge counts as open. Only
     * {@code [ri0, ri1) × [rj0, rj1)} is written. Linear in the window, independent of the radius.
     */
    private void solve(DepositGrid d, float radius, float step, int wi0, int wj0, int wi1, int wj1, int ri0, int rj0,
                       int ri1, int rj1) {
        float inv = d.cell / radius;
        int far = (int) Math.ceil(radius / d.cell) + 2;
        float[] base = d.baseArray();
        float[] out = shelter;
        int[] st = steps;
        for (int j = rj0; j < rj1; j++) Arrays.fill(out, ri0 + j * width, ri1 + j * width, 0f);
        int ww = wi1 - wi0, wh = wj1 - wj0;
        for (int r = 0; r < 8; r++) {
            int di = DI[r], dj = DJ[r], dk = di + dj * width;
            float unit = r < 4 ? inv : inv * 1.41421356f;
            for (int jj = 0; jj < wh; jj++) {
                int j = dj > 0 ? wj1 - 1 - jj : wj0 + jj; // the next subcell along the direction is done first
                boolean rowOut = j + dj < wj0 || j + dj >= wj1;
                boolean rowIn = j >= rj0 && j < rj1;
                for (int ii = 0; ii < ww; ii++) {
                    int i = di > 0 ? wi1 - 1 - ii : wi0 + ii;
                    int k = i + j * width;
                    int n;
                    if (rowOut || i + di < wi0 || i + di >= wi1) {
                        n = far;
                    } else {
                        int nk = k + dk;
                        // NO_FLOOR is +inf: rising into a wall is a barrier, wall to wall (NaN) is not
                        n = base[nk] - base[k] > step ? 1 : Math.min(far, st[nk] + 1);
                    }
                    st[k] = n;
                    if (!rowIn || i < ri0 || i >= ri1) continue;
                    float w = 1f - n * unit;
                    if (w > 0f) out[k] += w;
                }
            }
        }
        for (int j = rj0; j < rj1; j++)
            for (int i = ri0; i < ri1; i++) {
                int k = i + j * width;
                out[k] = base[k] == DepositGrid.NO_FLOOR ? 0f : Math.min(1f, out[k] / FULL);
            }
    }

    /** Shelter of subcell {@code (i, j)}, 0..1 (0 outside the grid and on walls). */
    public float at(int i, int j) {
        if (i < 0 || j < 0 || i >= width || j >= height) return 0f;
        return shelter[i + j * width];
    }
}
