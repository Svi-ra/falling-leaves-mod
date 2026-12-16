package pzmod.fallingleaves.core.deposit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** Stage 3 invariants of {@link DepositGrid}: counts are conserved, piles keep the angle of repose, walls carry none. */
class DepositGridTest {
    private static final float CELL = 0.125f;
    private static final float LAYER = 0.0006f;
    private static final float SLOPE = (float) Math.tan(Math.toRadians(40));
    private static final DepositGrid.Spill NO_SPILL = (i, j, ti, tj, n) -> 0;

    @Test
    void pileSlumpsToTheAngleOfReposeAndKeepsItsLeaves() {
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        DepositGrid d = new DepositGrid(64, 64, CELL, LAYER, 1);
        d.setBase(g);
        for (int k = 0; k < 20000; k++) assertTrue(d.add(32, 32, k & 7, 0f));
        for (int pass = 0; pass < 400; pass++) d.relax(SLOPE, 0.4f, NO_SPILL);
        assertEquals(20000, d.total());
        long sum = 0;
        float steepest = 0f;
        for (int j = 0; j < 64; j++)
            for (int i = 0; i < 64; i++) {
                sum += d.count(i, j);
                for (int dj = -1; dj <= 1; dj++)
                    for (int di = -1; di <= 1; di++) {
                        int ni = i + di, nj = j + dj;
                        if ((di | dj) == 0 || !d.inside(ni, nj)) continue;
                        float run = ((di & dj) != 0 ? 1.41421356f : 1f) * CELL;
                        steepest = Math.max(steepest, (d.surface(i, j) - d.surface(ni, nj)) / run);
                    }
            }
        assertEquals(20000, sum);
        // one leaf of rounding on top of the repose slope
        assertTrue(steepest <= SLOPE + 2f * LAYER / CELL, "steepest slope " + steepest + " vs tan(40°) " + SLOPE);
        assertTrue(steepest > 0.7f * SLOPE, "a pile, not a flat sheet: steepest " + steepest);
        float peak = d.surface(32, 32);
        assertTrue(peak > 0.15f && peak < 12f, "pile height " + peak);
    }

