package pzmod.fallingleaves.core.wind;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.scene.WindScenes;

/** Stage 2 invariants of {@link WindField} (plan §5): projection, walls, calm, determinism, no allocation. */
class WindFieldTest {

    @Test
    void projectionMakesFlowDivergenceFree() {
        WindParams p = new WindParams();
        p.pressureIterations = 400; // cold start: no warm pressure to start from
        p.sor = 1.95f;              // ≈ optimal 2 / (1 + sin(π/128)) for this grid
        WindField f = WindScenes.run(WindScenes.lHouse(), p, 0, 1);
        assertTrue(f.maxDivergence() > 1f, "reset flow runs into the house: strongly divergent before the step");
        f.step(WindScenes.DT);
        assertTrue(f.maxDivergence() < 1e-3f, "converged solve: max|div| " + f.maxDivergence());
    }

    @Test
    void defaultSolverKeepsDivergenceSmallOnceWarm() {
        WindField f = WindScenes.run(WindScenes.gap(), new WindParams(), 200, 1);
        // U / cell = 12 1/s is the scale of a fully divergent cell; demand 1e-3 of it
        assertTrue(f.maxDivergence() < 0.012f, "warm-started SOR: max|div| " + f.maxDivergence());
    }

    @Test
    void noFlowThroughSolidFaces() {
        WindField f = WindScenes.run(WindScenes.lHouse(), new WindParams(), 100, 1);
        int solids = 0;
        float[] out = new float[2];
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) {
                if (!f.isSolid(i, j)) continue;
                solids++;
                assertEquals(0f, f.faceU(i, j));
                assertEquals(0f, f.faceU(i + 1, j));
                assertEquals(0f, f.faceV(i, j));
                assertEquals(0f, f.faceV(i, j + 1));
                f.sample((i + 0.5f) * f.cell, (j + 0.5f) * f.cell, out);
                assertEquals(0f, out[0]);
                assertEquals(0f, out[1]);
            }
        assertTrue(solids > 500, "the house is in the field: " + solids);
    }

    @Test
    void calmStaysExactlyCalm() {
        WindScenes.Scene s = WindScenes.lHouse();
        WindField f = new WindField(WindScenes.CELLS, WindScenes.CELLS, WindScenes.CELL, new WindParams(), 7);
        f.addObstacles(s.grid(), 0f, 0f);
        f.finishObstacles();
        f.setBackground(0f, 0f);
        f.resetToBackground();
        for (int k = 0; k < 100; k++) f.step(WindScenes.DT);
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) {
                assertEquals(0f, f.centerU(i, j), "u at " + i + "," + j);
                assertEquals(0f, f.centerV(i, j), "v at " + i + "," + j);
            }
    }

    @Test
    void openFieldWithoutGustsStaysUniform() {
        WindParams p = new WindParams();
        p.gustAmplitude = 0f;
        WindField f = new WindField(64, 64, 0.5f, p, 1);
        f.setBackground(3f, -4f);
        f.resetToBackground();
        for (int k = 0; k < 100; k++) f.step(WindScenes.DT);
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) {
                assertEquals(3f, f.centerU(i, j), 1e-3f);
                assertEquals(-4f, f.centerV(i, j), 1e-3f);
            }
    }

    @Test
    void deterministicForSeed() {
        WindField a = WindScenes.run(WindScenes.gap(), new WindParams(), 80, 42);
        WindField b = WindScenes.run(WindScenes.gap(), new WindParams(), 80, 42);
        WindField c = WindScenes.run(WindScenes.gap(), new WindParams(), 80, 43);
        assertArrayEquals(centers(a), centers(b));
        assertFalse(java.util.Arrays.equals(centers(a), centers(c)), "the seed drives the gusts");
    }

    @Test
    void stepDoesNotAllocate() {
        WindField f = WindScenes.run(WindScenes.fence(), new WindParams(), 50, 1);
        WindSnapshot snap = WindSnapshot.of(f);
        float[] out = new float[2];
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        for (int k = 0; k < 50; k++) { // warm-up: class loading and JIT
            f.step(WindScenes.DT);
            snap.copyFrom(f);
            snap.sample(10f, 10f, 1f, out);
        }
        long before = mx.getCurrentThreadAllocatedBytes();
        for (int k = 0; k < 100; k++) {
            f.step(WindScenes.DT);
            snap.copyFrom(f);
            snap.sample(10f + k * 0.3f, 20f, 0.5f, out);
            f.sample(30f, 30f, out);
        }
        long allocated = mx.getCurrentThreadAllocatedBytes() - before;
        assertEquals(0L, allocated, "bytes allocated by 100 steps");
    }

    @Test
    void scrollKeepsWorldPositions() {
        WindScenes.Scene s = WindScenes.lHouse();
        WindField f = WindScenes.run(s, new WindParams(), 40, 1);
        float[] before = centers(f);
        boolean[] solidBefore = solids(f);
        f.scrollCells(4, -2);
        assertEquals(2f, f.originX());
        assertEquals(-1f, f.originY());
        for (int j = 2; j < f.ny; j++)
            for (int i = 0; i < f.nx - 4; i++) {
                int old = (i + 4) + (j - 2) * f.nx;
                assertEquals(before[2 * old], f.centerU(i, j), "u " + i + "," + j);
                assertEquals(solidBefore[old], f.isSolid(i, j), "solid " + i + "," + j);
            }
        // the adapter re-adds obstacles in world coordinates: the house stays where it was in the world
        f.clearObstacles();
        f.addObstacles(s.grid(), 0f, 0f);
        f.finishObstacles();
        for (int j = 2; j < f.ny; j++)
            for (int i = 0; i < f.nx - 4; i++)
                assertEquals(solidBefore[(i + 4) + (j - 2) * f.nx], f.isSolid(i, j));
        f.step(WindScenes.DT); // still stable after the jump
        assertTrue(f.maxDivergence() < 1f);
    }

    @Test
    void porousFenceLowersPermeabilityButDoesNotBlock() {
        WindField f = WindScenes.run(WindScenes.fence(), new WindParams(), 0, 1);
        int i = (int) (28.06f / f.cell), j = (int) (20f / f.cell);
        assertFalse(f.isSolid(i, j));
        assertEquals(0.4f, f.permeability(i, j), 1e-6f);
        int js = (int) (45f / f.cell);
        assertTrue(f.isSolid(i, js), "the solid fence of the same height blocks");
    }

    @Test
    void lowObstaclesOnlyAddDrag() {
        ObstacleGrid g = new ObstacleGrid(64, 64, 0.125f);
        g.fillRect(2f, 0f, 2.125f, 8f, 0.15f, 0f, ObstacleGrid.SURFACE_CURB);
        WindField f = new WindField(16, 16, 0.5f, new WindParams(), 1);
        f.addObstacles(g, 0f, 0f);
        f.finishObstacles();
        assertFalse(f.isSolid(4, 3), "a curb does not block the ground-layer wind");
        assertEquals(0.75f, f.permeability(4, 3), 1e-6f);
        assertEquals(0.15f, f.shelterHeight(4, 3), 1e-6f);
    }

    @Test
    void snapshotBlendsToFreeStreamWithHeight() {
        WindScenes.Scene s = WindScenes.lHouse();
        WindField f = WindScenes.run(s, new WindParams(), 200, 1);
        WindSnapshot snap = WindSnapshot.of(f);
        float[] ground = new float[2], high = new float[2], free = new float[2], outside = new float[2];
        float x = 36.25f, y = 28.25f; // lee corner: calm near the ground, 6 m house around
        snap.sample(x, y, 0f, ground);
        snap.sample(x, y, 20f, high);
        f.freeStream(x, y, free);
        assertEquals(f.centerU(72, 56), ground[0], 1e-4f, "z = 0 is the ground-layer field at the cell centre");
        assertTrue(Math.hypot(ground[0], ground[1]) < 0.3 * WindScenes.WIND, "sheltered near the ground");
        assertEquals(free[0], high[0], 1e-4f, "above the shelter height: free stream");
        assertEquals(free[1], high[1], 1e-4f);
        snap.sample(-50f, 10f, 0f, outside);
        f.freeStream(-50f, 10f, free);
        assertEquals(free[0], outside[0], 1e-6f, "outside the window: free stream");
    }

    @Test
    void gustsVaryAroundOne() {
        float min = 9f, max = 0f;
        double sum = 0;
        int n = 0;
        for (float x = 0; x < 400; x += 0.7f) {
            float g = Gusts.factor(x, 13f, 5f, 6f, 0f, 0.35f, 18f, 3);
            min = Math.min(min, g);
            max = Math.max(max, g);
            sum += g;
            n++;
        }
        assertTrue(min >= 0.65f - 1e-4f && max <= 1.35f + 1e-4f, "bounded by the amplitude: " + min + ".." + max);
        assertTrue(max - min > 0.3f, "actually gusty: " + min + ".." + max);
        assertEquals(1.0, sum / n, 0.1);
        assertEquals(1f, Gusts.factor(1f, 2f, 3f, 0f, 0f, 0.35f, 18f, 3), "calm has no gusts");
        // the pattern travels with the wind: same value one wind-second downstream
        assertEquals(Gusts.factor(10f, 13f, 5f, 6f, 0f, 0.35f, 18f, 3), Gusts.factor(16f, 13f, 6f, 6f, 0f, 0.35f, 18f, 3), 1e-4f);
    }

    private static float[] centers(WindField f) {
        float[] a = new float[f.nx * f.ny * 2];
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) {
                a[2 * (i + j * f.nx)] = f.centerU(i, j);
                a[2 * (i + j * f.nx) + 1] = f.centerV(i, j);
            }
        return a;
    }

    private static boolean[] solids(WindField f) {
        boolean[] a = new boolean[f.nx * f.ny];
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) a[i + j * f.nx] = f.isSolid(i, j);
        return a;
    }
}
