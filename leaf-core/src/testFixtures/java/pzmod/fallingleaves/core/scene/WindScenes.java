package pzmod.fallingleaves.core.scene;

import java.util.List;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.wind.WindField;
import pzmod.fallingleaves.core.wind.WindParams;

/**
 * Reference scenes of Stage 2 (plan §5): a 64 × 64 m window (128 × 128 wind cells of 0.5 m) with obstacles at the
 * adapter's resolution (0.125 m subcells), west wind 6 m/s. Shared by {@code WindScenarioTest} (metric thresholds) and
 * {@code leaf-demo} (PNG renders, CSV, benchmark).
 */
public final class WindScenes {
    public static final int CELLS = 128;
    public static final float CELL = 0.5f;
    public static final float SUBCELL = 0.125f;
    public static final float WIND = 6f;
    /** Wind step of the adapter's worker (20 Hz). */
    public static final float DT = 0.05f;
    /** 30 s of simulated time: enough for the wake to form and travel out of the window. */
    public static final int SPIN_UP_STEPS = 600;

    private WindScenes() {}

    /** A named metric region in window metres: {@code [x0, x1) × [y0, y1)}. */
    public record Region(String name, float x0, float y0, float x1, float y1) {}

    /**
     * @param shadow  lee region whose mean speed / background shows the wind shadow
     * @param vortex  region around a corner where the vortex should be strongest
     * @param channel region where the flow should speed up (gap between buildings); may be null
     */
    public record Scene(String name, ObstacleGrid grid, float windX, float windY, Region shadow, Region vortex, Region channel) {
        public List<Region> regions() {
            return channel == null ? List.of(shadow, vortex) : List.of(shadow, vortex, channel);
        }
    }

    public static List<Scene> all() {
        return List.of(lHouse(), gap(), fence());
    }

    /** L-shaped house, 6 m tall: main block 12 × 20 m, east wing 8 × 8 m on its south end. Lee corner east of the main block. */
    public static Scene lHouse() {
        ObstacleGrid g = grid();
        building(g, 20, 22, 32, 42);
        building(g, 32, 34, 40, 42);
        return new Scene("lhouse", g, WIND, 0f,
                new Region("lee corner", 33, 24, 39, 32),
                new Region("upwind corner", 17, 18, 24, 26),
                null);
    }

    /** Two buildings across the wind with a 5 m passage between them. */
    public static Scene gap() {
        ObstacleGrid g = grid();
        building(g, 26, 10, 34, 29.5f);
        building(g, 26, 34.5f, 34, 54);
        return new Scene("gap", g, WIND, 0f,
                new Region("lee of north block", 36, 13, 44, 26),
                new Region("north block corner", 23, 6, 30, 13),
                new Region("passage", 27, 30, 33, 34));
    }

    /** A 1.8 m chain-link fence (permeability 0.4) across the wind, next to a solid wooden fence of the same height. */
    public static Scene fence() {
        ObstacleGrid g = grid();
        g.fillRect(28, 8, 28.125f, 30, 1.8f, 0.4f, ObstacleGrid.SURFACE_FENCE);
        g.fillRect(28, 36, 28.125f, 56, 1.8f, 0f, ObstacleGrid.SURFACE_FENCE);
        return new Scene("fence", g, WIND, 0f,
                new Region("lee of chain-link", 29, 12, 35, 26),
                new Region("solid fence end", 26, 32, 31, 38),
                new Region("lee of solid fence", 29, 40, 35, 52));
    }

    /** Builds the field for {@code scene} and runs {@code steps} wind steps. */
    public static WindField run(Scene scene, WindParams params, int steps, int seed) {
        WindField f = new WindField(CELLS, CELLS, CELL, params, seed);
        f.setOrigin(0f, 0f);
        f.addObstacles(scene.grid(), 0f, 0f);
        f.finishObstacles();
        f.setBackground(scene.windX(), scene.windY());
        f.resetToBackground();
        for (int s = 0; s < steps; s++) f.step(DT);
        return f;
    }

    /** Mean wind speed over the open cells whose centres lie in {@code r}. */
    public static float meanSpeed(WindField f, Region r) {
        double sum = 0;
        int n = 0;
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++) {
                if (!in(f, r, i, j) || f.isSolid(i, j)) continue;
                float u = f.centerU(i, j), v = f.centerV(i, j);
                sum += Math.sqrt(u * u + v * v);
                n++;
            }
        return n == 0 ? 0f : (float) (sum / n);
    }

    /** Largest |vorticity| (1/s) over the cells whose centres lie in {@code r}. */
    public static float maxVorticity(WindField f, Region r) {
        float m = 0f;
        for (int j = 0; j < f.ny; j++)
            for (int i = 0; i < f.nx; i++)
                if (in(f, r, i, j)) m = Math.max(m, Math.abs(f.vorticityAt(i, j)));
        return m;
    }

    private static boolean in(WindField f, Region r, int i, int j) {
        float x = f.originX() + (i + 0.5f) * f.cell, y = f.originY() + (j + 0.5f) * f.cell;
        return x >= r.x0() && x < r.x1() && y >= r.y0() && y < r.y1();
    }

    private static ObstacleGrid grid() {
        int n = Math.round(CELLS * CELL / SUBCELL);
        return new ObstacleGrid(n, n, SUBCELL);
    }

    private static void building(ObstacleGrid g, float x0, float y0, float x1, float y1) {
        g.fillRect(x0, y0, x1, y1, 6f, 0f, ObstacleGrid.SURFACE_ROOF);
    }
}
