package pzmod.fallingleaves.core.collide;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;
import org.junit.jupiter.api.Test;

/** {@link Sdf} against brute force, sign convention, gradient, and {@link ObstacleGrid#fillRect} coverage. */
class SdfTest {

    @Test
    void matchesBruteForceOnRandomMask() {
        int w = 41, h = 29;
        ObstacleGrid g = new ObstacleGrid(w, h, 0.125f);
        Random r = new Random(5);
        for (int k = 0; k < 60; k++) g.set(r.nextInt(w), r.nextInt(h), 1f + r.nextFloat(), 0f, ObstacleGrid.SURFACE_WALL);
        g.fillRect(1f, 1f, 2.5f, 2f, 3f, 0f, ObstacleGrid.SURFACE_WALL);
        Sdf sdf = new Sdf(w, h);
        sdf.compute(g, 0.5f);
        for (int j = 0; j < h; j++)
            for (int i = 0; i < w; i++) {
                boolean in = g.blocks(i, j, 0.5f);
                double best = Double.MAX_VALUE;
                for (int b = 0; b < h; b++)
                    for (int a = 0; a < w; a++)
                        if (g.blocks(a, b, 0.5f) != in) best = Math.min(best, Math.hypot(a - i, b - j));
                double expected = (in ? -1 : 1) * (best - 0.5) * g.cell;
                assertEquals(expected, sdf.at(i, j), 1e-4, "at " + i + "," + j);
            }
    }

    @Test
    void emptyGridIsFarAndLowObstaclesDoNotCount() {
        ObstacleGrid g = new ObstacleGrid(16, 16, 0.125f);
        g.fillRect(0f, 0f, 2f, 0.5f, 0.15f, 0f, ObstacleGrid.SURFACE_CURB);
        Sdf sdf = new Sdf(16, 16);
        sdf.compute(g, 0.3f);
        assertEquals(Sdf.FAR, sdf.at(3, 3));
        sdf.compute(g, 0.1f);
        assertEquals(-0.0625f, sdf.at(3, 3), 1e-6f, "curb counts with a low threshold");
    }

    @Test
    void wallGivesSignedDistanceAndOutwardGradient() {
        ObstacleGrid g = new ObstacleGrid(32, 32, 0.125f);
        g.fillRect(2f, 0f, 2.25f, 4f, 2.5f, 0f, ObstacleGrid.SURFACE_WALL); // wall, subcells 16..17
        Sdf sdf = new Sdf(32, 32);
        sdf.compute(g, 0.5f);
        assertEquals(0.5625f, sdf.at(22, 10), 1e-6f, "centre of subcell 22 is 4.5 subcells east of the wall face");
        assertEquals(-0.0625f, sdf.at(16, 10), 1e-6f);
        assertEquals(0.5f, sdf.sample(2.25f + 0.5f, 1.3f), 0.02f);
        float[] grad = new float[2];
        sdf.gradient(24, 10, grad);
        assertEquals(1f, grad[0], 1e-6f);
        assertEquals(0f, grad[1], 1e-6f);
        sdf.gradient(10, 10, grad);
        assertEquals(-1f, grad[0], 1e-6f);
    }

    @Test
    void fillRectCoversSubcellsByCentre() {
        ObstacleGrid g = new ObstacleGrid(16, 16, 0.125f);
        g.fillRect(0.1f, 0.25f, 0.5f, 0.375f, 1f, 0.5f, ObstacleGrid.SURFACE_FENCE);
        int n = 0;
        for (int j = 0; j < 16; j++)
            for (int i = 0; i < 16; i++)
                if (g.obstacleHeight(i, j) > 0f) {
                    n++;
                    assertTrue(i >= 1 && i <= 3 && j == 2, "subcell " + i + "," + j);
                    assertEquals(0.5f, g.permeability(i, j));
                    assertEquals(ObstacleGrid.SURFACE_FENCE, g.surface(i, j));
                }
        assertEquals(3, n);
        g.fillRect(-5f, -5f, 50f, 50f, 1f, 0f, ObstacleGrid.SURFACE_WALL); // clipped, no exception
        assertTrue(g.blocks(15, 15, 1f));
    }
}
