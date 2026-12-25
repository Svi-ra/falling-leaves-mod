package pzmod.fallingleaves.core.scene;

import java.util.List;
import java.util.SplittableRandom;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.leaf.LeafSim;
import pzmod.fallingleaves.core.scene.WindScenes.Region;
import pzmod.fallingleaves.core.wind.WindField;
import pzmod.fallingleaves.core.wind.WindParams;
import pzmod.fallingleaves.core.wind.WindSnapshot;

/**
 * Reference scenes of Stage 3 (plan §5): leaves fall from a band of "trees" (or evenly from the sky), the wind field
 * of {@link WindScenes} carries them, they pile up where the scene shelters or stops them. Shared by
 * {@code LeafScenarioTest} (thresholds) and {@code leaf-demo} (PNG sequences, CSV, benchmark).
 */
public final class LeafScenes {
    public static final int CAPACITY = 4096;
    /** Leaf steps per wind step: wind at 20 Hz, leaves at 60 Hz, as in the adapter. */
    public static final int LEAF_STEPS_PER_WIND = 3;

    private LeafScenes() {}

    /** Where new leaves appear: a box in window metres, heights in metres. */
    public record Source(float x0, float y0, float x1, float y1, float z0, float z1) {}

    /**
     * @param target  region where leaves should collect (lee corner, curb strip, field centre)
     * @param compare reference region (open ground / street / whole field); may be null
     */
    public record Scene(String name, ObstacleGrid grid, float windX, float windY, Source source, float leavesPerSecond,
                        float emitSeconds, float totalSeconds, Region target, Region compare) {
        public List<Region> regions() {
            return compare == null ? List.of(target) : List.of(target, compare);
        }
    }

    public static List<Scene> all() {
        return List.of(lHouse(), curb(), field());
    }

    /** The L-house of {@link WindScenes}, west wind 10.5 m/s, trees along the west edge. */
    public static Scene lHouse() {
        WindScenes.Scene w = WindScenes.lHouse();
        return new Scene("lhouse", w.grid(), 10.5f, 0f, new Source(2, 6, 14, 58, 4, 10), 300f, 20f, 60f,
                w.shadow(), new Region("open south", 20, 46, 44, 58));
    }

    /**
     * A street (asphalt, west half) along a 0.15 m curb with a raised lawn east of it, west wind 8 m/s: leaves
     * skitter over the asphalt and stop at the curb. The trees are low, or the wind carries the leaves over the
     * whole street before they land.
     */
    public static Scene curb() {
        ObstacleGrid g = grid();
        g.fillRect(0, 0, 32, 64, 0f, 1f, ObstacleGrid.SURFACE_ASPHALT);
        g.fillRect(32, 0, 64, 64, 0.15f, 1f, ObstacleGrid.SURFACE_GROUND);
        g.fillRect(32, 0, 32.125f, 64, 0.15f, 1f, ObstacleGrid.SURFACE_CURB);
        return new Scene("curb", g, 8f, 0f, new Source(2, 4, 12, 60, 2, 5.7f), 300f, 20f, 60f,
                new Region("curb strip", 31, 8, 32, 56), new Region("street", 14, 8, 30, 56));
    }

    /** Open field, light wind 1.5 m/s (below the lift-off threshold), leaves falling evenly over the whole window. */
    public static Scene field() {
        return new Scene("field", grid(), 1.5f, 0f, new Source(0, 0, 64, 64, 6, 10), 400f, 30f, 45f,
                new Region("centre", 20, 16, 48, 48), null);
    }

    /** A running scene: wind field at 20 Hz, leaves at 60 Hz, emission at the scene's rate. */
    public static final class Run {
        public final Scene scene;
        public final WindField wind;
        public final WindSnapshot snapshot;
        public final LeafSim sim;
        private final SplittableRandom random;
        private float emitDebt;
        private int steps;

