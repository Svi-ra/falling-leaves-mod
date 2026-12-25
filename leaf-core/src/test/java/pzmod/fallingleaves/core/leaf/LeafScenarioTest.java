package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.scene.LeafScenes;
import pzmod.fallingleaves.core.scene.LeafScenes.Scene;
import pzmod.fallingleaves.core.scene.WindScenes.Region;

/**
 * Stage 3 criterion as regression thresholds (plan §5): leaves collect in the lee of the L-house, a curb catches
 * leaves blown over the asphalt, an open field is covered evenly. Measured values with the defaults are in
 * {@code docs/SIM_BASELINE.md}; thresholds leave room for tuning.
 */
class LeafScenarioTest {

    private static LeafSim run(Scene s) {
        LeafScenes.Run run = new LeafScenes.Run(s, new LeafParams(), 1);
        run.runUntil(s.totalSeconds());
        return run.sim;
    }

    private static float emittedDensity(LeafSim sim) {
        return sim.emitted() / (64f * 64f);
    }

    @Test
    void lHouseCollectsLeavesInItsLee() {
        Scene s = LeafScenes.lHouse();
        LeafScenes.Run run = new LeafScenes.Run(s, new LeafParams(), 1);
        run.runUntil(s.totalSeconds());
        LeafSim sim = run.sim;
        // the lee corner with the feet of both walls, where its leaves end up (D31)
        Region corner = new Region("lee corner and wall feet", 32, 24, 39, 34);
        float lee = LeafScenes.density(sim.deposit, corner);
        float open = LeafScenes.density(sim.deposit, s.compare());
        float share = LeafScenes.countIn(sim.deposit, corner) / (float) sim.deposit.total();
        assertTrue(lee > 1.0f * emittedDensity(sim), "lee corner " + lee + " /m² vs emitted " + emittedDensity(sim));
        assertTrue(share > 0.05f, "lee corner share of lying leaves " + share);
        assertTrue(open < 0.1f * lee, "open ground in the wind keeps few: " + open + " vs lee " + lee);
    }

    /**
     * D31: after two and a half minutes of wind (leaves slide to the walls in short runs) the foot of the wing holds
     * far more than the middle of the lee, and the windward wall has a bank while the ground just in front of it is
     * swept. Six runs together: about 30 leaves lie at the foot in one, so a single run's ratio is 1.9..3.8 (D43).
     */
    @Test
    void lHouseLeavesGatherAtItsWalls() {
        float[][] runs = java.util.stream.IntStream.rangeClosed(1, 6).parallel().mapToObj(seed -> {
            LeafScenes.Run run = new LeafScenes.Run(LeafScenes.lHouse(), new LeafParams(), seed);
            run.runUntil(150f);
            return new float[] {
                LeafScenes.density(run.sim.deposit, new Region("wing foot", 33, 33, 39, 34)),
                LeafScenes.density(run.sim.deposit, new Region("lee middle", 34, 24, 39, 32)),
                LeafScenes.density(run.sim.deposit, new Region("windward foot", 19, 22, 20, 42)),
                LeafScenes.density(run.sim.deposit, new Region("windward apron", 16, 22, 19, 42))};
        }).toArray(float[][]::new);
        float[] m = new float[4];
        for (float[] r : runs) for (int k = 0; k < 4; k++) m[k] += r[k] / runs.length;
        assertTrue(m[0] > 2f * m[1], "wing foot " + m[0] + " vs lee middle " + m[1]);
        assertTrue(m[2] > 10f * Math.max(m[3], 0.1f), "windward foot " + m[2] + " vs apron " + m[3]);
    }

    @Test
    void curbCatchesLeavesBlownOverTheStreet() {
        Scene s = LeafScenes.curb();
        LeafSim sim = run(s);
        float strip = LeafScenes.density(sim.deposit, s.target());
        float street = LeafScenes.density(sim.deposit, s.compare());
        float share = LeafScenes.countIn(sim.deposit, s.target()) / (float) sim.deposit.total();
        assertTrue(share > 0.6f, "share of lying leaves along the curb " + share);
        assertTrue(strip > 20f * Math.max(street, 0.01f), "curb strip " + strip + " vs street " + street);
        // D31: the bank grows outwards in layers, not as one row of subcells at the curb
        long foot = LeafScenes.countIn(sim.deposit, new Region("curb foot", 31.875f, 8, 32, 56));
        long strip1 = LeafScenes.countIn(sim.deposit, s.target());
        assertTrue(foot < 0.8f * strip1, "row at the curb holds " + foot + " of " + strip1);
    }

    @Test
    void openFieldIsCoveredEvenly() {
        Scene s = LeafScenes.field();
        LeafSim sim = run(s);
        float[] v = LeafScenes.blockVariation(sim.deposit, s.target(), 4f);
        assertTrue(v[0] < 1.3f * v[1], "4 m block variation " + v[0] + " vs Poisson " + v[1]);
        float ratio = LeafScenes.density(sim.deposit, s.target()) / emittedDensity(sim);
        assertTrue(ratio > 0.8f && ratio < 1.2f, "centre density / emitted " + ratio);
    }
}
