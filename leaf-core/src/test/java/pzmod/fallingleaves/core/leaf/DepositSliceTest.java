package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** The pass over lying leaves is spread over the steps of its period (D43). */
class DepositSliceTest {
    private static int wetCells(LeafSim sim, int n) {
        int wet = 0;
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) if (sim.deposit.wetness(i, j) > 0f) wet++;
        return wet;
    }

    @Test
    void everyLeafIsVisitedOncePerPeriodInEvenSlices() {
        int n = 128;
        LeafParams p = new LeafParams();
        p.wettingTime = 1f; // a visit wets by a tenth
        LeafSim sim = new LeafSim(new ObstacleGrid(n, n, 0.125f), p, 100, 5);
        for (int j = 0; j < 40; j++) for (int i = 0; i < n; i++) sim.deposit.add(i, j, 0, 0f); // one side only
        int all = n * 40;
        sim.setWetness(1f);
        int before = 0;
        for (int step = 1; step <= 6; step++) {
            sim.step();
            int now = wetCells(sim, n);
            assertTrue(now - before <= all / 6 + 2 * 64, "step " + step + " did " + (now - before) + " of " + all);
            before = now;
        }
        assertEquals(all, before, "all leaves after one period");
        for (int j = 0; j < 40; j++)
            for (int i = 0; i < n; i++) assertEquals(0.1f, sim.deposit.wetness(i, j), 0.005f, "visited once: " + i + "," + j);
    }

    /** D44: a quarter of the subcells meets the wind each pass, yet as many leaves lift as the rate says. */
    @Test
    void leavesLiftAtTheirRateThoughSubcellsTakeTurns() {
        int n = 128, per = 40;
        LeafParams p = new LeafParams();
        LeafSim sim = new LeafSim(new ObstacleGrid(n, n, 0.125f), p, 60000, 5);
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) for (int k = 0; k < per; k++) sim.deposit.add(i, j, 0, 0f);
        float threshold = sim.thresholdSpeed(sim.frictionAt(100, 100), 0f) * sim.shelterGrip(100, 100), excess = 0.2f;
        float wind = threshold * (1f + excess);
        sim.setWind((x, y, z, out) -> {
            out[0] = wind;
            out[1] = 0f;
        });
        for (int s = 0; s < 24; s++) sim.step(); // each subcell once
        double expected = p.remobilizeRate * Math.min(per, p.exposedLeaves) * excess * 0.4 * n * n;
        assertEquals(1.0, sim.released() / expected, 0.1, sim.released() + " lifted, expected " + expected);
    }
}
