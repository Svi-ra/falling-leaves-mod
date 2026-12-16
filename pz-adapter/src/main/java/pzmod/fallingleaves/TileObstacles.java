package pzmod.fallingleaves;

import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * What one world square contributes to the {@link ObstacleGrid} (plan §3.5), reduced to plain numbers so that the
 * layout is unit-tested without the game: {@code WorldScan} fills it from an {@code IsoGridSquare}, {@link #write}
 * stamps it into 8 × 8 subcells. Mutable and reused (no allocation per square).
 * <ul>
 * <li>Ground: surface type of the floor (ground, asphalt).</li>
 * <li>Building: a square inside a building is a block as tall as the building ({@link #blockHeight}, surface roof —
 *     leaves lie on it).</li>
 * <li>Solid object (furniture, crates outside): {@link #blockHeight} with surface wall (no floor).</li>
 * <li>North / west edge: wall or fence one subcell thick on the edge, with height and permeability.</li>
 * <li>Curbs: a low step one subcell wide along the edges in {@link #curbs} (mask of {@link Curbs}).</li>
 * <li>Tree trunk: a porous post at the centre.</li>
 * </ul>
 */
final class TileObstacles {
    static final int SUB = 8;
    /** Height of one PZ level, metres (√6, RECON §9 / FF Projection). */
    static final float LEVEL_M = 2.4494898f;
    static final float CURB_HEIGHT = 0.15f;
    /** A building is a block this much taller than its levels (pitched roofs in the wind); flat roofs are drawn lower. */
    static final float ROOF_LIFT = 0.5f;
    static final float TRUNK_HEIGHT = 2.0f;
    static final float TRUNK_PERM = 0.5f;

    byte ground;
    float blockHeight;
    /** Air permeability of the block: 0 = solid, between = porous (hedge). */
    float blockPerm;
    byte blockSurface;
    float northHeight;
    float northPerm;
    byte northSurface;
    float westHeight;
    float westPerm;
    byte westSurface;
    int curbs;
    boolean trunk;

    void reset() {
        ground = ObstacleGrid.SURFACE_GROUND;
        blockHeight = 0f;
        blockPerm = 0f;
        blockSurface = ObstacleGrid.SURFACE_WALL;
        northHeight = westHeight = 0f;
        northPerm = westPerm = 0f;
        northSurface = westSurface = ObstacleGrid.SURFACE_WALL;
        curbs = 0;
        trunk = false;
    }

    /** Order-sensitive hash of the content, to notice changed squares between scans. */
    int hash() {
        int h = ground;
        h = 31 * h + Float.floatToIntBits(blockHeight);
        h = 31 * h + Float.floatToIntBits(blockPerm);
        h = 31 * h + blockSurface;
        h = 31 * h + Float.floatToIntBits(northHeight);
        h = 31 * h + Float.floatToIntBits(northPerm);
        h = 31 * h + northSurface;
        h = 31 * h + Float.floatToIntBits(westHeight);
        h = 31 * h + Float.floatToIntBits(westPerm);
        h = 31 * h + westSurface;
        h = 31 * h + curbs;
        return 31 * h + (trunk ? 1 : 0);
    }

    /** Stamps the square into subcells {@code [i0, i0+8) × [j0, j0+8)} of {@code g}, overwriting them (clipped). */
    void write(ObstacleGrid g, int i0, int j0) {
        for (int j = 0; j < SUB; j++)
            for (int i = 0; i < SUB; i++) {
                int gi = i0 + i, gj = j0 + j;
                if (!g.inside(gi, gj)) continue;
                if (blockHeight > 0f) g.set(gi, gj, blockHeight, blockPerm, blockSurface);
                else g.set(gi, gj, 0f, 1f, ground);
            }
        if (blockHeight <= 0f) {
            if ((curbs & Curbs.N) != 0) line(g, i0, j0, true, 0, CURB_HEIGHT, 1f, ObstacleGrid.SURFACE_CURB);
            if ((curbs & Curbs.S) != 0) line(g, i0, j0, true, SUB - 1, CURB_HEIGHT, 1f, ObstacleGrid.SURFACE_CURB);
            if ((curbs & Curbs.W) != 0) line(g, i0, j0, false, 0, CURB_HEIGHT, 1f, ObstacleGrid.SURFACE_CURB);
            if ((curbs & Curbs.E) != 0) line(g, i0, j0, false, SUB - 1, CURB_HEIGHT, 1f, ObstacleGrid.SURFACE_CURB);
            if (trunk)
                for (int j = 3; j <= 4; j++)
                    for (int i = 3; i <= 4; i++)
                        if (g.inside(i0 + i, j0 + j)) g.set(i0 + i, j0 + j, TRUNK_HEIGHT, TRUNK_PERM, ObstacleGrid.SURFACE_WALL);
        }
        if (northHeight > 0f) line(g, i0, j0, true, 0, northHeight, northPerm, northSurface);
        if (westHeight > 0f) line(g, i0, j0, false, 0, westHeight, westPerm, westSurface);
    }

    /** A one-subcell line: along x at row {@code k} ({@code alongX}) or along y at column {@code k}. */
    private static void line(ObstacleGrid g, int i0, int j0, boolean alongX, int k, float h, float perm, byte surface) {
        for (int t = 0; t < SUB; t++) {
            int gi = alongX ? i0 + t : i0 + k, gj = alongX ? j0 + k : j0 + t;
            if (g.inside(gi, gj) && g.obstacleHeight(gi, gj) < h) g.set(gi, gj, h, perm, surface);
        }
    }
}