    @Test
    void wallsCarryNoLeavesAndStopTheSlump() {
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        g.fillRect(4f, 0f, 4.125f, 8f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // wall at column 32
        DepositGrid d = new DepositGrid(64, 64, CELL, LAYER, 1);
        d.setBase(g);
        assertFalse(d.hasFloor(32, 10));
        assertFalse(d.add(32, 10, 0, 0f));
        for (int k = 0; k < 5000; k++) d.add(31, 32, 0, 0f);
        for (int pass = 0; pass < 300; pass++) d.relax(SLOPE, 0.4f, NO_SPILL);
        for (int j = 0; j < 64; j++) {
            assertEquals(0, d.count(32, j), "leaves on the wall");
            assertEquals(0, d.count(33, j), "leaves crossed the wall");
        }
        assertEquals(5000, d.total());
    }

    @Test
    void roofEdgeSpillsInsteadOfJumping() {
        ObstacleGrid g = new ObstacleGrid(32, 32, CELL);
        g.fillRect(0f, 0f, 2f, 4f, 3f, 0f, ObstacleGrid.SURFACE_ROOF); // roof: columns 0..15
        DepositGrid d = new DepositGrid(32, 32, CELL, LAYER, 1);
        d.setBase(g);
        d.add(15, 10, 3, 0.5f);
        int[] spilled = new int[1];
        d.relax(SLOPE, 0.4f, (i, j, ti, tj, n) -> {
            assertEquals(15, i);
            assertTrue(ti == 16, "falls east off the roof");
            spilled[0] += n;
            return n;
        });
        assertEquals(1, spilled[0]);
        assertEquals(0, d.total());
        assertEquals(0, d.count(16, 10), "did not jump down by itself");
    }

    @Test
    void curbStepMovesLeavesDownWithoutSpilling() {
        ObstacleGrid g = new ObstacleGrid(32, 32, CELL);
        g.fillRect(2f, 0f, 4f, 4f, 0.15f, 1f, ObstacleGrid.SURFACE_CURB); // raised from column 16
        DepositGrid d = new DepositGrid(32, 32, CELL, LAYER, 1);
        d.setBase(g);
        d.add(16, 10, 0, 0f);
        d.relax(SLOPE, 0.4f, (i, j, ti, tj, n) -> { throw new AssertionError("a curb is no cliff"); });
        assertEquals(1, d.total());
        assertEquals(0, d.count(16, 10), "the edge leaf rolls down the 0.15 m step");
    }

    @Test
    void wetnessSoaksAndDries() {
        ObstacleGrid g = new ObstacleGrid(16, 16, CELL);
        DepositGrid d = new DepositGrid(16, 16, CELL, LAYER, 1);
        d.setBase(g);
        d.add(3, 3, 0, 0f);
        for (int k = 0; k < 100; k++) d.relaxWetness(1f, 0.1f, 0.001f);
        assertTrue(d.wetness(3, 3) > 0.95f, "soaked " + d.wetness(3, 3));
        for (int k = 0; k < 100; k++) d.relaxWetness(0f, 0.1f, 0.001f);
        float w = d.wetness(3, 3);
        assertTrue(w < 0.95f && w > 0.8f, "dries slowly (stochastic rounding keeps the slow rate): " + w);
    }

    @Test
    void stampsMarkExactlyTheTilesThatChanged() {
        ObstacleGrid g = new ObstacleGrid(32, 32, CELL);
        DepositGrid d = new DepositGrid(32, 32, CELL, LAYER, 3);
        d.setBase(g);
        int a = d.tileStamp(0, 0), b = d.tileStamp(1, 0);
        assertTrue(d.add(3, 3, 5, 0f));
        assertTrue(d.tileStamp(0, 0) != a, "add stamps its tile");
        assertEquals(b, d.tileStamp(1, 0), "a neighbour tile keeps its stamp");
        int a2 = d.tileStamp(0, 0);
        d.relax(SLOPE, 0.4f, NO_SPILL);
        assertEquals(a2, d.tileStamp(0, 0), "one leaf does not slide: nothing changed");
        assertEquals(1, d.remove(3, 3, 1));
        assertTrue(d.tileStamp(0, 0) != a2, "remove stamps its tile");
        int c = d.tileStamp(2, 2);
        d.shift(8, 0);
        assertTrue(d.tileStamp(2, 2) != c, "a scroll moves every tile's contents");
    }

    @Test
    void leavesRotByHalfLifeFasterWhenWetAndTurnBrown() {
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        DepositGrid dry = new DepositGrid(64, 64, CELL, LAYER, 5), wet = new DepositGrid(64, 64, CELL, LAYER, 6);
        dry.setBase(g);
        wet.setBase(g);
        for (int j = 0; j < 40; j++)
            for (int i = 0; i < 40; i++)
                for (int k = 0; k < 10; k++) {
                    dry.add(i, j, 0, 0f);
                    wet.add(i, j, 0, 1f);
                }
        long n = dry.total();
        float ln2 = (float) Math.log(2);
        // one half-life in four steps: exact composition
        long removed = 0;
        for (int s = 0; s < 4; s++) removed += dry.age(ln2 / 4, 3f, 255f / 8);
        assertEquals(n - dry.total(), removed);
        assertEquals(0.5, dry.total() / (double) n, 0.02, "half left after one half-life");
        wet.age(ln2, 3f, 0f);
        assertEquals(0.125, wet.total() / (double) n, 0.02, "wet: three half-lives");
        assertEquals(128, dry.colour(5, 5), 12, "half way to brown");
        dry.age(0f, 3f, 300f);
        assertEquals(255, dry.colour(5, 5), "brown at most");
        int st = dry.tileStamp(0, 0);
        dry.age(0f, 3f, 0f);
        assertEquals(st, dry.tileStamp(0, 0), "nothing changed: same stamp");
    }

    @Test
    void rakeGathersLeavesOfOnePlaneIntoAPile() {
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        g.fillRect(0f, 6f, 8f, 8f, 0.15f, 0f, ObstacleGrid.SURFACE_CURB); // raised strip, rows 48..63
        g.fillRect(5f, 0f, 5.125f, 4f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // wall at column 40, rows 0..31
        DepositGrid d = new DepositGrid(64, 64, CELL, LAYER, 3);
        d.setBase(g);
        for (int j = 0; j < 64; j++)
            for (int i = 0; i < 64; i++)
                if (d.hasFloor(i, j)) d.add(i, j, (i + j) & 7, (i & 1) == 0 ? 1f : 0f);
        long before = d.total();
        int raised = 0;
        for (int j = 48; j < 64; j++) for (int i = 0; i < 64; i++) raised += d.count(i, j);
        // a 3 × 3 m rake around (2.5, 2.5) m reaching into the raised strip
        long moved = d.gather(8, 8, 31, 55, 20, 20, 3f, 0.03f);
        assertEquals(before, d.total(), "raking keeps every leaf");
        int pile = 0, left = 0, strip = 0;
        for (int j = 0; j < 64; j++)
            for (int i = 0; i < 64; i++) {
                int di = i - 20, dj = j - 20;
                boolean inRect = i >= 8 && i <= 31 && j >= 8 && j <= 55;
                if (j >= 48) strip += d.count(i, j);
                else if (di * di + dj * dj <= 9) pile += d.count(i, j);
                else if (inRect) left += d.count(i, j);
            }
        assertEquals(0, left, "the raked ground is bare");
        assertEquals(raised, strip, "other planes untouched");
        assertEquals(24 * 40 - 29, moved, "every ground leaf outside the disc moved");
        assertEquals(24 * 40, pile, "they all lie in the disc");
        assertEquals(0, d.gather(8, 8, 31, 55, 20, 20, 3f, 0.03f), "a second pass finds nothing");
        assertEquals(0, d.gather(0, 0, 63, 63, 40, 10, 3f, 0.03f), "no pile on a wall");
    }
}
