package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.scene.LeafFlight;
import pzmod.fallingleaves.core.scene.LeafScenes;
import pzmod.fallingleaves.core.scene.UniformWind;
import pzmod.fallingleaves.core.wind.WindSnapshot;

/** Stage 3 invariants of {@link LeafSim} (plan §5): flight in calm air, conservation, thresholds, determinism. */
class LeafSimTest {

    @Test
    void calmSettlingSpeedAndFlutterAreInTheCorridor() {
        LeafFlight.Result r = LeafFlight.measure(new LeafParams(), 0f, 300, 1);
        assertTrue(r.meanSink() >= 1.0f && r.meanSink() <= 1.5f, "settling speed " + r.meanSink());
        assertTrue(r.period() >= 0.5f && r.period() <= 1.2f, "side-to-side period " + r.period());
        assertTrue(r.amplitude() > 0.03f, "leaves swing sideways: " + r.amplitude());
        assertTrue(r.tumbling() > 0f && r.tumbling() < 0.5f, "some, not all, tumble: " + r.tumbling());
    }

    @Test
    void wetLeavesFallFasterAndStraighter() {
        LeafFlight.Result dry = LeafFlight.measure(new LeafParams(), 0f, 300, 2);
        LeafFlight.Result wet = LeafFlight.measure(new LeafParams(), 1f, 300, 2);
        assertTrue(wet.meanSink() > dry.meanSink() * 1.15f, "wet " + wet.meanSink() + " vs dry " + dry.meanSink());
        assertTrue(wet.amplitude() < dry.amplitude(), "wet swing " + wet.amplitude() + " vs dry " + dry.amplitude());
    }

    @Test
    void leavesAreConservedThroughFlightSlidingPilesAndRoofs() {
        LeafScenes.Run run = new LeafScenes.Run(LeafScenes.lHouse(), new LeafParams(), 3);
        LeafSim sim = run.sim;
        for (int sec = 1; sec <= 30; sec++) {
            run.runUntil(sec);
            assertEquals(sim.emitted(), sim.leaves.count() + sim.deposit.total() + sim.exited(),
                    "emitted = moving + lying + exited at t=" + sec);
        }
        assertTrue(sim.emitted() > 5000 && sim.deposit.total() > 500, "the scene did something");
    }

    @Test
    void wetLeavesNeedStrongerWindToBeLifted() {
        assertTrue(liftedFromLayer(0f, 9.5f) > 0, "dry leaves go at 9.5 m/s");
        assertEquals(0, liftedFromLayer(1f, 9.5f), "soaked leaves stay at 9.5 m/s");
        assertTrue(liftedFromLayer(1f, 17f) > 0, "soaked leaves go at 17 m/s");
        LeafSim sim = new LeafSim(new ObstacleGrid(8, 8, 0.125f), new LeafParams(), 1, 1);
        assertTrue(sim.thresholdSpeed(0.6f, 1f) > 1.7f * sim.thresholdSpeed(0.6f, 0f));
    }

    /** A 2 × 2 m layer of 30 leaves per subcell at wetness {@code wet}, 3 s of uniform wind: leaves lifted. */
    private static long liftedFromLayer(float wet, float wind) {
        ObstacleGrid g = new ObstacleGrid(256, 64, 0.125f);
        LeafSim sim = new LeafSim(g, new LeafParams(), 4096, 1);
        sim.setWetness(wet);
        for (int j = 24; j < 40; j++)
            for (int i = 24; i < 40; i++)
                for (int k = 0; k < 30; k++) sim.deposit.add(i, j, 0, wet);
        sim.setWind(new UniformWind(wind, 0f));
        for (int s = 0; s < 180; s++) sim.step();
        return sim.released();
    }

