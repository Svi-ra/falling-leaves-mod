package pzmod.fallingleaves.core.collide;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class GridShiftTest {
    @Test
    void movesEveryCellLikeALoopOverTheCells() {
        int w = 13, h = 9;
        for (int dj = -h - 1; dj <= h + 1; dj++)
            for (int di = -w - 1; di <= w + 1; di++) {
                float[] f = new float[w * h];
                char[] c = new char[w * h];
                byte[] b = new byte[w * h];
                for (int k = 0; k < f.length; k++) f[k] = c[k] = (char) (b[k] = (byte) (k + 1));
                GridShift.shift(f, w, h, di, dj, -5f);
                GridShift.shift(c, w, h, di, dj);
                GridShift.shift(b, w, h, di, dj);
                for (int j = 0; j < h; j++)
                    for (int i = 0; i < w; i++) {
                        int si = i + di, sj = j + dj, k = i + j * w;
                        boolean in = si >= 0 && sj >= 0 && si < w && sj < h;
                        int want = in ? si + sj * w + 1 : 0;
                        String at = "shift " + di + "," + dj + " cell " + i + "," + j;
                        assertEquals(in ? want : -5f, f[k], at);
                        assertEquals(want, c[k], at);
                        assertEquals(want, b[k], at);
                    }
            }
    }
}
