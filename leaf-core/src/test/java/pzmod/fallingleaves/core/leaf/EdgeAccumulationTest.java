package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.deposit.ShelterMap;
import pzmod.fallingleaves.core.scene.UniformWind;

/** D31: leaves gather at walls, curbs and in corners, and banks grow outwards in layers. */
class EdgeAccumulationTest {
    private static final float CELL = 0.125f;

    /** 8 × 8 m of open ground with a 2 m wall along x = 6 m (subcell column 48). */
    private static ObstacleGrid wallGrid() {
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        g.fillRect(6f, 0f, 6.125f, 8f, 2f, 0f, ObstacleGrid.SURFACE_WALL);
        return g;
    }

    @Test
    void shelterIsHighAtWallsHigherInCornersAndZeroInTheOpen() {
        ObstacleGrid g = wallGrid();
        g.fillRect(0f, 6f, 6f, 6.125f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // second wall: inside corner at (6, 6)
        DepositGrid d = new DepositGrid(64, 64, CELL, 0.0006f, 1);
        d.setBase(g);
        ShelterMap s = new ShelterMap(64, 64);
        s.compute(d, 1.5f, 0.03f);
        assertTrue(s.at(47, 20) > 0.9f, "foot of the wall " + s.at(47, 20));
        float wall = s.at(43, 20), corner = s.at(43, 43); // 0.5 m from the wall / from both walls
        assertTrue(wall > 0.4f && wall < 0.9f, "half a metre out " + wall);
        assertTrue(corner > wall + 0.15f, "corner " + corner + " vs wall " + wall);
        assertEquals(0f, s.at(10, 20), "open ground");
    }

    @Test
    void aCurbShelters_aDropDoesNot() {
        ObstacleGrid g = new ObstacleGrid(64, 16, CELL);
        g.fillRect(4f, 0f, 8f, 2f, 0.15f, 1f, ObstacleGrid.SURFACE_GROUND); // raised lawn east of x = 4
        DepositGrid d = new DepositGrid(64, 16, CELL, 0.0006f, 1);
        d.setBase(g);
        ShelterMap s = new ShelterMap(64, 16);
        s.compute(d, 1.5f, 0.03f);
        assertTrue(s.at(31, 8) > 0.9f, "street at the curb " + s.at(31, 8));
        assertEquals(0f, s.at(32, 8), "lawn above the curb");
    }

    @Test
    void banksGrowOutwardsInLayersInsteadOfOneRow() {
        DepositGrid d = new DepositGrid(64, 64, CELL, 0.0006f, 1);
        d.setBase(wallGrid());
        for (int k = 0; k < 120; k++) assertTrue(d.addSettled(47, 32, 0, 0f, 3, 8, 0.06f));
        assertEquals(120, d.total());
        assertTrue(d.count(47, 32) < 30, "foot of the wall holds " + d.count(47, 32) + " of 120");
        int covered = 0;
        for (int j = 0; j < 64; j++)
            for (int i = 0; i < 48; i++) {
                if (d.count(i, j) > 0) covered++;
                for (int dj = -1; dj <= 1; dj++)
                    for (int di = -1; di <= 1; di++) {
                        int ni = i + di, nj = j + dj;
                        if (!d.inside(ni, nj) || !d.hasFloor(ni, nj)) continue;
                        float step = (di & dj) != 0 ? 3 * 1.41421356f : 3;
                        assertTrue(d.count(i, j) - d.count(ni, nj) <= step + 1f,
                                "layer step at " + i + "," + j + " → " + ni + "," + nj);
                    }
            }
        assertTrue(covered >= 15, "spread over " + covered + " subcells");
        for (int j = 0; j < 64; j++) assertEquals(0, d.count(49, j), "nothing behind the wall");
    }

    @Test
    void eddiesPullScatteredLeavesToTheWallEvenInCalmShelter() {
        LeafSim sim = new LeafSim(wallGrid(), new LeafParams(), 256, 1);
        sim.setAmbientWind(10f); // the weather is windy; the sampled wind here is calm (no sampler = lee)
        long far = 0;
        for (int j = 8; j < 56; j += 2)
            for (int i = 32; i < 44; i += 2) { // 0.5–2 m from the wall
                sim.deposit.add(i, j, 0, 0f);
                far++;
            }
        float before = meanDistanceToWall(sim.deposit);
        for (int k = 0; k < 120 * 60; k++) sim.step();
        assertEquals(far, sim.deposit.total() + sim.leaves.count(), "creep moves leaves, never loses them");
        assertTrue(sim.crept() > 0, "leaves slid as particles, not moved inside the grid");
        float after = meanDistanceToWall(sim.deposit);
        assertTrue(after < 0.5f * before, "mean distance to the wall " + before + " → " + after + " m");
    }

    @Test
    void noEddiesInCalmWeather() {
        LeafSim sim = new LeafSim(wallGrid(), new LeafParams(), 256, 1);
        sim.setAmbientWind(0f);
        for (int j = 8; j < 56; j += 4) sim.deposit.add(36, j, 0, 0f);
        for (int k = 0; k < 30 * 60; k++) sim.step();
        for (int j = 8; j < 56; j += 4) assertEquals(1, sim.deposit.count(36, j), "leaf stayed at row " + j);
    }

    /** D40: up to a fresh breeze (18 km/h), dry leaves lie still, beside a wall as in the open. */
    @Test
    void lyingLeavesStayPutInABreeze() {
        for (float v : new float[] {1.4f, 3f, 5f}) {
            LeafSim sim = new LeafSim(wallGrid(), new LeafParams(), 256, 1);
            sim.setAmbientWind(v);
            sim.setWind(new UniformWind(v, 0f));
            for (int j = 4; j < 60; j++)
                for (int i = 4; i < 48; i++) for (int k = 0; k < 5; k++) sim.deposit.add(i, j, 0, 0f);
            for (int k = 0; k < 20 * 60; k++) sim.step();
            assertEquals(0, sim.released() + sim.crept(), "leaves set moving at " + v + " m/s");
        }
    }

    /**
     * In game 2026-12-16 (wind 9 m/s over a warm-started yard): lifting earlier in a deposit pass filled the pool of
     * moving leaves, and creep later in the same pass spawned into the full pool (index −1). Creep must stop at a full
     * pool and never lose a leaf.
     */
    @Test
    void creepNeverOverfillsThePoolInAGale() {
        LeafSim sim = new LeafSim(wallGrid(), new LeafParams(), 48, 3);
        sim.setAmbientWind(15f);
        // gusty wind: some subcells over the lifting threshold, the sheltered ones below it (creep)
        UniformWind gust = new UniformWind(7f, 0.9f);
        sim.setWind(gust);
        long laid = 0;
        for (int j = 0; j < 64; j++)
            for (int i = 0; i < 48; i++)
                for (int k = 0; k < 6; k++) if (sim.deposit.add(i, j, k * 40, 0f)) laid++;
        for (int k = 0; k < 20 * 60; k++) {
            gust.wx = (k / 30) % 2 == 0 ? 15f : 4.4f;
            sim.step();
        }
        assertEquals(laid, sim.deposit.total() + sim.leaves.count() + sim.exited() + sim.rotted(),
                "every leaf accounted for");
        assertTrue(sim.leaves.count() <= 48);
    }

    private static float meanDistanceToWall(DepositGrid d) {
        double sum = 0;
        long n = 0;
        for (int j = 0; j < d.height; j++)
            for (int i = 0; i < 48; i++) {
                int c = d.count(i, j);
                sum += c * (48 - i - 0.5) * CELL;
                n += c;
            }
        return (float) (sum / n);
    }
}