        public Run(Scene scene, LeafParams leafParams, int seed) {
            this.scene = scene;
            wind = WindScenes.run(new WindScenes.Scene(scene.name(), scene.grid(), scene.windX(), scene.windY(),
                    scene.target(), scene.target(), null), new WindParams(), 200, seed);
            snapshot = WindSnapshot.of(wind);
            sim = new LeafSim(scene.grid(), leafParams, CAPACITY, seed);
            sim.setOrigin(0f, 0f);
            sim.setWind(snapshot);
            sim.setAmbientWind((float) Math.hypot(scene.windX(), scene.windY()));
            random = new SplittableRandom(seed);
        }

        public float time() {
            return steps * sim.params.dt;
        }

        /** One leaf step (and a wind step every third). */
        public void step() {
            float dt = sim.params.dt;
            if (time() < scene.emitSeconds()) {
                emitDebt += scene.leavesPerSecond() * dt;
                Source s = scene.source();
                while (emitDebt >= 1f) {
                    emitDebt -= 1f;
                    sim.emit(lerp(s.x0(), s.x1()), lerp(s.y0(), s.y1()), lerp(s.z0(), s.z1()), 0f, 0f, 0f,
                            random.nextInt(8), 0f);
                }
            }
            if (steps % LEAF_STEPS_PER_WIND == 0) {
                wind.step(dt * LEAF_STEPS_PER_WIND);
                snapshot.copyFrom(wind);
            }
            sim.step();
            steps++;
        }

        /** Runs until {@code seconds} of scene time. */
        public void runUntil(float seconds) {
            while (time() < seconds - 1e-4f) step();
        }

        private float lerp(float a, float b) {
            return a + (b - a) * (float) random.nextDouble();
        }
    }

    /** Lying leaves per m² in {@code r}. */
    public static float density(DepositGrid d, Region r) {
        long sum = 0;
        int cells = 0;
        for (int j = 0; j < d.height; j++)
            for (int i = 0; i < d.width; i++) {
                float x = (i + 0.5f) * d.cell, y = (j + 0.5f) * d.cell;
                if (x < r.x0() || x >= r.x1() || y < r.y0() || y >= r.y1()) continue;
                sum += d.count(i, j);
                cells++;
            }
        return cells == 0 ? 0f : sum / (cells * d.cell * d.cell);
    }

    /** Lying leaves in {@code r}. */
    public static long countIn(DepositGrid d, Region r) {
        long sum = 0;
        for (int j = 0; j < d.height; j++)
            for (int i = 0; i < d.width; i++) {
                float x = (i + 0.5f) * d.cell, y = (j + 0.5f) * d.cell;
                if (x >= r.x0() && x < r.x1() && y >= r.y0() && y < r.y1()) sum += d.count(i, j);
            }
        return sum;
    }

    /**
     * Coefficient of variation of the lying-leaf counts over square blocks of {@code block} metres tiling {@code r},
     * and the Poisson expectation 1/√mean for comparison: {@code {cv, poissonCv, meanPerBlock}}.
     */
    public static float[] blockVariation(DepositGrid d, Region r, float block) {
        int bx = (int) ((r.x1() - r.x0()) / block), by = (int) ((r.y1() - r.y0()) / block);
        double[] sums = new double[bx * by];
        for (int j = 0; j < d.height; j++)
            for (int i = 0; i < d.width; i++) {
                float x = (i + 0.5f) * d.cell - r.x0(), y = (j + 0.5f) * d.cell - r.y0();
                int a = (int) Math.floor(x / block), b = (int) Math.floor(y / block);
                if (x < 0 || y < 0 || a >= bx || b >= by) continue;
                sums[a + b * bx] += d.count(i, j);
            }
        double mean = 0;
        for (double s : sums) mean += s;
        mean /= sums.length;
        double var = 0;
        for (double s : sums) var += (s - mean) * (s - mean);
        var /= sums.length;
        return new float[] {(float) (Math.sqrt(var) / mean), (float) (1.0 / Math.sqrt(mean)), (float) mean};
    }

    private static ObstacleGrid grid() {
        int n = Math.round(WindScenes.CELLS * WindScenes.CELL / WindScenes.SUBCELL);
        return new ObstacleGrid(n, n, WindScenes.SUBCELL);
    }
}
