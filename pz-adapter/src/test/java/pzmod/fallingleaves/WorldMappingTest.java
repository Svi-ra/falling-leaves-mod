package pzmod.fallingleaves;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** Stage 4 pure mapping: curb table, square → subcells, season curve. */
class WorldMappingTest {
    @Test
    void curbTable() {
        assertEquals(Curbs.S | Curbs.E, Curbs.edges("street_curbs_01_0"));
        assertEquals(Curbs.E, Curbs.edges("street_curbs_01_9"));
        assertEquals(Curbs.S, Curbs.edges("street_curbs_01_8"));
        assertEquals(Curbs.N, Curbs.edges("street_curbs_01_39"));
        assertEquals(Curbs.W, Curbs.edges("street_curbs_01_37"));
        assertEquals(0, Curbs.edges("street_curbs_01_22"), "diagonal: not mapped");
        assertEquals(0, Curbs.edges("street_curbs_01_blend_street_9"), "ground blend, not a curb");
        assertEquals(0, Curbs.edges("street_curbs_01_diag_3"));
        assertEquals(0, Curbs.edges("street_curbs_01_"));
        assertEquals(0, Curbs.edges(null));
    }

    @Test
    void squareLayout() {
        ObstacleGrid g = new ObstacleGrid(16, 16, 0.125f);
        TileObstacles t = new TileObstacles();
        t.reset();
        t.ground = ObstacleGrid.SURFACE_ASPHALT;
        t.curbs = Curbs.S | Curbs.E;
        t.northHeight = 1f;
        t.northPerm = 0.6f;
        t.northSurface = ObstacleGrid.SURFACE_FENCE;
        t.write(g, 8, 0);
        assertEquals(ObstacleGrid.SURFACE_ASPHALT, g.surface(11, 3));
        assertEquals(0f, g.obstacleHeight(11, 3));
        assertEquals(TileObstacles.CURB_HEIGHT, g.obstacleHeight(11, 7), "south curb on the last row");
        assertEquals(TileObstacles.CURB_HEIGHT, g.obstacleHeight(15, 3), "east curb on the last column");
        assertEquals(1f, g.obstacleHeight(12, 0), "fence on the north row");
        assertEquals(0.6f, g.permeability(12, 0), 1e-6f);
        assertEquals(0f, g.obstacleHeight(7, 0), "neighbour square untouched");

        t.reset();
        t.blockHeight = 5f;
        t.blockSurface = ObstacleGrid.SURFACE_ROOF;
        t.westHeight = TileObstacles.LEVEL_M;
        t.write(g, 0, 8);
        for (int j = 8; j < 16; j++)
            for (int i = 0; i < 8; i++) assertEquals(5f, g.obstacleHeight(i, j), "building block keeps its height");
        assertTrue(t.hash() != new TileObstacles().hash());
    }

    /** Shedding day by day with rot leaves as much on the ground as the warm start lays at once (D46). */
    @Test
    void liveFallAddsUpToTheWarmStart() {
        float days = 90f, half = 21f, dt = 0.02f;
        for (float magic : new float[] {0f, 0.4f, 0.9f}) {
            double lying = 0, decay = Math.pow(0.5, dt / half);
            for (int k = 0; k * dt < days; k++) {
                float p = (k + 0.5f) * dt / days;
                lying = lying * decay + dt * LeafFall.perDay(LeafFall.intensity(LeafFall.phase(p, magic)), days);
                if (k % 900 == 899)
                    assertEquals(LeafFall.lying(LeafFall.AUTUMN, (k + 1) * dt / days, magic, days, half), lying, 0.005, "magic " + magic + " day " + k * dt);
            }
        }
    }

    @Test
    void seasonCurve() {
        assertEquals(0f, LeafFall.intensity(-0.5f));
        assertEquals(0f, LeafFall.intensity(LeafFall.START));
        assertTrue(LeafFall.intensity(0.5f) > 0.4f);
        assertTrue(LeafFall.intensity(0.99f) > 0.99f, "peak just before the tree goes bare");
        assertTrue(LeafFall.intensity(1.1f) < 0.5f);
        assertEquals(0f, LeafFall.intensity(1f + LeafFall.TAIL), 1e-6f);
        // vanilla timing: a tree with magic m turns at progress m/2 and goes bare at (1 + m)/2
        assertEquals(0f, LeafFall.phase(0.3f, 0.6f), 1e-6f);
        assertEquals(1f, LeafFall.phase(0.8f, 0.6f), 1e-6f);
        assertTrue(LeafFall.colour(-0.25f, 0f) < LeafFall.colour(1f, 0f));
        assertEquals(255, LeafFall.colour(3f, 0.9f));
    }
}
