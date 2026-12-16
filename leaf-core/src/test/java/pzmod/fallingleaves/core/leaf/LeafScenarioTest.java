package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.scene.LeafScenes;
import pzmod.fallingleaves.core.scene.LeafScenes.Scene;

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
        LeafSim sim = run(s);
        float lee = LeafScenes.density(sim.deposit, s.target());
        float open = LeafScenes.density(sim.deposit, s.compare());
        float share = LeafScenes.countIn(sim.deposit, s.target()) / (float) sim.deposit.total();
        assertTrue(lee > 1.0f * emittedDensity(sim), "lee corner " + lee + " /m² vs emitted " + emittedDensity(sim));
        assertTrue(share > 0.05f, "lee corner share of lying leaves " + share);
        assertTrue(open < 0.1f * lee, "open ground in the wind keeps few: " + open + " vs lee " + lee);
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
