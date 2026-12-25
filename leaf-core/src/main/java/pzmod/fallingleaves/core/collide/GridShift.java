package pzmod.fallingleaves.core.collide;

import java.util.Arrays;

/**
 * Moves a {@code w × h} array in place so that cell {@code (i, j)} holds what was {@code (i + di, j + dj)}; cells whose
 * source lies outside get {@code fill}. Whole rows with {@link System#arraycopy}: fast from the first call, where a
 * loop over the cells took up to 67 ms before the JVM had compiled it for good (DECISIONS D45). No allocation.
 */
public final class GridShift {
    private GridShift() {}

    public static void shift(float[] a, int w, int h, int di, int dj, float fill) {
        for (int r = 0; r < h; r++) {
            int j = dj >= 0 ? r : h - 1 - r; // never overwrites a row still to be read
            int row = j * w;
            if (move(a, w, h, di, dj, j)) Arrays.fill(a, row + gapFrom(w, di), row + gapTo(w, di), fill);
            else Arrays.fill(a, row, row + w, fill);
        }
    }

    public static void shift(char[] a, int w, int h, int di, int dj) {
        for (int r = 0; r < h; r++) {
            int j = dj >= 0 ? r : h - 1 - r;
            int row = j * w;
            if (move(a, w, h, di, dj, j)) Arrays.fill(a, row + gapFrom(w, di), row + gapTo(w, di), (char) 0);
            else Arrays.fill(a, row, row + w, (char) 0);
        }
    }

    public static void shift(byte[] a, int w, int h, int di, int dj) {
        for (int r = 0; r < h; r++) {
            int j = dj >= 0 ? r : h - 1 - r;
            int row = j * w;
            if (move(a, w, h, di, dj, j)) Arrays.fill(a, row + gapFrom(w, di), row + gapTo(w, di), (byte) 0);
            else Arrays.fill(a, row, row + w, (byte) 0);
        }
    }

    /** Copies the overlapping part of row {@code j}; false when its whole source lies outside. */
    private static boolean move(Object a, int w, int h, int di, int dj, int j) {
        int sj = j + dj, n = w - Math.abs(di);
        if (sj < 0 || sj >= h || n <= 0) return false;
        System.arraycopy(a, sj * w + Math.max(0, di), a, j * w + Math.max(0, -di), n);
        return true;
    }

    /** The columns {@code [from, to)} without a source: at the end of the row for {@code di > 0}, else at its start. */
    private static int gapFrom(int w, int di) { return di > 0 ? w - di : 0; }
    private static int gapTo(int w, int di) { return di > 0 ? w : -di; }
}
