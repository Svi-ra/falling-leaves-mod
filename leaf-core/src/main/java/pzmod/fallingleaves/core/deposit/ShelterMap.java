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
        if (d.width != width || d.height != height)
            throw new IllegalArgumentException("deposit " + d.width + "x" + d.height + " vs shelter " + width + "x" + height);
        float inv = d.cell / radius;
        int far = (int) Math.ceil(radius / d.cell) + 2;
        float[] base = d.baseArray();
        float[] out = shelter;
        int[] st = steps;
        Arrays.fill(out, 0f);
        for (int r = 0; r < 8; r++) {
            int di = DI[r], dj = DJ[r], dk = di + dj * width;
            float unit = r < 4 ? inv : inv * 1.41421356f;
            for (int jj = 0; jj < height; jj++) {
                int j = dj > 0 ? height - 1 - jj : jj; // the next subcell along the direction is done first
                boolean rowOut = j + dj < 0 || j + dj >= height;
                for (int ii = 0; ii < width; ii++) {
                    int i = di > 0 ? width - 1 - ii : ii;
                    int k = i + j * width;
                    int n;
                    if (rowOut || i + di < 0 || i + di >= width) {
                        n = far;
                    } else {
                        int nk = k + dk;
                        // NO_FLOOR is +inf: rising into a wall is a barrier, wall to wall (NaN) is not
                        n = base[nk] - base[k] > step ? 1 : Math.min(far, st[nk] + 1);
                    }
                    st[k] = n;
                    float w = 1f - n * unit;
                    if (w > 0f) out[k] += w;
                }
            }
        }
        for (int k = 0; k < out.length; k++)
            out[k] = base[k] == DepositGrid.NO_FLOOR ? 0f : Math.min(1f, out[k] / FULL);
    }

    /** Shelter of subcell {@code (i, j)}, 0..1 (0 outside the grid and on walls). */
    public float at(int i, int j) {
        if (i < 0 || j < 0 || i >= width || j >= height) return 0f;
        return shelter[i + j * width];
    }
}
