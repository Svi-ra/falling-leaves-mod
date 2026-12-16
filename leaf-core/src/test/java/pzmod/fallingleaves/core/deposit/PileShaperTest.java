package pzmod.fallingleaves.core.deposit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** D34: raked piles keep every leaf and take the shape of the ground around them. */
class PileShaperTest {
    private static final float CELL = 0.125f;
    private static final float LAYER = 0.0006f;
    private static final float BULK = 4f;
    private static final float SLOPE = (float) Math.tan(Math.toRadians(35));
    private static final int N = 64;
    private static final int C = 32;
    private static final int LEAVES = 6000;

    private static DepositGrid grid(ObstacleGrid g) {
        DepositGrid d = new DepositGrid(N, N, CELL, LAYER, 7);
        d.setBase(g);
        return d;
    }

    /** Spreads {@code n} leaves over the floor of rows 0..7 (the raked area), colours 0..3, half of them wet. */
    private static void litter(DepositGrid d, int n) {
        int k = 0;
        while (k < n)
            for (int i = 0; i < N && k < n; i++)
                for (int j = 0; j < 8 && k < n; j++)
                    if (d.add(i, j, k & 3, (k & 1) == 0 ? 1f : 0f)) k++;
    }

    private static float thick(DepositGrid d, int i, int j) {
        return d.count(i, j) * LAYER * BULK;
    }

    private static PileShaper rake(DepositGrid d, int ci, int cj) {
        PileShaper p = new PileShaper(24, 1);
        assertEquals(LEAVES, p.take(d, 0, 0, N - 1, 7, 0f, 0.03f));
        assertEquals(LEAVES, p.place(d, ci, cj, SLOPE, BULK, 0.2f));
        assertEquals(0, p.held());
        assertEquals(LEAVES, d.total(), "raking keeps every leaf");
        for (int i = 0; i < N; i++) for (int j = 0; j < 8; j++) if (Math.abs(i - ci) + Math.abs(j - cj) > 30) assertEquals(0, d.count(i, j));
        return p;
    }

