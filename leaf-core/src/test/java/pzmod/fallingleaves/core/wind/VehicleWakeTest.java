package pzmod.fallingleaves.core.wind;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.leaf.LeafSim;

/** D39: the air a moving vehicle drags along, and what it does to leaves lying on the road. */
class VehicleWakeTest {
    private static final WindSampler CALM = (x, y, z, out) -> out[0] = out[1] = 0f;
    private final float[] w = new float[2];

    @Test
    void dragsAirAlongPushesItAsideAndFadesOut() {
        VehicleWake k = new VehicleWake();
        k.begin(CALM);
        assertTrue(k.add(10f, 20f, 0f, 12f, 2.2f, 0.9f)); // heading +y
        k.sample(10f, 20f, 0.05f, w);
        assertTrue(w[1] > 6f && Math.abs(w[0]) < 1e-4f, "beneath it, along the motion: " + w[0] + "," + w[1]);
        k.sample(10f, 15f, 0.05f, w);
        assertTrue(w[1] > 1f, "trail behind: " + w[1]);
        k.sample(11f, 20f, 0.05f, w);
        assertTrue(w[0] > 0.5f, "outwards at +x: " + w[0]);
        k.sample(9f, 20f, 0.05f, w);
        assertTrue(w[0] < -0.5f, "outwards at -x: " + w[0]);
        float[][] outside = {{10f, 24f, 0f}, {10f, 6f, 0f}, {13f, 20f, 0f}, {10f, 20f, 3.1f}};
        for (float[] p : outside) {
            k.sample(p[0], p[1], p[2], w);
            assertEquals(0f, Math.abs(w[0]) + Math.abs(w[1]), "still air at " + p[0] + "," + p[1] + "," + p[2]);
        }
        k.begin(CALM);
        assertFalse(k.add(10f, 20f, 0.5f, 0f, 2f, 1f), "too slow");
        k.sample(10f, 20f, 0f, w);
        assertEquals(0f, w[1], "the next frame starts clean");
    }

    @Test
    void aPassingCarLiftsLeavesOffTheRoadOnly() {
        LeafSim sim = new LeafSim(new ObstacleGrid(256, 128, 0.125f), new LeafParams(), 2000, 5); // 32 × 16 m
        for (int j = 0; j < 128; j++)
            for (int i = 0; i < 256; i++) sim.deposit.add(i, j, 0, 0f);
        long laid = sim.deposit.total();
        VehicleWake k = new VehicleWake();
        float dt = 1f / 60f, x = -4f;
        for (; x < 36f; x += 14f * dt) { // 50 km/h along y = 8 m
            k.begin(CALM);
            k.add(x, 8f, 14f, 0f, 2.2f, 0.9f);
            sim.setWind(k);
            sim.update(dt);
        }
        assertTrue(sim.released() > 100, "lifted " + sim.released());
        assertEquals(laid, sim.deposit.total() + sim.leaves.count() + sim.exited(), "every leaf accounted for");
        for (int i = 0; i < 256; i++) assertTrue(sim.deposit.count(i, 8) >= 1, "7 m from the road nothing moves");
    }

    /** What one pass of a car over a leafy road does. */
    private record Pass(float liftedShare, float meanTop, int mostInAir, float secondsAfter) {}

    private static ObstacleGrid street() {
        ObstacleGrid g = new ObstacleGrid(384, 128, 0.125f);
        g.fillRect(0, 0, 48, 16, 0f, 1f, ObstacleGrid.SURFACE_ASPHALT);
        return g;
    }

    private static Pass drive(float kmh, float wet) {
        LeafSim sim = new LeafSim(street(), new LeafParams(), 3000, 5); // 48 × 16 m
        sim.setWetness(wet);
        long lane = 0;
        for (int j = 0; j < 128; j++)
            for (int i = 0; i < 384; i += 2) {
                sim.deposit.add(i, j, 0, wet);
                if (j >= 56 && j < 72) lane++; // the 2 m the car drives over
            }
        VehicleWake k = new VehicleWake();
        float v = kmh / 3.6f, dt = 1f / 60f, passed = 0f, after = 0f;
        int most = 0;
        double tops = 0;
        for (float x = -4f; passed < 6f; x += v * dt) {
            k.begin(CALM);
            if (x < 52f) k.add(x, 8f, v, 0f, 2.2f, 0.9f);
            else passed += dt;
            sim.setWind(k);
            sim.update(dt);
            int air = 0;
            float high = 0f;
            for (int q = 0; q < sim.leaves.count(); q++)
                if (sim.leaves.z(q) > 0.15f) {
                    air++;
                    high += sim.leaves.z(q);
                }
            if (air > most) {
                most = air;
                tops = high / air;
            }
            if (passed > 0f && air > 0) after = passed;
        }
        return new Pass(sim.released() / (float) lane, (float) tops, most, after);
    }

    @Test
    void aCarAtTownSpeedRaisesACloudOfLeaves() {
        for (float kmh : new float[] {30, 40}) {
            Pass p = drive(kmh, 0f);
            assertTrue(p.liftedShare > 0.4f, kmh + " km/h lifts much of the lane: " + p);
            assertTrue(p.meanTop > 0.5f, kmh + " km/h: the leaves rise: " + p);
            assertTrue(drive(kmh, 1f).liftedShare < 0.5f * p.liftedShare, kmh + " km/h: wet leaves mostly stick");
        }
        assertTrue(drive(10, 0f).liftedShare < 0.02f, "a crawling car leaves them alone");
    }

    /** The linear max filter of the shelter heights against brute force. */
    @Test
    void shelterHeightIsTheMaximumAround() {
        int nx = 40, ny = 23;
        java.util.Random r = new java.util.Random(4);
        ObstacleGrid g = new ObstacleGrid(nx, ny, 0.5f); // one subcell per wind cell
        for (int k = 0; k < 25; k++) g.set(r.nextInt(nx), r.nextInt(ny), 0.7f + r.nextFloat() * 6f, 0f, ObstacleGrid.SURFACE_WALL);
        for (int rad : new int[] {1, 5, 16, 60}) {
            WindParams p = new WindParams();
            p.shelterRadiusCells = rad;
            WindField f = new WindField(nx, ny, 0.5f, p, 1);
            f.addObstacles(g, 0f, 0f);
            f.finishObstacles();
            int q = p.shelterRadiusCells; // as clamped
            for (int j = 0; j < ny; j++)
                for (int i = 0; i < nx; i++) {
                    float m = 0f;
                    for (int b = Math.max(0, j - q); b <= Math.min(ny - 1, j + q); b++)
                        for (int a = Math.max(0, i - q); a <= Math.min(nx - 1, i + q); a++) m = Math.max(m, g.obstacleHeight(a, b));
                    assertEquals(m, f.shelterHeight(i, j), "radius " + q + " at " + i + "," + j);
                }
        }
    }
}
