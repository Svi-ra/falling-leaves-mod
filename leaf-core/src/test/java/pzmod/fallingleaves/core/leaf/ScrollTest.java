package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.wind.SnapshotExchange;
import pzmod.fallingleaves.core.wind.WindSnapshot;

/** Stage 4: the region follows the player (scroll by whole subcells) and the wind crosses threads (triple buffer). */
class ScrollTest {
    private static final float CELL = 0.125f;

    @Test
    void obstacleShiftKeepsWorldPositions() {
        for (int[] d : new int[][]{{3, 0}, {-3, 0}, {0, 5}, {0, -5}, {7, -2}, {-4, 6}}) {
            ObstacleGrid g = new ObstacleGrid(32, 24, CELL);
            g.set(10, 10, 2f, 0f, ObstacleGrid.SURFACE_WALL);
            g.set(20, 4, 0.15f, 1f, ObstacleGrid.SURFACE_CURB);
            g.shift(d[0], d[1]);
            assertEquals(2f, g.obstacleHeight(10 - d[0], 10 - d[1]), "wall after shift " + d[0] + "," + d[1]);
            boolean curbIn = g.inside(20 - d[0], 4 - d[1]);
            if (curbIn) assertEquals(ObstacleGrid.SURFACE_CURB, g.surface(20 - d[0], 4 - d[1]));
            int filled = 0;
            for (int j = 0; j < g.height; j++)
                for (int i = 0; i < g.width; i++) if (g.obstacleHeight(i, j) > 0f) filled++;
            assertEquals(curbIn ? 2 : 1, filled, "nothing duplicated by the in-place shift");
        }
    }

    @Test
    void obstacleShiftFillsOpenGround() {
        ObstacleGrid g = new ObstacleGrid(8, 8, CELL);
        for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) g.set(i, j, 1f, 0f, ObstacleGrid.SURFACE_WALL);
        g.shift(2, -3);
        for (int j = 0; j < 8; j++)
            for (int i = 0; i < 8; i++) {
                boolean in = i + 2 < 8 && j - 3 >= 0;
                assertEquals(in ? 1f : 0f, g.obstacleHeight(i, j), "subcell " + i + "," + j);
                assertEquals(in ? 0f : 1f, g.permeability(i, j));
            }
    }

    @Test
    void depositShiftCountsWhatScrolledOut() {
        ObstacleGrid g = new ObstacleGrid(32, 32, CELL);
        DepositGrid d = new DepositGrid(32, 32, CELL, 0.0006f, 1);
        d.setBase(g);
        for (int k = 0; k < 5; k++) d.add(2, 2, 3, 0.5f);
        for (int k = 0; k < 7; k++) d.add(20, 10, 4, 0f);
        long lost = d.shift(4, -3);
        assertEquals(5, lost, "the pile at (2, 2) left the grid");
        assertEquals(7, d.total());
        assertEquals(7, d.count(16, 13));
        assertEquals(4, d.colour(16, 13));
        assertEquals(7, d.tileCount(2, 1));
    }

    @Test
    void leafScrollConservesLeaves() {
        ObstacleGrid g = new ObstacleGrid(128, 128, CELL);
        LeafSim sim = new LeafSim(g, new LeafParams(), 2000, 7);
        sim.setOrigin(100f, 200f);
        for (int k = 0; k < 400; k++) sim.emit(100f + 1f + (k % 14), 200f + 1f + (k / 14) * 0.5f, 3f, 0f, 0f, 0f, k & 3, 0f);
        for (int s = 0; s < 600; s++) sim.step();
        sim.scroll(40, 0); // 5 m east: the west strip of leaves leaves the region
        assertEquals(105f, sim.originX(), 1e-4f);
        assertEquals(sim.emitted(), sim.leaves.count() + sim.deposit.total() + sim.exited());
        assertTrue(sim.exited() > 0, "some leaves scrolled out");
        for (int s = 0; s < 120; s++) sim.step();
        assertEquals(sim.emitted(), sim.leaves.count() + sim.deposit.total() + sim.exited());
    }

    /** The adapter's region is 512 × 512 subcells (64 m): obstacle refresh and chunk scroll must stay cheap. */
    @Test
    void regionRefreshAndScrollCost() {
        ObstacleGrid g = new ObstacleGrid(512, 512, CELL);
        for (int k = 0; k < 40; k++)
            g.fillRect(5 + k * 1.5f, 10 + (k % 7) * 7, 8 + k * 1.5f, 14 + (k % 7) * 7, 5f, 0f, ObstacleGrid.SURFACE_ROOF);
        LeafSim sim = new LeafSim(g, new LeafParams(), 3000, 1);
        for (int r = 0; r < 5; r++) sim.obstaclesChanged();
        long t0 = System.nanoTime();
        for (int r = 0; r < 10; r++) sim.obstaclesChanged();
        double refresh = (System.nanoTime() - t0) / 10e6;
        t0 = System.nanoTime();
        for (int r = 0; r < 10; r++) {
            sim.scroll(64, 0);
            sim.scroll(-64, 0);
        }
        double scroll = (System.nanoTime() - t0) / 20e6;
        System.out.printf("region 512x512: obstaclesChanged %.2f ms, scroll by a chunk %.2f ms%n", refresh, scroll);
        assertTrue(refresh < 60, "refresh " + refresh + " ms");
        assertTrue(scroll < 30, "scroll " + scroll + " ms");
    }

    @Test
    void exchangeNeverHandsOutTheWorkersBuffer() {
        SnapshotExchange x = new SnapshotExchange(4, 4, 1f);
        assertNull(x.acquire(), "nothing published yet");
        WindSnapshot w1 = x.back();
        x.publish();
        WindSnapshot r1 = x.acquire();
        assertSame(w1, r1);
        assertNotSame(r1, x.back(), "the worker writes elsewhere while the reader holds r1");
        WindSnapshot w2 = x.back();
        x.publish();
        WindSnapshot w3 = x.back();
        assertNotSame(r1, w3, "a publish without an acquire must not give the reader's buffer to the worker");
        assertSame(w2, x.acquire());
        assertSame(w2, x.acquire(), "nothing new: same snapshot again");
        assertEquals(2, x.published());
    }
}