    @Test
    void openGroundGivesACone() {
        DepositGrid d = grid(new ObstacleGrid(N, N, CELL));
        litter(d, LEAVES);
        PileShaper p = rake(d, C, C);
        // highest in the middle, falling off at the slope on every side
        float apex = thick(d, C, C);
        assertTrue(Math.abs(apex - p.lastApex) < 0.01f, "apex " + apex + " vs " + p.lastApex);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, -1}, {1, -1}, {-1, 1}};
        float[] reach = new float[dirs.length];
        for (int k = 0; k < dirs.length; k++) {
            float prev = apex;
            int s = 1;
            for (; s < 30; s++) {
                float t = thick(d, C + s * dirs[k][0], C + s * dirs[k][1]);
                assertTrue(t <= prev + LAYER * BULK, "monotone along " + k);
                prev = t;
                if (t == 0f) break;
            }
            reach[k] = s * (float) Math.hypot(dirs[k][0], dirs[k][1]) * CELL;
        }
        float min = Float.MAX_VALUE, max = 0f;
        for (float r : reach) {
            min = Math.min(min, r);
            max = Math.max(max, r);
        }
        assertTrue(max / min < 1.25f, "round footprint: radius " + min + ".." + max);
        // cone volume with this slope: V = π/3 · r³ · tan → r and apex match
        double vol = LEAVES * LAYER * BULK * CELL * CELL;
        double r = Math.cbrt(3 * vol / (Math.PI * SLOPE));
        assertTrue(Math.abs(apex - r * SLOPE) / (r * SLOPE) < 0.15, "apex " + apex + " vs cone " + r * SLOPE);
        float sideSlope = (thick(d, C + 2, C) - thick(d, C + 5, C)) / (3 * CELL);
        assertTrue(Math.abs(sideSlope - SLOPE) < 0.12f, "flank slope " + sideSlope);
    }

    @Test
    void aWallMakesAHalfConeAndACornerAQuarterCone() {
        DepositGrid open = grid(new ObstacleGrid(N, N, CELL));
        litter(open, LEAVES);
        float apexOpen = rake(open, C, C).lastApex;

        ObstacleGrid gw = new ObstacleGrid(N, N, CELL);
        gw.fillRect((C + 1) * CELL, 1f, (C + 2) * CELL, 8f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // wall column C+1, rows 8..63
        DepositGrid wall = grid(gw);
        litter(wall, LEAVES);
        float apexWall = rake(wall, C, C).lastApex;
        for (int j = 8; j < N; j++)
            for (int i = C + 1; i < N; i++) assertEquals(0, wall.count(i, j), "behind the wall " + i + "," + j);
        assertTrue(wall.count(C, C) > 0 && thick(wall, C, C) >= thick(wall, C - 3, C), "leans on the wall");

        ObstacleGrid gc = new ObstacleGrid(N, N, CELL);
        gc.fillRect((C + 1) * CELL, 1f, (C + 2) * CELL, 8f, 2f, 0f, ObstacleGrid.SURFACE_WALL);
        gc.fillRect(0f, (C + 1) * CELL, (C + 2) * CELL, (C + 2) * CELL, 2f, 0f, ObstacleGrid.SURFACE_WALL); // row C+1
        DepositGrid corner = grid(gc);
        litter(corner, LEAVES);
        float apexCorner = rake(corner, C, C).lastApex;
        for (int j = C + 1; j < N; j++) for (int i = 0; i < N; i++) assertEquals(0, corner.count(i, j));

        // same volume on half / a quarter of the ground: 2^(1/3) and 4^(1/3) times as high
        assertTrue(apexWall / apexOpen > 1.15f && apexWall / apexOpen < 1.4f, "half cone " + apexWall + " vs " + apexOpen);
        assertTrue(apexCorner / apexOpen > 1.4f && apexCorner / apexOpen < 1.8f, "quarter cone " + apexCorner + " vs " + apexOpen);
    }

    @Test
    void aPileDrapesOverACurbAndStopsAtARaisedEdge() {
        ObstacleGrid g = new ObstacleGrid(N, N, CELL);
        g.fillRect((C + 3) * CELL, 1f, 8f, 8f, 0.15f, 0f, ObstacleGrid.SURFACE_CURB); // curb from column C+3 on
        g.fillRect(0f, 1f, (C - 3) * CELL, 8f, 0.6f, 0f, ObstacleGrid.SURFACE_ROOF); // raised up to column C-4
        DepositGrid d = grid(g);
        litter(d, LEAVES);
        rake(d, C, C);
        assertTrue(d.count(C + 3, C) > 0, "over the curb");
        float surfLow = d.base(C + 2, C) + thick(d, C + 2, C), surfHigh = d.base(C + 3, C) + thick(d, C + 3, C);
        assertTrue(Math.abs(surfHigh - surfLow) < 2 * SLOPE * CELL, "one surface across the curb: " + surfLow + " / " + surfHigh);
        assertTrue(thick(d, C + 3, C) < thick(d, C + 2, C), "thinner on the higher floor");
        for (int j = 8; j < N; j++) for (int i = 0; i < C - 3; i++) assertEquals(0, d.count(i, j), "on the raised floor " + i);
    }

    @Test
    void anotherStrokeGrowsThePileAndColoursAreKept() {
        DepositGrid d = grid(new ObstacleGrid(N, N, CELL));
        litter(d, LEAVES);
        long[] before = new long[4];
        for (int j = 0; j < 8; j++) for (int i = 0; i < N; i++) before[d.colour(i, j)] += d.count(i, j);
        float first = rake(d, C, C).lastApex;
        // colours drawn from the raked mix: every colour still present
        int[] seen = new int[4];
        for (int j = 0; j < N; j++) for (int i = 0; i < N; i++) if (d.count(i, j) > 0) seen[d.colour(i, j)]++;
        for (int c = 0; c < 4; c++) assertTrue(seen[c] > 0, "colour " + c);
        litter(d, LEAVES);
        PileShaper p = new PileShaper(24, 2);
        p.take(d, 0, 0, N - 1, 7, 0f, 0.03f);
        p.place(d, C, C, SLOPE, BULK, 0.2f);
        assertEquals(2L * LEAVES, d.total());
        float second = d.count(C, C) * LAYER * BULK;
        assertTrue(second > first * 1.15f, "the pile grew: " + first + " -> " + second);
        assertEquals(0, p.place(d, C, C, SLOPE, BULK, 0.2f), "nothing held");
    }

    @Test
    void aSackTakesFromThePileFirstAndEmptiesIntoANewPile() {
        DepositGrid d = grid(new ObstacleGrid(N, N, CELL));
        litter(d, LEAVES);
        rake(d, C, C);
        int apexBefore = d.count(C, C);
        long around = PileShaper.countOn(d, C - 12, C - 12, C + 12, C + 12, 0f, 0.2f);
        assertEquals(LEAVES, around);
        PileShaper p = new PileShaper(24, 3);
        assertEquals(1000, p.takeUpTo(d, C - 12, C - 12, C + 12, C + 12, 0f, 0.2f, 1000));
        assertEquals(LEAVES - 1000, d.total());
        assertTrue(d.count(C, C) < apexBefore, "the top of the pile went first");
        long sum = 0;
        for (int k = 0; k < 4; k++) sum += p.heldOf(k);
        assertEquals(1000, sum, "colours of what was taken");
        float wet = p.heldWetness();
        p.discard();
        assertEquals(0, p.held());
        // out of the sack: same number back, as a pile at another place
        p.hold(2, 600, wet);
        p.hold(3, 400, wet);
        assertEquals(1000, p.place(d, 12, 40, SLOPE, BULK, 0.2f));
        assertEquals(LEAVES, d.total());
        assertTrue(d.count(12, 40) > 0);
    }
}
