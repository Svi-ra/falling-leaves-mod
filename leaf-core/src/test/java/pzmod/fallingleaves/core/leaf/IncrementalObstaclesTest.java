package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * DECISIONS D36: refreshing only around changed rectangles ({@link LeafSim#markObstacles} +
 * {@link LeafSim#refreshObstacles}) gives exactly the floors, distances and shelter of a full recompute — after
 * edits, after scrolls, and both mixed — and costs a fraction of it for one chunk.
 */
class IncrementalObstaclesTest {
    private static final float CELL = 0.125f;

    private static void scatter(ObstacleGrid g, Random r, float size, int n) {
        for (int k = 0; k < n; k++) {
            float x = r.nextFloat() * (size - 8), y = r.nextFloat() * (size - 8);
            switch (r.nextInt(4)) {
                case 0 -> g.fillRect(x, y, x + 1 + r.nextFloat() * 6, y + CELL, 3f, 0f, ObstacleGrid.SURFACE_WALL);
                case 1 -> g.fillRect(x, y, x + CELL, y + 1 + r.nextFloat() * 6, 1.2f, 0.6f, ObstacleGrid.SURFACE_FENCE);
                case 2 -> g.fillRect(x, y, x + 4, y + 0.25f, 0.15f, 1f, ObstacleGrid.SURFACE_CURB);
                default -> g.fillRect(x, y, x + 2, y + 3, 1.4f, 0f, ObstacleGrid.SURFACE_VEHICLE);
            }
        }
    }

    /** {@code inc} has the same derived fields as a sim built from scratch over a copy of its grid. */
    private static void assertSameAsFull(LeafSim inc, ObstacleGrid g, String when) {
        ObstacleGrid copy = new ObstacleGrid(g.width, g.height, g.cell);
        copy.copyFrom(g);
        LeafSim full = new LeafSim(copy, new LeafParams(), 16, 1);
        for (int j = 0; j < g.height; j++)
            for (int i = 0; i < g.width; i++) {
                assertEquals(full.deposit.base(i, j), inc.deposit.base(i, j), 0f, when + ": base at " + i + "," + j);
                assertEquals(full.sdf().at(i, j), inc.sdf().at(i, j), 1e-5f, when + ": sdf at " + i + "," + j);
                assertEquals(full.shelter.at(i, j), inc.shelter.at(i, j), 1e-5f, when + ": shelter at " + i + "," + j);
            }
    }

    @Test
    void editsMatchAFullRecompute() {
        int n = 160;
        ObstacleGrid g = new ObstacleGrid(n, n, CELL);
        Random r = new Random(3);
        scatter(g, r, n * CELL, 25);
        LeafSim sim = new LeafSim(g, new LeafParams(), 16, 1);
        for (int round = 0; round < 6; round++) {
            for (int e = 0; e < 3; e++) {
                // a "chunk" of 64 × 64 subcells rescanned: cleared and filled anew
                int i0 = r.nextInt(n - 64), j0 = r.nextInt(n - 64);
                for (int j = j0; j < j0 + 64; j++)
                    for (int i = i0; i < i0 + 64; i++) g.set(i, j, 0f, 1f, ObstacleGrid.SURFACE_GROUND);
                float x = i0 * CELL, y = j0 * CELL;
                g.fillRect(x + 1, y + 1, x + 1 + r.nextFloat() * 6, y + 1.125f, 3f, 0f, ObstacleGrid.SURFACE_WALL);
                g.fillRect(x + 2, y + 3, x + 6, y + 3.25f, 0.15f, 1f, ObstacleGrid.SURFACE_CURB);
                sim.markObstacles(i0, j0, i0 + 64, j0 + 64);
            }
            sim.refreshObstacles();
            assertEquals(0, sim.pendingObstacles());
            assertSameAsFull(sim, g, "round " + round);
        }
    }

    @Test
    void scrollsMatchAFullRecompute() {
        int n = 160;
        ObstacleGrid g = new ObstacleGrid(n, n, CELL);
        Random r = new Random(11);
        scatter(g, r, n * CELL, 30);
        LeafSim sim = new LeafSim(g, new LeafParams(), 16, 1);
        int[][] moves = {{64, 0}, {0, -64}, {-64, 64}, {13, 0}, {0, 7}};
        for (int[] m : moves) {
            sim.scroll(m[0], m[1]);
            // the strip that scrolled in gets something, as the region's chunk scan would put there
            int i0 = m[0] > 0 ? n - m[0] : 0, i1 = m[0] > 0 ? n : -m[0];
            if (m[0] != 0) {
                g.fillRect(i0 * CELL, 2f, i0 * CELL + 0.125f, 12f, 3f, 0f, ObstacleGrid.SURFACE_WALL);
                sim.markObstacles(i0, 0, i1, n);
            }
            sim.refreshObstacles();
            assertSameAsFull(sim, g, "after scroll " + m[0] + "," + m[1]);
        }
    }

    @Test
    void piecesOverFramesMatchAFullRecompute() {
        int n = 512;
        ObstacleGrid g = new ObstacleGrid(n, n, CELL);
        Random r = new Random(17);
        scatter(g, r, n * CELL, 40);
        LeafSim sim = new LeafSim(g, new LeafParams(), 16, 1);
        // changes only inside the two marked rectangles
        g.fillRect(12 * CELL, 25 * CELL, 140 * CELL, 26 * CELL, 3f, 0f, ObstacleGrid.SURFACE_WALL);
        g.fillRect(100 * CELL, 20 * CELL, 101 * CELL, 90 * CELL, 1.2f, 0.6f, ObstacleGrid.SURFACE_FENCE);
        g.fillRect(310 * CELL, 340 * CELL, 380 * CELL, 345 * CELL, 0f, 1f, ObstacleGrid.SURFACE_GROUND);
        sim.markObstacles(10, 20, 150, 90); // wider and taller than a piece
        sim.markObstacles(300, 330, 390, 400);
        int calls = 0;
        while (sim.pendingObstacles() > 0) {
            sim.refreshObstacles(0L); // one piece a call
            calls++;
            assertTrue(calls < 100, "pieces never end");
        }
        assertTrue(calls > 2, "worked in pieces: " + calls);
        assertSameAsFull(sim, g, "after " + calls + " pieces");
        sim.scroll(64, 0);
        while (sim.pendingObstacles() > 0) sim.refreshObstacles(0L);
        assertSameAsFull(sim, g, "after a scroll in pieces");
    }

    /** The region is 512 × 512 subcells; one rescanned chunk must cost much less than the whole (was 15–28 ms). */
    @Test
    void oneChunkIsCheap() {
        int n = 512;
        ObstacleGrid g = new ObstacleGrid(n, n, CELL);
        scatter(g, new Random(5), n * CELL, 120);
        LeafSim sim = new LeafSim(g, new LeafParams(), 16, 1);
        for (int w = 0; w < 5; w++) {
            sim.obstaclesChanged();
            sim.markObstacles(192, 192, 256, 256);
            sim.refreshObstacles();
        }
        long t0 = System.nanoTime();
        for (int k = 0; k < 10; k++) sim.obstaclesChanged();
        double full = (System.nanoTime() - t0) / 10e6;
        t0 = System.nanoTime();
        for (int k = 0; k < 10; k++) {
            sim.markObstacles(192, 192, 256, 256);
            sim.refreshObstacles();
        }
        double one = (System.nanoTime() - t0) / 10e6;
        t0 = System.nanoTime();
        for (int k = 0; k < 10; k++) {
            sim.scroll(64, 0);
            sim.refreshObstacles();
            sim.scroll(-64, 0);
            sim.refreshObstacles();
        }
        double scroll = (System.nanoTime() - t0) / 20e6;
        // spread over frames: the longest single piece
        double worst = 0;
        for (int k = 0; k < 4; k++) {
            sim.scroll(64, 0);
            for (int i = 0; i < 8; i++) sim.markObstacles(448, i * 64, 512, i * 64 + 64); // the strip's chunks scanned
            while (sim.pendingObstacles() > 0) {
                long p0 = System.nanoTime();
                sim.refreshObstacles(0L);
                worst = Math.max(worst, (System.nanoTime() - p0) / 1e6);
            }
            sim.scroll(-64, 0);
            sim.refreshObstacles();
        }
        System.out.printf("region 512x512: full refresh %.2f ms, one chunk %.2f ms, scroll + seams %.2f ms, worst piece %.2f ms%n",
                full, one, scroll, worst);
        assertTrue(one < full / 3, "one chunk " + one + " ms vs full " + full + " ms");
        assertTrue(worst < full / 3, "worst piece " + worst + " ms vs full " + full + " ms");
    }
}
