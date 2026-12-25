package pzmod.fallingleaves.core.leaf;

import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * Runs the heavy loops of {@link LeafSim} on a throw-away window so the JVM has compiled them before a world is
 * entered (DECISIONS D45): cold, the first full obstacle refresh takes 200–270 ms and the first scrolls 25–70 ms;
 * compiled, 20 and 4 ms. Meant for a background thread while the game starts; touches nothing shared.
 */
public final class LeafWarmUp {
    private static final int SUB = 8;

    private LeafWarmUp() {}

    /** {@code side} is the window in subcells; {@code rounds} full refreshes and scrolls (8 are enough). */
    public static void run(int side, int rounds) {
        ObstacleGrid grid = new ObstacleGrid(side, side, 1f / SUB);
        LeafSim sim = new LeafSim(grid, new LeafParams(), 3000, 1);
        int rng = 1;
        int chunk = 8 * SUB;
        for (int r = 0; r < rounds; r++) {
            // houses, walls and curbs, so that every branch of the distance and shelter passes is taken
            for (int k = 0; k < 24; k++) {
                rng = next(rng);
                int i = (rng >>> 4) % side, j = (rng >>> 14) % side;
                int w = k % 3 == 0 ? chunk / 2 : 1 + k % 4, h = k % 3 == 1 ? chunk / 2 : 1 + k % 5;
                float height = k % 4 == 0 ? 0.15f : 3f;
                byte surface = k % 4 == 0 ? ObstacleGrid.SURFACE_GROUND : ObstacleGrid.SURFACE_WALL;
                for (int y = j; y < Math.min(side, j + h); y++)
                    for (int x = i; x < Math.min(side, i + w); x++) grid.set(x, y, height, 0f, surface);
            }
            sim.obstaclesChanged();
            for (int k = 0; k < 20_000; k++) {
                rng = next(rng);
                sim.deposit.add((rng >>> 4) % side, (rng >>> 14) % side, k & 0xff, 0f);
            }
            int d = (r & 1) == 0 ? 2 * chunk : -2 * chunk;
            sim.scroll((r & 2) == 0 ? d : 0, (r & 2) == 0 ? 0 : d);
            while (sim.pendingObstacles() > 0) sim.refreshObstacles(1L);
            for (int k = 0; k < 12; k++) sim.step();
            sim.age(1f);
        }
    }

    private static int next(int x) {
        x ^= x << 13;
        x ^= x >>> 17;
        return x ^ x << 5;
    }
}
