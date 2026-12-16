package pzmod.fallingleaves.core.collide;

import java.util.Arrays;

/**
 * Obstacles of one horizontal region on one z level, at sub-tile resolution (plan §3.5): for each subcell the
 * obstacle height above the floor, how much air passes through it, and the surface type. The adapter fills one per
 * chunk level (8×8 tiles × 8×8 subcells, 0.125 m) from walls, fences, curbs, roofs and vehicles; the demo and tests
 * fill arbitrary scenes. The wind field resamples it to its own resolution ({@code WindField.setObstacles}) and the
 * leaf collision uses it with {@link Sdf}.
 *
 * <p>Coordinates are local metres from the grid's corner; subcell {@code (i, j)} covers
 * {@code [i·cell, (i+1)·cell) × [j·cell, (j+1)·cell)}. x grows east, y grows south, as in PZ world coordinates.
 */
public final class ObstacleGrid {
    /** Open ground, grass or dirt. */
    public static final byte SURFACE_GROUND = 0;
    public static final byte SURFACE_ASPHALT = 1;
    /** A curb step on a tile edge (~0.15 m). */
    public static final byte SURFACE_CURB = 2;
    public static final byte SURFACE_ROOF = 3;
    public static final byte SURFACE_WALL = 4;
    public static final byte SURFACE_FENCE = 5;
    public static final byte SURFACE_VEHICLE = 6;

    public final int width;
    public final int height;
    /** Subcell size in metres. */
    public final float cell;

    /** Obstacle height above the floor in metres; 0 = nothing stands here. */
    private final float[] obstacleHeight;
    /** Air permeability: 1 = open, 0 = solid, between = porous (chain-link fence, hedge). */
    private final float[] permeability;
    private final byte[] surface;

    public ObstacleGrid(int width, int height, float cell) {
        if (width <= 0 || height <= 0 || !(cell > 0f))
            throw new IllegalArgumentException("bad grid " + width + "x" + height + " cell " + cell);
        this.width = width;
        this.height = height;
        this.cell = cell;
        int n = width * height;
        obstacleHeight = new float[n];
        permeability = new float[n];
        surface = new byte[n];
        clear();
    }

    /** Open ground everywhere. */
    public void clear() {
        Arrays.fill(obstacleHeight, 0f);
        Arrays.fill(permeability, 1f);
        Arrays.fill(surface, SURFACE_GROUND);
    }

    public int index(int i, int j) {
        return i + j * width;
    }

    public boolean inside(int i, int j) {
        return i >= 0 && j >= 0 && i < width && j < height;
    }

    public void set(int i, int j, float obstacleHeightM, float perm, byte surfaceType) {
        int k = index(i, j);
        obstacleHeight[k] = Math.max(0f, obstacleHeightM);
        permeability[k] = clamp01(perm);
        surface[k] = surfaceType;
    }

    /**
     * Fills the rectangle {@code [x0, x1) × [y0, y1)} in metres, clipped to the grid; a subcell is filled when its
     * centre lies inside. Later fills overwrite earlier ones.
     */
    public void fillRect(float x0, float y0, float x1, float y1, float obstacleHeightM, float perm, byte surfaceType) {
        int i0 = Math.max(0, (int) Math.ceil(x0 / cell - 0.5f));
        int i1 = Math.min(width - 1, (int) Math.ceil(x1 / cell - 0.5f) - 1);
        int j0 = Math.max(0, (int) Math.ceil(y0 / cell - 0.5f));
        int j1 = Math.min(height - 1, (int) Math.ceil(y1 / cell - 0.5f) - 1);
        for (int j = j0; j <= j1; j++)
            for (int i = i0; i <= i1; i++)
                set(i, j, obstacleHeightM, perm, surfaceType);
    }

    public float obstacleHeight(int i, int j) {
        return obstacleHeight[index(i, j)];
    }

    public float permeability(int i, int j) {
        return permeability[index(i, j)];
    }

    public byte surface(int i, int j) {
        return surface[index(i, j)];
    }

    /** Copies everything from {@code other} (same size); no allocation. */
    public void copyFrom(ObstacleGrid other) {
        if (other.width != width || other.height != height || other.cell != cell)
            throw new IllegalArgumentException("grid size mismatch");
        System.arraycopy(other.obstacleHeight, 0, obstacleHeight, 0, obstacleHeight.length);
        System.arraycopy(other.permeability, 0, permeability, 0, permeability.length);
        System.arraycopy(other.surface, 0, surface, 0, surface.length);
    }

    /**
     * Moves the content by whole subcells: afterwards subcell {@code (i, j)} holds what was {@code (i + di, j + dj)}
     * (the window scrolled by {@code (di, dj)}). Subcells that scrolled in are open ground. No allocation.
     */
    public void shift(int di, int dj) {
        if (di == 0 && dj == 0) return;
        if (Math.abs(di) >= width || Math.abs(dj) >= height) {
            clear();
            return;
        }
        int w = width - Math.abs(di);
        int srcI = Math.max(0, di), dstI = Math.max(0, -di);
        // rows in an order that never overwrites a row still to be read
        if (dj >= 0) {
            for (int j = 0; j < height; j++) shiftRow(j, j + dj, srcI, dstI, w);
        } else {
            for (int j = height - 1; j >= 0; j--) shiftRow(j, j + dj, srcI, dstI, w);
        }
    }

    private void shiftRow(int j, int srcJ, int srcI, int dstI, int w) {
        int row = j * width;
        if (srcJ < 0 || srcJ >= height) {
            Arrays.fill(obstacleHeight, row, row + width, 0f);
            Arrays.fill(permeability, row, row + width, 1f);
            Arrays.fill(surface, row, row + width, SURFACE_GROUND);
            return;
        }
        int src = srcJ * width + srcI, dst = row + dstI;
        System.arraycopy(obstacleHeight, src, obstacleHeight, dst, w); // arraycopy handles overlap within a row
        System.arraycopy(permeability, src, permeability, dst, w);
        System.arraycopy(surface, src, surface, dst, w);
        int f0 = dstI == 0 ? row + w : row, f1 = dstI == 0 ? row + width : row + dstI;
        Arrays.fill(obstacleHeight, f0, f1, 0f);
        Arrays.fill(permeability, f0, f1, 1f);
        Arrays.fill(surface, f0, f1, SURFACE_GROUND);
    }

    /** Solid for collisions: something impermeable at least {@code minHeight} metres tall. */
    public boolean blocks(int i, int j, float minHeight) {
        int k = index(i, j);
        return permeability[k] <= 0f && obstacleHeight[k] > 0f && obstacleHeight[k] >= minHeight;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
