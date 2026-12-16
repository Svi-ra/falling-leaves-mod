package pzmod.fallingleaves.core.wind;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.scene.WindScenes;
import pzmod.fallingleaves.core.scene.WindScenes.Scene;

/**
 * Stage 2 criterion as regression thresholds (plan §5): wind shadow behind buildings, a vortex at the upwind corner,
 * speed-up in a passage, a porous fence that slows but does not stop the wind. Measured values with the defaults
 * are in {@code docs/SIM_BASELINE.md}; thresholds leave room for tuning.
 */
class WindScenarioTest {

    @Test
    void lHouseCastsWindShadowAndCornerVortex() {
        Scene s = WindScenes.lHouse();
        WindField f = WindScenes.run(s, new WindParams(), WindScenes.SPIN_UP_STEPS, 1);
        float lee = WindScenes.meanSpeed(f, s.shadow()) / WindScenes.WIND;
        assertTrue(lee < 0.25f, "lee corner speed/U " + lee);
        float corner = WindScenes.maxVorticity(f, s.vortex());
        float leeCurl = WindScenes.maxVorticity(f, s.shadow());
        assertTrue(corner > 4f && corner > 5f * leeCurl, "corner vorticity " + corner + " vs lee " + leeCurl);
    }

    @Test
    void passageBetweenBuildingsSpeedsUpTheWind() {
        Scene s = WindScenes.gap();
        WindField f = WindScenes.run(s, new WindParams(), WindScenes.SPIN_UP_STEPS, 1);
        float passage = WindScenes.meanSpeed(f, s.channel()) / WindScenes.WIND;
        float lee = WindScenes.meanSpeed(f, s.shadow()) / WindScenes.WIND;
        assertTrue(passage > 1.2f, "passage speed/U " + passage);
        assertTrue(lee < 0.25f, "lee speed/U " + lee);
    }

    @Test
    void chainLinkFenceSlowsSolidFenceShelters() {
        Scene s = WindScenes.fence();
        WindField f = WindScenes.run(s, new WindParams(), WindScenes.SPIN_UP_STEPS, 1);
        float chain = WindScenes.meanSpeed(f, s.shadow()) / WindScenes.WIND;
        float solid = WindScenes.meanSpeed(f, s.channel()) / WindScenes.WIND;
        assertTrue(chain > 0.4f && chain < 0.9f, "behind chain-link speed/U " + chain);
        assertTrue(solid < 0.25f, "behind the solid fence speed/U " + solid);
    }
}