    @Test
    void curbStopsLeavesSlidingOverAsphalt() {
        ObstacleGrid g = new ObstacleGrid(128, 32, 0.125f);
        g.fillRect(0, 0, 8, 4, 0f, 1f, ObstacleGrid.SURFACE_ASPHALT);
        g.fillRect(8, 0, 16, 4, 0.15f, 1f, ObstacleGrid.SURFACE_CURB);
        LeafSim sim = new LeafSim(g, new LeafParams(), 256, 1);
        sim.setWind(new UniformWind(8.75f, 0f));
        for (int k = 0; k < 100; k++) sim.deposit.add(8 + k % 25, 8 + k / 25 * 4, 0, 0f); // lying: a leaf in the air may clear the curb
        for (int s = 0; s < 40 * 60; s++) sim.step();
        long atCurb = 0;
        for (int j = 0; j < 32; j++)
            for (int i = 56; i < 64; i++) atCurb += sim.deposit.count(i, j);
        assertEquals(100, sim.leaves.count() + sim.deposit.total() + sim.exited());
        assertTrue(atCurb + sim.leaves.count() >= 95, "leaves held at the curb (lying " + atCurb + ", moving "
                + sim.leaves.count() + ", lying on the lawn or gone " + (sim.deposit.total() - atCurb + sim.exited()) + ")");
    }

    @Test
    void leavesFallOffRoofEdges() {
        ObstacleGrid g = new ObstacleGrid(64, 32, 0.125f);
        g.fillRect(0, 0, 4, 4, 3f, 0f, ObstacleGrid.SURFACE_ROOF);
        LeafSim sim = new LeafSim(g, new LeafParams(), 64, 1);
        for (int k = 0; k < 10; k++) sim.deposit.add(31, 16, 0, 0f); // roof edge subcell
        for (int s = 0; s < 600; s++) sim.step();
        assertEquals(10, sim.deposit.total());
        assertEquals(0, sim.leaves.count());
        long ground = 0;
        for (int j = 0; j < 32; j++)
            for (int i = 32; i < 64; i++) ground += sim.deposit.count(i, j);
        assertEquals(10, ground, "all ten lie on the ground beside the house");
    }

    @Test
    void sameSeedSameLeaves() {
        assertArrayEquals(fingerprint(5), fingerprint(5));
        assertTrue(!java.util.Arrays.equals(fingerprint(5), fingerprint(6)), "the seed matters");
    }

    private static long[] fingerprint(int seed) {
        LeafScenes.Run run = new LeafScenes.Run(LeafScenes.curb(), new LeafParams(), seed);
        run.runUntil(8f);
        LeafSim sim = run.sim;
        long h = 0;
        for (int j = 0; j < sim.deposit.height; j++)
            for (int i = 0; i < sim.deposit.width; i++) h = h * 31 + sim.deposit.count(i, j);
        for (int k = 0; k < sim.leaves.count(); k++) h = h * 31 + Float.floatToIntBits(sim.leaves.x(k));
        return new long[] {h, sim.leaves.count(), sim.deposit.total(), sim.exited()};
    }

