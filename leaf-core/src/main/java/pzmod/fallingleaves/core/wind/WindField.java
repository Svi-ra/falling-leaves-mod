package pzmod.fallingleaves.core.wind;

import java.util.Arrays;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * 2D wind near the ground in a square window around the player (plan §3.4, DECISIONS D7, D20): incompressible
 * "stable fluids" (Stam 1999), the method of PixelFlow's {@code DwFluid2D}, ported as an algorithm to the CPU.
 *
 * <p>Grid: {@code nx × ny} cells of {@code cell} metres on a staggered (MAC) layout — {@code u} on the vertical cell
 * faces, {@code v} on the horizontal ones — so "no flow into a wall" is a zero on the wall face and the projection
 * makes the discrete divergence exactly zero up to solver tolerance. The window's corner sits at world metres
 * {@code (originX, originY)} and moves in whole cells ({@link #scrollCells}).
 *
 * <p>One {@link #step}: semi-Lagrangian advection → forces (relaxation to the gusty background wind,
 * strong in a band along the window edge = open boundary, weak inside; vorticity confinement) → Brinkman drag in
 * porous cells → zero flow through solid faces → pressure projection (red-black SOR, warm start, ghost pressure 0
 * outside the window so air can leave and enter). Nothing allocates after construction.
 *
 * <p>Threading: owned by one thread (the adapter's 20 Hz worker); other threads read {@link WindSnapshot}s.
 */
public final class WindField {
    public final int nx;
    public final int ny;
    /** Cell size, metres. */
    public final float cell;
    public final WindParams params;
    private final int seed;

    private float originX;
    private float originY;
    private float time;
    private float bgX;
    private float bgY;

    private final float[] u;
    private final float[] v;
    private final float[] u0;
    private final float[] v0;
    /** Pressure (scaled by dt/ρ) with a one-cell ghost frame that stays 0 (open boundary); see {@link #pi}. */
    private final float[] p;
    private final float[] div;
    private final float[] curl;
    private final float[] fx;
    private final float[] fy;

    /** 1 where the cell blocks the wind. */
    private final byte[] solid;
    /** Effective permeability of open cells, 1 = free air. */
    private final float[] perm;
    /** Tallest obstacle in the cell, metres. */
    private final float[] cellHeight;
    /** Tallest obstacle within {@link WindParams#shelterRadiusCells}, metres (vertical blend, plan §3.4). */
    private final float[] shelter;
    private final float[] scratch;
    /** Per cell: 1 where the left / right / upper (j−1) / lower (j+1) neighbour takes part in the pressure solve, 0 if solid. */
    private final float[] wl;
    private final float[] wr;
    private final float[] wu;
    private final float[] wd;
    /** 1 where all four weights are 1 (fast path of the pressure solve). */
    private final byte[] open4;
    /** Per open cell: 1 / number of non-solid sides (outside the window counts, with pressure 0). */
    private final float[] invSides;

    /** Gust multiplier at cell centres for the current step. */
    private final float[] gust;
    /** 1 where a u / v face touches a solid cell (flow through it is zero). */
    private final byte[] uSolid;
    private final byte[] vSolid;

    /** Scratch of {@link #slidingMax}. */
    private final int[] maxQueue;

    private final float[] rampU;
    private final float[] rampV;
    private int rampBand = -1;

    public WindField(int nx, int ny, float cell, WindParams params, int seed) {
        if (nx < 4 || ny < 4 || !(cell > 0f)) throw new IllegalArgumentException("bad wind grid " + nx + "x" + ny);
        this.nx = nx;
        this.ny = ny;
        this.cell = cell;
        this.params = params;
        this.seed = seed;
        int nu = (nx + 1) * ny, nv = nx * (ny + 1), nc = nx * ny;
        u = new float[nu];
        v = new float[nv];
        u0 = new float[Math.max(nu, nc)];
        v0 = new float[Math.max(nv, nc)];
        p = new float[(nx + 2) * (ny + 2)];
        div = new float[nc];
        curl = new float[nc];
        fx = new float[nc];
        fy = new float[nc];
        solid = new byte[nc];
        perm = new float[nc];
        cellHeight = new float[nc];
        shelter = new float[nc];
        scratch = new float[nc];
        wl = new float[nc];
        wr = new float[nc];
        wu = new float[nc];
        wd = new float[nc];
        open4 = new byte[nc];
        invSides = new float[nc];
        gust = new float[nc];
        maxQueue = new int[Math.max(nx, ny)];
        uSolid = new byte[nu];
        vSolid = new byte[nv];
        rampU = new float[nu];
        rampV = new float[nv];
        clearObstacles();
        finishObstacles();
    }

    // ---------------------------------------------------------------- setup

    public void setOrigin(float worldX, float worldY) {
        originX = worldX;
        originY = worldY;
    }

    public float originX() { return originX; }
    public float originY() { return originY; }
    public float time() { return time; }
    public float backgroundX() { return bgX; }
    public float backgroundY() { return bgY; }
    public int seed() { return seed; }

    /** Background (free-stream) wind in m/s, world axes (x east, y south). */
    public void setBackground(float wx, float wy) {
        bgX = wx;
        bgY = wy;
    }

    /** Sets the whole field to the current background wind and zeroes pressure (initial state, teleports). */
    public void resetToBackground() {
        for (int j = 0; j < ny; j++)
            for (int i = 0; i <= nx; i++)
                u[ui(i, j)] = uBlocked(i, j) ? 0f : bgX;
        for (int j = 0; j <= ny; j++)
            for (int i = 0; i < nx; i++)
                v[vi(i, j)] = vBlocked(i, j) ? 0f : bgY;
        Arrays.fill(p, 0f);
    }

    /** Starts a new obstacle layout: everything open. Follow with {@link #addObstacles} calls and {@link #finishObstacles}. */
    public void clearObstacles() {
        Arrays.fill(solid, (byte) 0);
        Arrays.fill(perm, 1f);
        Arrays.fill(cellHeight, 0f);
    }

    /**
     * Merges the obstacles of {@code grid}, whose corner is at world metres {@code (gridX, gridY)}, into the window.
     * A wind cell blocks when any subcell centred in it is impermeable and at least {@link WindParams#minBlockHeight}
     * tall (thin walls must not leak); lower or porous subcells lower the cell's permeability.
     */
    public void addObstacles(ObstacleGrid grid, float gridX, float gridY) {
        params.clamp();
        float minBlock = params.minBlockHeight;
        float gc = grid.cell;
        for (int sj = 0; sj < grid.height; sj++) {
            float wy = gridY + (sj + 0.5f) * gc - originY;
            int j = (int) Math.floor(wy / cell);
            if (j < 0 || j >= ny) continue;
            for (int si = 0; si < grid.width; si++) {
                float hgt = grid.obstacleHeight(si, sj);
                float pm = grid.permeability(si, sj);
                if (hgt <= 0f || pm >= 1f) continue;
                float wx = gridX + (si + 0.5f) * gc - originX;
                int i = (int) Math.floor(wx / cell);
                if (i < 0 || i >= nx) continue;
                int c = ci(i, j);
                if (hgt > cellHeight[c]) cellHeight[c] = hgt;
                if (pm <= 0f && hgt >= minBlock) {
                    solid[c] = 1;
                } else {
                    float eff = 1f - (1f - pm) * Math.min(1f, hgt / minBlock);
                    if (eff < perm[c]) perm[c] = eff;
                }
            }
        }
    }

    /** Rebuilds solver masks and shelter heights after obstacle changes; zeroes flow through new solid faces. */
    public void finishObstacles() {
        params.clamp();
        for (int j = 0; j < ny; j++) {
            for (int i = 0; i < nx; i++) {
                int c = ci(i, j);
                if (solid[c] != 0) {
                    wl[c] = wr[c] = wu[c] = wd[c] = 0f;
                    open4[c] = 0;
                    invSides[c] = 0f;
                    p[pi(i, j)] = 0f;
                    continue;
                }
                // a side outside the window counts with ghost pressure 0; a solid neighbour drops out (no flux)
                wl[c] = i == 0 || solid[c - 1] == 0 ? 1f : 0f;
                wr[c] = i == nx - 1 || solid[c + 1] == 0 ? 1f : 0f;
                wu[c] = j == 0 || solid[c - nx] == 0 ? 1f : 0f;
                wd[c] = j == ny - 1 || solid[c + nx] == 0 ? 1f : 0f;
                float sides = wl[c] + wr[c] + wu[c] + wd[c];
                invSides[c] = sides == 0f ? 0f : 1f / sides;
                open4[c] = (byte) (sides == 4f ? 1 : 0);
            }
        }
        for (int j = 0; j < ny; j++)
            for (int i = 0; i <= nx; i++) {
                boolean b = (i > 0 && solid[ci(i - 1, j)] != 0) || (i < nx && solid[ci(i, j)] != 0);
                uSolid[ui(i, j)] = (byte) (b ? 1 : 0);
                if (b) u[ui(i, j)] = 0f;
            }
        for (int j = 0; j <= ny; j++)
            for (int i = 0; i < nx; i++) {
                boolean b = (j > 0 && solid[ci(i, j - 1)] != 0) || (j < ny && solid[ci(i, j)] != 0);
                vSolid[vi(i, j)] = (byte) (b ? 1 : 0);
                if (b) v[vi(i, j)] = 0f;
            }
        computeShelter(params.shelterRadiusCells);
    }

    /**
     * Moves the window by whole cells: afterwards cell {@code (i, j)} holds what was cell {@code (i + di, j + dj)}.
     * Cells that scrolled in get the background wind and no obstacles; the caller re-adds obstacles
     * ({@link #clearObstacles}/{@link #addObstacles}/{@link #finishObstacles}) for the new window.
     */
    public void scrollCells(int di, int dj) {
        if (di == 0 && dj == 0) return;
        originX += di * cell;
        originY += dj * cell;
        shift(u, u0, nx + 1, ny, di, dj, bgX);
        shift(v, v0, nx, ny + 1, di, dj, bgY);
        Arrays.fill(p, 0f); // warm start lost for one step
        shift(perm, u0, nx, ny, di, dj, 1f);
        shift(cellHeight, u0, nx, ny, di, dj, 0f);
        for (int c = 0; c < solid.length; c++) u0[c] = solid[c];
        shift(u0, v0, nx, ny, di, dj, 0f); // u0 now holds shifted solid flags
        for (int c = 0; c < solid.length; c++) solid[c] = (byte) (u0[c] != 0f ? 1 : 0);
        finishObstacles();
    }

    // ---------------------------------------------------------------- step

    /** Advances the field by {@code dt} seconds (the adapter uses 0.05 s at 20 Hz). */
    public void step(float dt) {
        params.clamp();
        if (!(dt > 0f)) return;
        if (rampBand != params.borderBandCells) computeRamps(params.borderBandCells);
        advect(dt);
        relaxToBackground(dt);
        if (params.vorticity > 0f) confineVorticity(dt);
        porousDrag(dt);
        project();
        time += dt;
    }

    private void advect(float dt) {
        System.arraycopy(u, 0, u0, 0, u.length);
        System.arraycopy(v, 0, v0, 0, v.length);
        float h = cell;
        for (int j = 0; j < ny; j++) {
            for (int i = 0; i <= nx; i++) {
                int k = ui(i, j);
                if (uBlocked(i, j)) { u[k] = 0f; continue; }
                int ia = Math.max(i - 1, 0), ib = Math.min(i, nx - 1);
                float vv = 0.25f * (v0[vi(ia, j)] + v0[vi(ib, j)] + v0[vi(ia, j + 1)] + v0[vi(ib, j + 1)]);
                float gx = i - dt * u0[k] / h;
                float gy = j - dt * vv / h; // u lives at (i, j + 0.5) → grid row j
                u[k] = bilinear(u0, nx + 1, ny, gx, gy);
            }
        }
        for (int j = 0; j <= ny; j++) {
            for (int i = 0; i < nx; i++) {
                int k = vi(i, j);
                if (vBlocked(i, j)) { v[k] = 0f; continue; }
                int ja = Math.max(j - 1, 0), jb = Math.min(j, ny - 1);
                float uu = 0.25f * (u0[ui(i, ja)] + u0[ui(i + 1, ja)] + u0[ui(i, jb)] + u0[ui(i + 1, jb)]);
                float gx = i - dt * uu / h; // v lives at (i + 0.5, j) → grid column i
                float gy = j - dt * v0[k] / h;
                v[k] = bilinear(v0, nx, ny + 1, gx, gy);
            }
        }
    }

    private void relaxToBackground(float dt) {
        computeGusts();
        float inner = params.interiorRelax, border = params.borderRelax;
        for (int j = 0; j < ny; j++) {
            int row = j * nx;
            for (int i = 0; i <= nx; i++) {
                int k = ui(i, j);
                if (uSolid[k] != 0) continue;
                float rate = inner + border * rampU[k];
                float a = rate * dt / (1f + rate * dt);
                float g = 0.5f * (gust[row + Math.max(i - 1, 0)] + gust[row + Math.min(i, nx - 1)]);
                u[k] += (bgX * g - u[k]) * a;
            }
        }
        for (int j = 0; j <= ny; j++) {
            int ra = Math.max(j - 1, 0) * nx, rb = Math.min(j, ny - 1) * nx;
            for (int i = 0; i < nx; i++) {
                int k = vi(i, j);
                if (vSolid[k] != 0) continue;
                float rate = inner + border * rampV[k];
                float a = rate * dt / (1f + rate * dt);
                float g = 0.5f * (gust[ra + i] + gust[rb + i]);
                v[k] += (bgY * g - v[k]) * a;
            }
        }
    }

    /** Gust multipliers at cell centres ({@link Gusts#factor}, unrolled: one noise pair per cell, not per face). */
    private void computeGusts() {
        float speed = (float) Math.sqrt(bgX * bgX + bgY * bgY);
        float amp = params.gustAmplitude, len = params.gustLength;
        if (speed < 1e-4f || amp <= 0f) {
            Arrays.fill(gust, 1f);
            return;
        }
        float dx = bgX / speed, dy = bgY / speed, h = cell;
        int seed2 = seed ^ 0x5bd1e995;
        for (int j = 0; j < ny; j++) {
            float y = originY + (j + 0.5f) * h;
            for (int i = 0; i < nx; i++) {
                float x = originX + (i + 0.5f) * h;
                float along = (x * dx + y * dy - speed * time) / len;
                float across = (-x * dy + y * dx) / (len * 2.5f);
                float n = Gusts.noise(along, seed) * (0.6f + 0.4f * Gusts.noise(across + 0.37f * along, seed2));
                gust[ci(i, j)] = Math.max(0f, 1f + amp * n);
            }
        }
    }

    private void confineVorticity(float dt) {
        float h = cell;
        // cell-centred velocity into fx/fy (temporarily), curl into curl[]
        for (int j = 0; j < ny; j++)
            for (int i = 0; i < nx; i++) {
                int c = ci(i, j);
                fx[c] = 0.5f * (u[ui(i, j)] + u[ui(i + 1, j)]);
                fy[c] = 0.5f * (v[vi(i, j)] + v[vi(i, j + 1)]);
            }
        Arrays.fill(curl, 0f);
        for (int j = 1; j < ny - 1; j++)
            for (int i = 1; i < nx - 1; i++) {
                int c = ci(i, j);
                if (solid[c] != 0) continue;
                curl[c] = ((fy[c + 1] - fy[c - 1]) - (fx[c + nx] - fx[c - nx])) / (2f * h);
            }
        Arrays.fill(fx, 0f);
        Arrays.fill(fy, 0f);
        float eps = params.vorticity * h;
        for (int j = 1; j < ny - 1; j++)
            for (int i = 1; i < nx - 1; i++) {
                int c = ci(i, j);
                if (solid[c] != 0) continue;
                float gx = Math.abs(curl[c + 1]) - Math.abs(curl[c - 1]);
                float gy = Math.abs(curl[c + nx]) - Math.abs(curl[c - nx]);
                float len = (float) Math.sqrt(gx * gx + gy * gy) + 1e-6f;
                float w = curl[c];
                fx[c] = eps * (gy / len) * w;
                fy[c] = -eps * (gx / len) * w;
            }
        for (int j = 0; j < ny; j++)
            for (int i = 1; i < nx; i++)
                if (!uBlocked(i, j)) u[ui(i, j)] += dt * 0.5f * (fx[ci(i - 1, j)] + fx[ci(i, j)]);
        for (int j = 1; j < ny; j++)
            for (int i = 0; i < nx; i++)
                if (!vBlocked(i, j)) v[vi(i, j)] += dt * 0.5f * (fy[ci(i, j - 1)] + fy[ci(i, j)]);
    }

    private void porousDrag(float dt) {
        float drag = params.porousDrag;
        if (drag <= 0f) return;
        for (int j = 0; j < ny; j++)
            for (int i = 0; i <= nx; i++) {
                float pm = Math.min(i > 0 ? perm[ci(i - 1, j)] : 1f, i < nx ? perm[ci(i, j)] : 1f);
                if (pm < 1f) u[ui(i, j)] /= 1f + dt * drag * (1f - pm);
            }
        for (int j = 0; j <= ny; j++)
            for (int i = 0; i < nx; i++) {
                float pm = Math.min(j > 0 ? perm[ci(i, j - 1)] : 1f, j < ny ? perm[ci(i, j)] : 1f);
                if (pm < 1f) v[vi(i, j)] /= 1f + dt * drag * (1f - pm);
            }
    }

    /** Makes the face velocities divergence-free (pressure scaled by dt/ρ, so the step size drops out). */
    private void project() {
        float h = cell, h2 = cell * cell;
        computeDivergence();
        float w = params.sor;
        int iters = params.pressureIterations;
        int stride = nx + 2;
        for (int c = 0; c < div.length; c++) div[c] *= h2; // right-hand side, reused by every sweep
        // red-black SOR, branch-free: solid cells have inv 0 and weight 0 for their neighbours, so p stays 0 there
        for (int it = 0; it < iters; it++) {
            for (int color = 0; color < 2; color++) {
                for (int j = 0; j < ny; j++) {
                    int row = j * nx, prow = (j + 1) * stride + 1;
                    for (int i = (j + color) & 1; i < nx; i += 2) {
                        int c = row + i, k = prow + i;
                        float pk = p[k];
                        if (open4[c] != 0) { // most cells: four open neighbours
                            p[k] = pk + w * ((p[k - 1] + p[k + 1] + p[k - stride] + p[k + stride] - div[c]) * 0.25f - pk);
                        } else {
                            float sum = wl[c] * p[k - 1] + wr[c] * p[k + 1] + wu[c] * p[k - stride] + wd[c] * p[k + stride];
                            p[k] = pk + w * ((sum - div[c]) * invSides[c] - pk);
                        }
                    }
                }
            }
        }
        float invH = 1f / h;
        for (int j = 0; j < ny; j++) {
            int prow = (j + 1) * stride; // p[prow + i] is the cell left of face i (ghost at i = 0)
            for (int i = 0; i <= nx; i++) {
                int k = ui(i, j);
                if (uSolid[k] == 0) u[k] -= (p[prow + i + 1] - p[prow + i]) * invH;
            }
        }
        for (int j = 0; j <= ny; j++) {
            int pa = j * stride + 1, pb = (j + 1) * stride + 1;
            for (int i = 0; i < nx; i++) {
                int k = vi(i, j);
                if (vSolid[k] == 0) v[k] -= (p[pb + i] - p[pa + i]) * invH;
            }
        }
    }

    private void computeDivergence() {
        float inv = 1f / cell;
        for (int j = 0; j < ny; j++)
            for (int i = 0; i < nx; i++) {
                int c = ci(i, j);
                div[c] = solid[c] != 0 ? 0f
                        : (u[ui(i + 1, j)] - u[ui(i, j)] + v[vi(i, j + 1)] - v[vi(i, j)]) * inv;
            }
    }

    // ---------------------------------------------------------------- queries

    /** Largest |divergence| over open cells, 1/s (tests, overlay). */
    public float maxDivergence() {
        computeDivergence();
        float m = 0f;
        for (float d : div) m = Math.max(m, Math.abs(d));
        return m;
    }

    /** Free-stream (background × gust) wind at world metres {@code (x, y)} now, into {@code out[0..1]}. */
    public void freeStream(float x, float y, float[] out) {
        float g = Gusts.factor(x, y, time, bgX, bgY, params.gustAmplitude, params.gustLength, seed);
        out[0] = bgX * g;
        out[1] = bgY * g;
    }

    /** Ground-layer wind at world metres {@code (x, y)} into {@code out[0..1]}; free stream outside the window. */
    public void sample(float x, float y, float[] out) {
        float lx = (x - originX) / cell, ly = (y - originY) / cell;
        if (lx < 0f || ly < 0f || lx > nx || ly > ny) {
            freeStream(x, y, out);
            return;
        }
        int ci = Math.min((int) lx, nx - 1), cj = Math.min((int) ly, ny - 1);
        if (solid[ci(ci, cj)] != 0) {
            out[0] = 0f;
            out[1] = 0f;
            return;
        }
        out[0] = bilinear(u, nx + 1, ny, lx, ly - 0.5f);
        out[1] = bilinear(v, nx, ny + 1, lx - 0.5f, ly);
    }

    public boolean isSolid(int i, int j) { return solid[ci(i, j)] != 0; }
    public float permeability(int i, int j) { return perm[ci(i, j)]; }
    public float shelterHeight(int i, int j) { return shelter[ci(i, j)]; }
    /** x-velocity on the left face of cell {@code (i, j)}; {@code i == nx} is the right edge of the window. */
    public float faceU(int i, int j) { return u[ui(i, j)]; }
    /** y-velocity on the top face of cell {@code (i, j)}; {@code j == ny} is the bottom edge of the window. */
    public float faceV(int i, int j) { return v[vi(i, j)]; }
    public float centerU(int i, int j) { return 0.5f * (u[ui(i, j)] + u[ui(i + 1, j)]); }
    public float centerV(int i, int j) { return 0.5f * (v[vi(i, j)] + v[vi(i, j + 1)]); }

    /** Vorticity (curl) at the centre of cell {@code (i, j)}, 1/s; 0 on the window edge and in solids. */
    public float vorticityAt(int i, int j) {
        if (i <= 0 || j <= 0 || i >= nx - 1 || j >= ny - 1 || solid[ci(i, j)] != 0) return 0f;
        return ((centerV(i + 1, j) - centerV(i - 1, j)) - (centerU(i, j + 1) - centerU(i, j - 1))) / (2f * cell);
    }

    /** Copies cell-centred state for readers on other threads. */
    void copyCenters(float[] cu, float[] cv, float[] shelterOut) {
        for (int j = 0; j < ny; j++)
            for (int i = 0; i < nx; i++) {
                int c = ci(i, j);
                cu[c] = solid[c] != 0 ? 0f : centerU(i, j);
                cv[c] = solid[c] != 0 ? 0f : centerV(i, j);
            }
        System.arraycopy(shelter, 0, shelterOut, 0, shelter.length);
    }

    // ---------------------------------------------------------------- helpers

    private int ui(int i, int j) { return i + j * (nx + 1); }
    private int vi(int i, int j) { return i + j * nx; }
    private int ci(int i, int j) { return i + j * nx; }
    /** Index of cell {@code (i, j)} in the padded pressure array; i, j ∈ [−1, n] (−1 and n are the ghost frame). */
    private int pi(int i, int j) { return (i + 1) + (j + 1) * (nx + 2); }

    private boolean uBlocked(int i, int j) {
        return uSolid[ui(i, j)] != 0;
    }

    private boolean vBlocked(int i, int j) {
        return vSolid[vi(i, j)] != 0;
    }

    /** Bilinear sample of a {@code w × hgt} array at fractional index {@code (gx, gy)}, clamped to the array. */
    private static float bilinear(float[] a, int w, int hgt, float gx, float gy) {
        if (gx < 0f) gx = 0f; else if (gx > w - 1) gx = w - 1;
        if (gy < 0f) gy = 0f; else if (gy > hgt - 1) gy = hgt - 1;
        int i0 = Math.min((int) gx, w - 2), j0 = Math.min((int) gy, hgt - 2);
        float tx = gx - i0, ty = gy - j0;
        int k = i0 + j0 * w;
        float top = a[k] + (a[k + 1] - a[k]) * tx;
        float bot = a[k + w] + (a[k + w + 1] - a[k + w]) * tx;
        return top + (bot - top) * ty;
    }

    private void computeRamps(int band) {
        rampBand = band;
        for (int j = 0; j < ny; j++)
            for (int i = 0; i <= nx; i++)
                rampU[ui(i, j)] = ramp(Math.min(i, nx - i), Math.min(j + 0.5f, ny - j - 0.5f), band);
        for (int j = 0; j <= ny; j++)
            for (int i = 0; i < nx; i++)
                rampV[vi(i, j)] = ramp(Math.min(i + 0.5f, nx - i - 0.5f), Math.min(j, ny - j), band);
    }

    private static float ramp(float dx, float dy, int band) {
        float d = Math.min(dx, dy);
        float t = 1f - d / band;
        return t <= 0f ? 0f : (t >= 1f ? 1f : t * t);
    }

    /** Separable square max filter of cell heights: linear in the grid whatever the radius (D39). */
    private void computeShelter(int r) {
        for (int j = 0; j < ny; j++) slidingMax(cellHeight, scratch, j * nx, 1, nx, r);
        for (int i = 0; i < nx; i++) slidingMax(scratch, shelter, i, nx, ny, r);
    }

    /** {@code dst[k] = max(src[k − r .. k + r])} along one line of {@code n} cells, with a queue of falling maxima. */
    private void slidingMax(float[] src, float[] dst, int start, int step, int n, int r) {
        int[] q = maxQueue;
        int head = 0, tail = 0, in = 0;
        for (int k = 0; k < n; k++) {
            for (int e = Math.min(n - 1, k + r); in <= e; in++) {
                float v = src[start + in * step];
                while (tail > head && src[start + q[tail - 1] * step] <= v) tail--;
                q[tail++] = in;
            }
            while (q[head] < k - r) head++;
            dst[start + k * step] = src[start + q[head] * step];
        }
    }

    /** dst ← src shifted so that new (i, j) = old (i + di, j + dj); {@code tmp} must hold w·h floats. */
    private static void shift(float[] a, float[] tmp, int w, int h, int di, int dj, float fill) {
        System.arraycopy(a, 0, tmp, 0, w * h);
        for (int j = 0; j < h; j++) {
            int sj = j + dj;
            for (int i = 0; i < w; i++) {
                int si = i + di;
                a[i + j * w] = (si >= 0 && si < w && sj >= 0 && sj < h) ? tmp[si + sj * w] : fill;
            }
        }
    }
}
