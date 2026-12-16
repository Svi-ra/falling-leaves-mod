package pzmod.fallingleaves.core.deposit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** Stage 7: the warm start covers the ground under trees, gathers leaves at walls and agrees across chunk borders. */
class WarmStartTest {
    private static final float CELL = 0.125f;
    private static final float LAYER = 0.0006f;
    private static final int N = 128; // 16 m

    private static ObstacleGrid scene() {
        ObstacleGrid g = new ObstacleGrid(N, N, CELL);
        g.fillRect(10f, 2f, 10.25f, 14f, 3f, 0f, ObstacleGrid.SURFACE_WALL); // wall at x = 10 m
        return g;
    }

    private static DepositGrid grid(ObstacleGrid g, ShelterMap[] shelter) {
        DepositGrid d = new DepositGrid(N, N, CELL, LAYER, 5);
        d.setBase(g);
        ShelterMap s = new ShelterMap(N, N);
        s.compute(d, 1.5f, 0.03f);
        shelter[0] = s;
        return d;
    }

    @Test
    void sameLeavesWhetherLaidWholeOrChunkByChunk() {
        ObstacleGrid g = scene();
        ShelterMap[] sh = new ShelterMap[1];
        DepositGrid whole = grid(g, sh), parts = grid(g, new ShelterMap[1]);
        WarmStart w = new WarmStart();
        w.maxHops = 0; // layer growth looks at neighbours, which depend on the order; the landing spots must not
        int all = w.layTree(whole, sh[0], 0, 0, N, N, 64f, 60f, 5000, 100, 150, 0f, 42);
        int sum = 0;
        for (int by = 0; by < 2; by++)
            for (int bx = 0; bx < 2; bx++) sum += w.layTree(parts, sh[0], bx * 64, by * 64, 64, 64, 64f, 60f, 5000, 100, 150, 0f, 42);
        assertEquals(all, sum);
        for (int j = 0; j < N; j++)
            for (int i = 0; i < N; i++) assertEquals(whole.count(i, j), parts.count(i, j), "subcell " + i + "," + j);
    }

    @Test
    void leavesLieUnderTheCrownAndGatherAtTheWall() {
        ObstacleGrid g = scene();
        ShelterMap[] sh = new ShelterMap[1];
        DepositGrid d = grid(g, sh);
        WarmStart w = new WarmStart();
        int laid = w.layTree(d, sh[0], 0, 0, N, N, 60f, 64f, 20000, 0, 255, 0.5f, 7); // trunk 2.5 m west of the wall
        assertTrue(laid > 18000, "most land inside: " + laid);
        assertEquals(laid, d.total());
        for (int j = 0; j < N; j++)
            for (int i = 80; i < 82; i++) assertEquals(0, d.count(i, j), "nothing on the wall");
        // per subcell: the strip at the wall's foot vs open ground at the same distance from the trunk
        float foot = mean(d, 77, 80, 52, 76), open = mean(d, 40, 43, 52, 76);
        assertTrue(foot > 2f * open, "leaves gather at the wall: foot " + foot + " vs open " + open);
        // nothing beyond the reach of the crown, drift and walk
        float reach = w.crown + w.drift + w.climb + w.maxHops + 2;
        for (int j = 0; j < N; j++)
            for (int i = 0; i < N; i++)
                if (d.count(i, j) > 0) assertTrue(Math.hypot(i + 0.5 - 60, j + 0.5 - 64) <= reach, "subcell " + i + "," + j);
    }

    @Test
    void sameSeedSameCarpet() {
        ObstacleGrid g = scene();
        ShelterMap[] a = new ShelterMap[1], b = new ShelterMap[1];
        DepositGrid x = grid(g, a), y = grid(g, b);
        new WarmStart().layTree(x, a[0], 0, 0, N, N, 30f, 30f, 3000, 0, 50, 0f, 11);
        new WarmStart().layTree(y, b[0], 0, 0, N, N, 30f, 30f, 3000, 0, 50, 0f, 11);
        for (int j = 0; j < N; j++)
            for (int i = 0; i < N; i++) assertEquals(x.count(i, j), y.count(i, j));
    }

    private static float mean(DepositGrid d, int i0, int i1, int j0, int j1) {
        long s = 0;
        int n = 0;
        for (int j = j0; j < j1; j++)
            for (int i = i0; i < i1; i++) {
                s += d.count(i, j);
                n++;
            }
        return s / (float) n;
    }
}