    @Test
    void stepDoesNotAllocate() {
        LeafScenes.Run run = new LeafScenes.Run(LeafScenes.lHouse(), new LeafParams(), 1);
        LeafSim sim = run.sim;
        WindSnapshot snap = run.snapshot;
        sim.setWind(snap);
        int n = 0;
        for (int k = 0; k < 2500; k++) sim.emit(4 + (k % 50) * 1.1f, 4 + (k / 50) * 1.1f, 2f + (k % 7), 0f, 0f, 0f, k & 7, 0f);
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int k = 0; k < 200; k++) sim.update(1f / 60f); // warm-up: JIT, every code path incl. deposit passes
        long before = mx.getCurrentThreadAllocatedBytes();
        for (int k = 0; k < 120; k++) {
            sim.update(1f / 60f);
            n += sim.emit(30f, 10f, 8f, 0f, 0f, 0f, 1, 0f) ? 1 : 0;
        }
        long allocated = mx.getCurrentThreadAllocatedBytes() - before;
        assertEquals(0L, allocated, "bytes allocated by 120 frames (" + n + " emits)");
        assertTrue(sim.leaves.count() > 900, "still a crowd: " + sim.leaves.count());
    }

    @Test
    void rotKeepsTheCountAndEmptiesTheGroundInWeeks() {
        LeafScenes.Run run = new LeafScenes.Run(LeafScenes.lHouse(), new LeafParams(), 4);
        LeafSim sim = run.sim;
        run.runUntil(20);
        long lying = sim.deposit.total();
        assertTrue(lying > 100, "leaves landed: " + lying);
        sim.age(24f * 21f);
        assertEquals(sim.emitted(), sim.leaves.count() + sim.deposit.total() + sim.exited() + sim.rotted());
        assertTrue(sim.rotted() > 0);
        sim.age(24f * 21f * 9f);
        assertTrue(sim.deposit.total() < lying / 200 + 2, "ten half-lives: almost nothing left, " + sim.deposit.total());
        assertEquals(sim.emitted(), sim.leaves.count() + sim.deposit.total() + sim.exited() + sim.rotted());
    }

    @Test
    void takeBackSparesSingleLeavesAndHeaps() {
        LeafSim sim = new LeafSim(new ObstacleGrid(8, 8, 0.125f), new LeafParams(), 1, 1);
        for (int k = 0; k < 3; k++) sim.deposit.add(2, 2, 0, 0f);
        for (int k = 0; k < 40; k++) sim.deposit.add(5, 5, 0, 0f);
        float x = 2.5f * 0.125f, heap = 5.5f * 0.125f;
        assertTrue(sim.takeBack(x, x, 2, 16));
        assertTrue(sim.takeBack(x, x, 2, 16));
        assertTrue(!sim.takeBack(x, x, 2, 16), "the last leaf stays");
        assertTrue(!sim.takeBack(heap, heap, 2, 16), "a heap stays");
        assertTrue(!sim.takeBack(-1f, x, 1, 16), "outside");
        assertEquals(1, sim.deposit.count(2, 2));
        assertEquals(40, sim.deposit.count(5, 5));
        assertEquals(2, sim.recycled());
    }

    /** D48: leaves blown along the ground turn over and bounce, without jumps in pitch or height, and end up flat. */
    @Test
    void leavesTumbleAlongTheGroundAndLieDownFlat() {
        LeafSim sim = new LeafSim(new ObstacleGrid(1600, 256, 0.125f), new LeafParams(), 256, 7);
        UniformWind wind = new UniformWind(10f, 0f);
        sim.setWind(wind);
        for (int k = 0; k < 40; k++) sim.emit(4f + 0.05f * k, 16f, 0.02f, 0f, 0f, 0f, 0, 0f);
        LeafParticles L = sim.leaves;
        int n = L.count();
        float[] th = new float[n], z = new float[n], turned = new float[n];
        int ground = 0, tilted = 0, air = 0;
        float step = sim.params.dt;
        for (int s = 0; s < 240; s++) {
            for (int k = 0; k < n; k++) { th[k] = L.theta(k); z[k] = L.z(k); }
            sim.step();
            assertEquals(n, L.count(), "none left the strip or lay down in this wind, step " + s + ", exited " + sim.exited());
            for (int k = 0; k < n; k++) {
                float d = L.theta(k) - th[k];
                d -= (float) (2 * Math.PI * Math.floor(d / (2 * Math.PI) + 0.5));
                assertTrue(Math.abs(d) < 40f * step, "pitch jumps by " + d);
                assertTrue(Math.abs(L.z(k) - z[k]) < 0.12f, "height jumps by " + (L.z(k) - z[k]));
                assertTrue(L.z(k) >= 0f);
                turned[k] += Math.abs(d);
                if (s < 60) continue;
                if (L.state(k) == LeafParticles.FLYING || L.hop[k] > 0f) air++;
                else {
                    ground++;
                    if (Math.abs(Math.sin(L.theta(k))) > 0.5) tilted++;
                }
            }
        }
        double turns = 0;
        for (float t : turned) turns += t / (2 * Math.PI) / n;
        assertTrue(turns > 3, "turns over in 4 s: " + turns);
        assertTrue(ground > 0 && tilted > 0.3 * ground, "tilted on the ground " + tilted + " of " + ground);
        assertTrue(air > 0.05 * (air + ground), "bounces: " + air + " of " + (air + ground));
        System.out.printf("tumble: %.1f turns in 4 s, on the ground tilted %.2f, in the air %.2f%n", turns,
                tilted / (double) ground, air / (double) (air + ground));
        sim.setWind(new UniformWind(0f, 0f));
        for (int s = 0; s < 600; s++) sim.step();
        assertEquals(0, L.count(), "all lie down in calm air");
    }
}
