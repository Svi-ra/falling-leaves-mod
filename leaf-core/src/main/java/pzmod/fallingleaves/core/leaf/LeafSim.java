package pzmod.fallingleaves.core.leaf;

import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.collide.Sdf;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.deposit.ShelterMap;
import pzmod.fallingleaves.core.wind.WindSampler;

/**
 * Leaves of one region and z level (plan §3.6–3.7): moving leaves ({@link LeafParticles}) over the obstacles of an
 * {@link ObstacleGrid}, lying leaves in a {@link DepositGrid} of the same size. Coordinates are world metres; the
 * grids start at {@link #setOrigin origin}. A leaf's life:
 * <ol>
 * <li><b>Flying</b> — a falling plate: quadratic drag, strong across the plate and weak along it (so a tilted leaf
 *     glides), a moment turning it broadside to the relative air, rotational damping and an alternating shedding
 *     moment. Together: side-to-side flutter with a period of 0.5–1 s, tumbling in strong flow, ~1.2 m/s settling in
 *     calm air. Drag is integrated implicitly, so gusts cannot blow the step up. Walls stop it (axis by axis on the
 *     subcell grid, sub-stepped so thin walls do not leak); fences catch it although air passes.</li>
 * <li><b>Sliding</b> — lying on a floor (ground, curb, roof, vehicle or a pile), pushed by the surface wind against
 *     static / kinetic friction; climbs at most {@code stepUp}, so curbs and walls stop it and it piles up there;
 *     falls off higher edges; hops back into the air in strong wind.</li>
 * <li><b>Lying</b> — still for {@code restTime}: handed to the deposit grid, the particle is freed. The deposit pass
 *     ({@code depositHz}) slides piles to the angle of repose, spills leaves over roof edges as falling leaves and
 *     lifts leaves off where the surface wind beats the threshold (higher for wet leaves).</li>
 * </ol>
 * Lying leaves rot and turn brown over game time ({@link #age}). Leaves are conserved:
 * {@code emitted() == leaves.count() + deposit.total() + exited() + rotted()}. Deterministic for a seed;
 * no allocation in {@link #update} / {@link #step}.
 */
public final class LeafSim {
    private static final float PI = (float) Math.PI;
    private static final float TWO_PI = 2f * PI;
    private static final WindSampler CALM = (x, y, z, out) -> {
        out[0] = 0f;
        out[1] = 0f;
    };

    public final LeafParams params;
    public final ObstacleGrid obstacles;
    public final LeafParticles leaves;
    public final DepositGrid deposit;
    /** Shelter of each subcell (D31): leaves grip harder there and creep towards it. */
    public final ShelterMap shelter;
    private final Sdf sdf;
    private final float cell;
    private final DepositGrid.Spill spillHandler = this::spill;
    private final float[] w = new float[2];
    private final float[] grad = new float[2];

    private float originX;
    private float originY;
    private WindSampler wind = CALM;
    private float ambientWind;
    private float wetTarget;
    private float accumulator;
    private float depositClock;
    /** The deposit pass under way (D43): next tile, tiles with leaves at its start and how many of them are done. */
    private int passTile;
    private int passOccupied;
    private int passDone;
    /** Every how many passes a subcell meets the wind; its chances are as many times higher (D44). */
    private static final int WIND_TURNS = 4;
    private int passTurn;
    private float time;
    private int rng;
    private int variantSeq;
    /** Species of leaves lifted off the ground (D47), kept up to date by the owner; null = all species 0. */
    public SpeciesMap species;
    private long emitted;
    private long exited;
    private long rotted;
    private long recycled;
    private long released;
    private long crept;
    private int creepBudget;
    /** Obstacle changes not yet refreshed: rectangles {@code i0, j0, i1, j1} (D36). */
    static final int MAX_DIRTY = 16;
    /** Side of the pieces {@link #refreshObstacles(long)} works in, subcells (a chunk). */
    public static final int PIECE = 64;
    private final int[] dirty = new int[(MAX_DIRTY + 2) * 4];
    private final int[] scratchDirty = new int[(MAX_DIRTY + 2) * 4];
    private int dirtyCount;

    public LeafSim(ObstacleGrid obstacles, LeafParams params, int capacity, int seed) {
        this.obstacles = obstacles;
        this.params = params;
        params.clamp();
        cell = obstacles.cell;
        leaves = new LeafParticles(capacity);
        deposit = new DepositGrid(obstacles.width, obstacles.height, cell, params.leafLayer, seed ^ 0x6a09e667);
        sdf = new Sdf(obstacles.width, obstacles.height);
        shelter = new ShelterMap(obstacles.width, obstacles.height);
        // distances matter up to the eddy pull at walls (D31) and a step beyond for its gradient (D36)
        sdf.setCap(params.attractRadius + 2f * cell);
        rng = seed * 0x9E3779B9 | 1;
        obstaclesChanged();
    }

    /** Recomputes what depends on the obstacles everywhere (call after changing much of the grid). */
    public void obstaclesChanged() {
        sdf.compute(obstacles, 0.01f, true);
        deposit.setBase(obstacles);
        shelter.compute(deposit, params.shelterRadius, params.stepUp);
        dirtyCount = 0;
    }

    /**
     * The obstacles changed in subcells {@code [i0, i1) × [j0, j1)}: remembered until {@link #refreshObstacles}
     * (DECISIONS D36). Overlapping or nearby rectangles are merged; past {@link #MAX_DIRTY} all of them are.
     */
    public void markObstacles(int i0, int j0, int i1, int j1) {
        i0 = Math.max(0, i0);
        j0 = Math.max(0, j0);
        i1 = Math.min(obstacles.width, i1);
        j1 = Math.min(obstacles.height, j1);
        if (i0 >= i1 || j0 >= j1) return;
        int gap = 2 * sdf.reach(cell); // windows that would overlap anyway are done as one
        for (int k = 0; k < dirtyCount; k++) {
            int o = k * 4;
            if (i0 <= dirty[o + 2] + gap && dirty[o] <= i1 + gap && j0 <= dirty[o + 3] + gap && dirty[o + 1] <= j1 + gap) {
                i0 = Math.min(i0, dirty[o]);
                j0 = Math.min(j0, dirty[o + 1]);
                i1 = Math.max(i1, dirty[o + 2]);
                j1 = Math.max(j1, dirty[o + 3]);
                removeDirty(k);
                markObstacles(i0, j0, i1, j1);
                return;
            }
        }
        if (dirtyCount >= MAX_DIRTY) {
            for (int k = 0; k < dirtyCount; k++) {
                int o = k * 4;
                i0 = Math.min(i0, dirty[o]);
                j0 = Math.min(j0, dirty[o + 1]);
                i1 = Math.max(i1, dirty[o + 2]);
                j1 = Math.max(j1, dirty[o + 3]);
            }
            dirtyCount = 0;
        }
        int o = dirtyCount++ * 4;
        dirty[o] = i0;
        dirty[o + 1] = j0;
        dirty[o + 2] = i1;
        dirty[o + 3] = j1;
    }

    private void removeDirty(int k) {
        System.arraycopy(dirty, (k + 1) * 4, dirty, k * 4, (dirtyCount - k - 1) * 4);
        dirtyCount--;
    }

    /** Rectangles waiting for {@link #refreshObstacles}. */
    public int pendingObstacles() {
        return dirtyCount;
    }

    /**
     * Recomputes the floors, distances and shelter around the rectangles given to {@link #markObstacles} — the same
     * result as {@link #obstaclesChanged}, at the cost of the changed part only. Returns the subcells recomputed.
     */
    public long refreshObstacles() {
        return refreshObstacles(Long.MAX_VALUE);
    }

    /**
     * {@link #refreshObstacles()} spread over frames: works in pieces of at most {@link #PIECE} × {@link #PIECE}
     * subcells until {@code budgetNs} has passed (at least one piece); the rest stays pending. When the pending work
     * would cost more than most of a full recompute (load, teleport), does that instead, at once.
     */
    public long refreshObstacles(long budgetNs) {
        if (dirtyCount == 0) return 0;
        long t0 = System.nanoTime();
        int w = obstacles.width, h = obstacles.height;
        if (pendingIsLarge()) {
            obstaclesChanged();
            return (long) w * h;
        }
        long n = 0;
        int piece = budgetNs == Long.MAX_VALUE ? Integer.MAX_VALUE / 2 : PIECE; // no budget: whole rectangles
        do {
            int i0 = dirty[0], j0 = dirty[1], i1 = Math.min(dirty[2], i0 + piece), j1 = Math.min(dirty[3], j0 + piece);
            sdf.update(obstacles, 0.01f, true, i0, j0, i1, j1);
            deposit.setBase(obstacles, i0, j0, i1, j1);
            shelter.update(deposit, params.shelterRadius, params.stepUp, i0, j0, i1, j1);
            n += (long) (i1 - i0) * (j1 - j0);
            // the piece leaves the rest of the first rectangle: the row to its right, then the rows below
            if (i1 < dirty[2]) {
                dirty[0] = i1;
                if (j1 < dirty[3]) addDirty(i0, j1, dirty[2], dirty[3]);
                dirty[3] = j1;
            } else if (j1 < dirty[3]) {
                dirty[1] = j1;
            } else {
                removeDirty(0);
            }
        } while (dirtyCount > 0 && System.nanoTime() - t0 < budgetNs);
        return n;
    }

    /**
     * The pending work would cost more than most of a full recompute (load, teleport): the next
     * {@link #refreshObstacles} does a full one.
     */
    public boolean pendingIsLarge() {
        // the changed area itself, without the reach around it: a scroll by two chunks (a quarter of the window)
        // goes in pieces over some 25 frames instead of one 25 ms frame (D39)
        long area = 0;
        for (int k = 0; k < dirtyCount; k++) {
            int o = k * 4;
            area += (long) (dirty[o + 2] - dirty[o]) * (dirty[o + 3] - dirty[o + 1]);
        }
        return area * 2 >= (long) obstacles.width * obstacles.height;
    }

    /** Appends a rectangle without merging (a remainder of one already merged); room is kept for it. */
    private void addDirty(int i0, int j0, int i1, int j1) {
        if (dirtyCount == MAX_DIRTY + 1) {
            markObstacles(i0, j0, i1, j1);
            return;
        }
        int o = dirtyCount++ * 4;
        dirty[o] = i0;
        dirty[o + 1] = j0;
        dirty[o + 2] = i1;
        dirty[o + 3] = j1;
    }

    /** World metres of the grids' corner. */
    public void setOrigin(float worldX, float worldY) {
        originX = worldX;
        originY = worldY;
    }

    /**
     * Moves the region by whole subcells (it follows the player): the origin advances by {@code (di, dj)·cell},
     * obstacles and lying leaves keep their world positions, and what leaves the region — moving leaves and deposit
     * subcells — counts as {@link #exited}. Floors, distances and shelter move along. Subcells that scrolled in are
     * open ground: fill them in {@link #obstacles}, {@link #markObstacles} them and {@link #refreshObstacles}. No
     * allocation.
     */
    public void scroll(int di, int dj) {
        if (di == 0 && dj == 0) return;
        originX += di * cell;
        originY += dj * cell;
        obstacles.shift(di, dj);
        exited += deposit.shift(di, dj);
        sdf.shift(di, dj);
        shelter.shift(di, dj);
        // pending rectangles move along (re-marked, so they are clipped and merged)
        int w = obstacles.width, h = obstacles.height;
        int pending = dirtyCount;
        System.arraycopy(dirty, 0, scratchDirty, 0, pending * 4);
        dirtyCount = 0;
        for (int k = 0; k < pending; k++) {
            int o = k * 4;
            markObstacles(scratchDirty[o] - di, scratchDirty[o + 1] - dj, scratchDirty[o + 2] - di, scratchDirty[o + 3] - dj);
        }
        // what scrolled in is open ground, already right far from the old content; only distances and shelter
        // within reach of the seam, and of the edge the content scrolled out of, can be wrong: one line each
        if (Math.abs(di) >= w || Math.abs(dj) >= h) {
            markObstacles(0, 0, w, h);
        } else {
            if (di != 0) {
                int seam = di > 0 ? w - di : -di;
                markObstacles(seam - 1, 0, seam + 1, h);
                markObstacles(di > 0 ? 0 : w - 1, 0, di > 0 ? 1 : w, h);
            }
            if (dj != 0) {
                int seam = dj > 0 ? h - dj : -dj;
                markObstacles(0, seam - 1, w, seam + 1);
                markObstacles(0, dj > 0 ? 0 : h - 1, w, dj > 0 ? 1 : h);
            }
        }
        LeafParticles L = leaves;
        for (int i = L.count() - 1; i >= 0; i--) {
            int ci = cellX(L.x[i]), cj = cellY(L.y[i]);
            if (!deposit.inside(ci, cj)) exit(i);
        }
    }

    /** For tests: the distance field the leaves collide with. */
    Sdf sdf() { return sdf; }

    public float originX() { return originX; }
    public float originY() { return originY; }
    public float time() { return time; }
    /** Leaves put in by {@link #emit}. */
    public long emitted() { return emitted; }
    /** Leaves that left the region (blown out of the grid). */
    public long exited() { return exited; }
    /** Leaves the wind lifted off the deposit so far. */
    public long released() { return released; }
    /** Lying leaves set sliding by creep below the threshold (D31). */
    public long crept() { return crept; }
    /** Lying leaves that rotted away ({@link #age}). */
    public long rotted() { return rotted; }

    /**
     * Ages the lying leaves by {@code gameHours} of game time: each rots away with probability
     * {@code 1 − 2^(−h / half-life)} (wet ones {@code wetRot} times faster) and its subcell's colour moves towards
     * brown by {@code 255·h / browningDays}. Exact for any step, so a long sleep is one call. No allocation.
     */
    public void age(float gameHours) {
        if (!(gameHours > 0f)) return;
        LeafParams p = params;
        float rate = (float) (Math.log(2) / (p.rotHalfLifeDays * 24.0));
        rotted += deposit.age(gameHours * rate, p.wetRot, 255f * gameHours / (p.browningDays * 24f));
    }

    /** {@link #age} for the deposit tiles {@code [tx0, tx1) × [ty0, ty1)} only (a cached chunk catching up, Stage 7). */
    public void ageTiles(int tx0, int ty0, int tx1, int ty1, float gameHours) {
        if (!(gameHours > 0f)) return;
        LeafParams p = params;
        float rate = (float) (Math.log(2) / (p.rotHalfLifeDays * 24.0));
        rotted += deposit.ageTiles(tx0, ty0, tx1, ty1, gameHours * rate, p.wetRot, 255f * gameHours / (p.browningDays * 24f));
    }

    /** Wind source; null = calm. */
    public void setWind(WindSampler sampler) {
        wind = sampler == null ? CALM : sampler;
    }

    /**
     * Free-stream wind speed of the weather, m/s: drives the eddies that sweep lying leaves towards walls and into
     * corners ({@link LeafParams#eddyRate}), also inside wind shadows where the sampled wind is calm.
     */
    public void setAmbientWind(float metresPerSecond) {
        ambientWind = metresPerSecond > 0f ? metresPerSecond : 0f;
    }

    /** Wetness the leaves move towards (rain 1, dry 0); they soak in {@code wettingTime} and dry in {@code dryingTime}. */
    public void setWetness(float target) {
        wetTarget = target < 0f ? 0f : (target > 1f ? 1f : target);
    }

    /**
     * Wind speed at which a lying leaf of wetness {@code wet} starts to move on a surface with static friction
     * {@code mu}, m/s.
     */
    public float thresholdSpeed(float mu, float wet) {
        LeafParams p = params;
        return p.dryThreshold * (float) Math.sqrt(mu / p.muReference) * (1f + p.wetGrip * wet);
    }

    /** Factor on the wind threshold of a leaf in subcell {@code (i, j)} from its shelter: 1 in the open. */
    public float shelterGrip(int i, int j) {
        return 1f + params.shelterGrip * shelter.at(i, j);
    }

    /** Static friction of a leaf lying in subcell {@code (i, j)}: the leaf layer when covered, else the floor. */
    public float frictionAt(int i, int j) {
        if (deposit.count(i, j) >= params.coverLeaves) return params.muLeaves;
        int s = obstacles.surface(i, j);
        return s >= 0 && s < params.muSurface.length ? params.muSurface[s] : params.muReference;
    }

    /**
     * A new falling leaf at world metres {@code (x, y, z)} with velocity {@code (vx, vy, vz)}, colour {@code kind}
     * (atlas index 0..255) and wetness 0..1. Refused (false) outside the grid, inside an obstacle or when the pool is
     * full. A leaf below the surface starts on it.
     */
    public boolean emit(float x, float y, float z, float vx, float vy, float vz, int kind, float wet) {
        return emit(x, y, z, vx, vy, vz, kind, wet, -1);
    }

    /** As above, off a tree of {@code sp} (below 0: the species found there). */
    public boolean emit(float x, float y, float z, float vx, float vy, float vz, int kind, float wet, int sp) {
        int i = cellX(x), j = cellY(y);
        if (!deposit.inside(i, j) || obstacles.obstacleHeight(i, j) > z && !deposit.hasFloor(i, j)) return false;
        float s = deposit.surface(i, j);
        if (obstacles.obstacleHeight(i, j) > z) z = s;
        int q = spawn(x, y, Math.max(z, s), vx, vy, vz, kind, wet, LeafParticles.FLYING);
        if (q < 0) return false;
        if (sp >= 0) leaves.species[q] = (byte) sp;
        emitted++;
        return true;
    }

    /**
     * Level of detail (plan §4, D37): a leaf that would fall where nobody sees it, or over the cap of moving leaves,
     * goes straight into the deposit at {@code (x, y)} — where its flight would have ended on average — and settles
     * there as a landed leaf does (layer growth, D31). Counts as emitted; false where there is no floor (nothing laid).
     */
    public boolean lay(float x, float y, int kind, float wet) {
        int i = cellX(x), j = cellY(y);
        if (!deposit.inside(i, j) || !deposit.hasFloor(i, j)) return false;
        if (!deposit.addSettled(i, j, kind, wet, params.settleLeaves, params.settleHops, params.cliffDrop)) return false;
        emitted++;
        return true;
    }

    /**
     * Takes one lying leaf back at {@code (x, y)} when {@code min..max} leaves lie in that subcell (D46: the fall shown
     * in the air is denser than the season's, the surplus goes back out of the layer). False when nothing was taken.
     */
    public boolean takeBack(float x, float y, int min, int max) {
        int i = cellX(x), j = cellY(y);
        if (!deposit.inside(i, j)) return false;
        int c = deposit.count(i, j);
        if (c < min || c > max || deposit.remove(i, j, 1) == 0) return false;
        recycled++;
        return true;
    }

    /** Lying leaves taken back ({@link #takeBack}). */
    public long recycled() { return recycled; }

    /** Removes every leaf, moving and lying; counters restart. */
    public void clear() {
        leaves.clear();
        deposit.clear();
        emitted = exited = released = rotted = crept = recycled = 0;
        accumulator = depositClock = 0f;
        passTile = 0;
    }

    /** Advances by a frame of {@code frameDt} seconds in fixed steps (at most {@code maxSubsteps}; the rest is dropped). */
    public void update(float frameDt) {
        params.clamp();
        accumulator += Math.max(0f, frameDt);
        int n = 0;
        while (accumulator >= params.dt && n < params.maxSubsteps) {
            stepClamped();
            accumulator -= params.dt;
            n++;
        }
        if (accumulator >= params.dt) accumulator = 0f;
    }

    /** One fixed step of {@code params.dt}. */
    public void step() {
        params.clamp();
        stepClamped();
    }

    private void stepClamped() {
        float dt = params.dt;
        time += dt;
        float wetA = dt / params.wettingTime, wetD = dt / params.dryingTime;
        int i = 0;
        while (i < leaves.count) {
            float lw = leaves.wet[i];
            leaves.wet[i] = lw + (wetTarget - lw) * (wetTarget > lw ? wetA : wetD);
            boolean alive = leaves.state[i] == LeafParticles.FLYING ? fly(i, dt) : slide(i, dt);
            if (alive) i++;
        }
        float ddt = 1f / params.depositHz;
        depositClock += dt;
        boolean last = depositClock >= ddt;
        depositPass(ddt, last ? 1f : depositClock / ddt);
        if (last) depositClock -= ddt;
    }

    // ------------------------------------------------------------------------------------------------ flight

    private boolean fly(int i, float dt) {
        LeafParticles L = leaves;
        LeafParams p = params;
        float x = L.x[i], y = L.y[i], z = L.z[i];
        wind.sample(x, y, z, w);
        float wx = w[0], wy = w[1];
        float turb = p.turbulence * (float) Math.sqrt(wx * wx + wy * wy) + p.turbulenceFloor;
        float tp = time * 1.3f + L.dragScale[i] * 37f;
        wx += turb * (float) Math.sin(tp + x * 0.9f);
        wy += turb * (float) Math.sin(1.37f * tp + y * 0.9f + 2f);

        float m = 1f + p.wetMass * L.wet[i];
        float th = L.theta[i], ph = L.phi[i];
        float ct = (float) Math.cos(th), st = (float) Math.sin(th);
        float cp = (float) Math.cos(ph), sp = (float) Math.sin(ph);
        // plate frame: t1 along the flutter plane (tilted by theta), t2 horizontal across it, n the normal
        float t1x = cp * ct, t1y = sp * ct, t1z = st;
        float t2x = -sp, t2y = cp;
        float nx = -st * cp, ny = -st * sp, nz = ct;
        float up = wind.lift(x, y, z);
        float rx = L.vx[i] - wx, ry = L.vy[i] - wy, rz = L.vz[i] - up;
        float a1 = rx * t1x + ry * t1y + rz * t1z;
        float a2 = rx * t2x + ry * t2y;
        float an = rx * nx + ry * ny + rz * nz;
        float rel = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);

        // pitch: broadside-seeking moment + shedding, saturated above torqueSpeed
        float q2 = a1 * a1 + an * an;
        float lim = p.torqueSpeed * p.torqueSpeed;
        float sat = q2 > lim ? lim / q2 : 1f;
        float shed = L.shedPhase[i] + TWO_PI * L.shedFreq[i] * dt;
        if (shed > TWO_PI) shed -= TWO_PI;
        L.shedPhase[i] = shed;
        float tau = -p.pitchStiffness * a1 * an * sat + p.shedTorque * L.shedAmp[i] * Math.min(q2, lim) * (float) Math.sin(shed);
        float damp = p.pitchDamping + p.pitchDampingFlow * (float) Math.sqrt(Math.min(q2, lim));
        float om = (L.omega[i] + tau / m * dt) / (1f + damp * dt);
        th += om * dt;
        if (th > PI) th -= TWO_PI;
        else if (th < -PI) th += TWO_PI;
        L.omega[i] = om;
        L.theta[i] = th;
        L.phi[i] = ph + L.phiRate[i] * dt;

        // drag, implicit per plate axis: the relative velocity decays without overshoot at any speed
        float drag = L.dragScale[i] / m;
        an /= 1f + p.normalDrag * drag * rel * dt;
        float tg = 1f / (1f + p.tangentDrag * drag * rel * dt);
        a1 *= tg;
        a2 *= tg;
        float vx = wx + an * nx + a1 * t1x + a2 * t2x;
        float vy = wy + an * ny + a1 * t1y + a2 * t2y;
        float vz = up + an * nz + a1 * t1z - p.gravity * dt;

        // move with collisions, sub-stepped so a step never skips a subcell
        float dx = vx * dt, dy = vy * dt, dz = vz * dt;
        int segs = 1 + (int) (Math.max(Math.abs(dx), Math.abs(dy)) / (0.9f * cell));
        if (segs > 8) segs = 8;
        dx /= segs;
        dy /= segs;
        dz /= segs;
        int ci = cellX(x), cj = cellY(y);
        for (int s = 0; s < segs; s++) {
            float nxp = x + dx;
            int ni = cellX(nxp);
            if (ni != ci) {
                if (ni < 0 || ni >= obstacles.width) return exit(i);
                if (obstacles.obstacleHeight(ni, cj) > z) {
                    vx = -vx * p.restitution;
                    dx = 0f;
                } else {
                    x = nxp;
                    ci = ni;
                }
            } else {
                x = nxp;
            }
            float nyp = y + dy;
            int nj = cellY(nyp);
            if (nj != cj) {
                if (nj < 0 || nj >= obstacles.height) return exit(i);
                if (obstacles.obstacleHeight(ci, nj) > z) {
                    vy = -vy * p.restitution;
                    dy = 0f;
                } else {
                    y = nyp;
                    cj = nj;
                }
            } else {
                y = nyp;
            }
            z += dz;
            if (!deposit.hasFloor(ci, cj) && z < obstacles.obstacleHeight(ci, cj)) {
                // came down onto a wall or fence top: push out sideways along the distance gradient
                if (!pushOut(i, x, y)) return exit(i);
                x = L.x[i];
                y = L.y[i];
                ci = cellX(x);
                cj = cellY(y);
                if (!deposit.inside(ci, cj) || !deposit.hasFloor(ci, cj)) return exit(i);
                vx *= p.restitution;
                vy *= p.restitution;
            }
            float surf = deposit.surface(ci, cj); // infinite over a wall the leaf is flying above: no landing
            if (z <= surf && deposit.hasFloor(ci, cj)) {
                L.x[i] = x;
                L.y[i] = y;
                L.z[i] = surf;
                L.vx[i] = vx * p.landingKeep;
                L.vy[i] = vy * p.landingKeep;
                L.vz[i] = 0f;
                L.hop[i] = 0f;
                L.still[i] = 0f; // pitch and spin go on: it turns over or falls flat from here (tumble)
                L.state[i] = LeafParticles.SLIDING;
                return true;
            }
        }
        L.x[i] = x;
        L.y[i] = y;
        L.z[i] = z;
        L.vx[i] = vx;
        L.vy[i] = vy;
        L.vz[i] = vz;
        return true;
    }

    /** Moves leaf {@code i} at {@code (x, y)} out of a wall along the SDF gradient; false if it cannot. */
    private boolean pushOut(int i, float x, float y) {
        for (int tries = 0; tries < 3; tries++) {
            int ci = cellX(x), cj = cellY(y);
            if (!deposit.inside(ci, cj)) return false;
            float d = sdf.sample(x - originX, y - originY);
            if (d > 0f && deposit.hasFloor(ci, cj)) {
                leaves.x[i] = x;
                leaves.y[i] = y;
                return true;
            }
            sdf.gradient(ci, cj, grad);
            if (grad[0] == 0f && grad[1] == 0f) return false;
            float move = Math.max(-d, 0f) + 0.5f * cell;
            x += grad[0] * move;
            y += grad[1] * move;
        }
        int ci = cellX(x), cj = cellY(y);
        if (!deposit.inside(ci, cj) || !deposit.hasFloor(ci, cj)) return false;
        leaves.x[i] = x;
        leaves.y[i] = y;
        return true;
    }

    // ------------------------------------------------------------------------------------------------ sliding

    private boolean slide(int i, float dt) {
        LeafParticles L = leaves;
        LeafParams p = params;
        float x = L.x[i], y = L.y[i];
        int ci = cellX(x), cj = cellY(y);
        float z = deposit.surface(ci, cj);
        wind.sample(x, y, z + p.surfaceProbe, w);
        float wx = w[0], wy = w[1];
        float vx = L.vx[i], vy = L.vy[i];
        float wet = L.wet[i];
        float mu = frictionAt(ci, cj);
        float wetGrip = 1f + p.wetGrip * wet;
        float grip = wetGrip * shelterGrip(ci, cj);
        float resist = p.gravity * mu * grip * grip; // to start moving: shelter raises the threshold
        float slideResist = p.gravity * mu * wetGrip * wetGrip * p.kineticRatio; // once moving: plain friction
        float kSlide = p.gravity * p.muReference / (p.dryThreshold * p.dryThreshold);
        float rx = wx - vx, ry = wy - vy;
        float rs = (float) Math.sqrt(rx * rx + ry * ry);
        float ax = kSlide * rs * rx, ay = kSlide * rs * ry;
        float am = (float) Math.sqrt(ax * ax + ay * ay);
        float vs = (float) Math.sqrt(vx * vx + vy * vy);
        if (vs < p.restSpeed) {
            if (am <= resist) {
                vx = 0f;
                vy = 0f;
            } else {
                float f = (am - resist) / am * dt;
                vx += ax * f;
                vy += ay * f;
            }
        } else {
            float rk = slideResist / vs;
            float ovx = vx, ovy = vy;
            vx += (ax - rk * vx) * dt;
            vy += (ay - rk * vy) * dt;
            if (vx * ovx + vy * ovy < 0f && am <= resist) {
                vx = 0f;
                vy = 0f;
            }
        }

        // strong wind: hop back into the air
        float ws = (float) Math.sqrt(wx * wx + wy * wy);
        float lift = p.liftFactor * thresholdSpeed(mu, wet) * shelterGrip(ci, cj);
        float up = wind.lift(x, y, z + p.surfaceProbe);
        float stir = up > 0f ? (ws + p.stirGust * up) * p.liftFactor / lift - 1f : 0f; // excess over the threshold
        if (ws > lift && nextFloat() < p.liftRate * (ws / lift - 1f) * dt
                || stir > 0f && nextFloat() < 4f * p.stirRate * stir * dt) {
            L.vx[i] = vx;
            L.vy[i] = vy;
            L.vz[i] = (p.liftKick + up) * (0.5f + nextFloat());
            L.z[i] = Math.max(L.z[i], z) + 0.01f;
            L.omega[i] += (nextFloat() * 2f - 1f) * 6f;
            L.state[i] = LeafParticles.FLYING;
            return true;
        }
        float v = (float) Math.sqrt(vx * vx + vy * vy);
        float rise = tumble(i, vx, vy, v, wet, dt) + bounce(i, v, wet, dt);

        float dx = vx * dt, dy = vy * dt;
        int segs = 1 + (int) (Math.max(Math.abs(dx), Math.abs(dy)) / (0.9f * cell));
        if (segs > 8) segs = 8;
        dx /= segs;
        dy /= segs;
        boolean falls = false;
        for (int s = 0; s < segs && !falls; s++) {
            float nxp = x + dx;
            int ni = cellX(nxp);
            if (ni != ci) {
                if (ni < 0 || ni >= obstacles.width) return exit(i);
                float sn = deposit.surface(ni, cj);
                if (sn > z + p.stepUp || catches(ci, cj, ni, cj)) {
                    vx = 0f;
                    dx = 0f;
                } else {
                    falls = sn < z - p.cliffDrop;
                    x = nxp;
                    ci = ni;
                    if (!falls) z = sn;
                }
            } else {
                x = nxp;
            }
            if (falls) break;
            float nyp = y + dy;
            int nj = cellY(nyp);
            if (nj != cj) {
                if (nj < 0 || nj >= obstacles.height) return exit(i);
                float sn = deposit.surface(ci, nj);
                if (sn > z + p.stepUp || catches(ci, cj, ci, nj)) {
                    vy = 0f;
                    dy = 0f;
                } else {
                    falls = sn < z - p.cliffDrop;
                    y = nyp;
                    cj = nj;
                    if (!falls) z = sn;
                }
            } else {
                y = nyp;
            }
        }
        L.x[i] = x;
        L.y[i] = y;
        L.vx[i] = vx;
        L.vy[i] = vy;
        if (falls) { // over an edge: falls from the height it had
            L.z[i] = z + rise;
            L.vz[i] = 0f;
            L.omega[i] += (nextFloat() * 2f - 1f) * 2f;
            L.state[i] = LeafParticles.FLYING;
            return true;
        }
        L.z[i] = deposit.surface(ci, cj) + rise;
        if (vx * vx + vy * vy < p.restSpeed * p.restSpeed) L.still[i] += dt;
        else L.still[i] = 0f;
        if (L.still[i] >= p.restTime && rise < 0.2f * p.leafHalf) { // still and flat
            // layer growth (D31): on a layer higher than a neighbour, slide down onto it instead of lying here
            int t = L.hops[i] < p.settleHops ? deposit.settleTarget(ci, cj, p.settleLeaves, p.cliffDrop) : -1;
            if (t >= 0) {
                int ti = t % deposit.width, tj = t / deposit.width;
                float tx = originX + (ti + 0.3f + 0.4f * nextFloat()) * cell - x;
                float ty = originY + (tj + 0.3f + 0.4f * nextFloat()) * cell - y;
                kick(i, tx, ty, (float) Math.sqrt(tx * tx + ty * ty), slideResist);
                L.hops[i]++;
                L.still[i] = 0f;
                return true;
            }
            if (deposit.add(ci, cj, L.kind[i] & 0xff, wet)) {
                L.remove(i);
                return false;
            }
            L.still[i] = 0f;
        }
        return true;
    }

    /**
     * Pitch of ground leaf {@code i} moving at {@code (vx, vy)}, speed {@code v} (D48). Moving, it turns over its
     * leading edge as a rolling plate does — half a turn per plate length, up to {@code rollMax}; quick on edge,
     * lingering when flat — and its flutter plane swings into the direction of travel. Slow, it falls flat on the
     * nearer side. Returns how far its centre is above the surface: a plate on edge stands half its side high.
     */
    private float tumble(int i, float vx, float vy, float v, float wet, float dt) {
        LeafParticles L = leaves;
        LeafParams p = params;
        float th = L.theta[i], om = L.omega[i];
        float s = (float) Math.sin(th);
        if (v > p.rollStart && p.rollMax > 0f) {
            float d = (float) (Math.atan2(vy, vx) - L.phi[i]);
            d -= TWO_PI * (float) Math.floor(d / TWO_PI + 0.5f); // to [-π, π]
            boolean ahead = Math.abs(d) <= 0.5f * PI;
            if (!ahead) d -= Math.copySign(PI, d); // the plane has no front: swing to the nearer end
            float turn = 6f * dt;
            L.phi[i] += Math.max(-turn, Math.min(turn, d));
            float rate = v / (2f * p.leafHalf / PI + v / p.rollMax);
            rate *= (0.6f + 0.8f * Math.abs(s)) * (0.4f + 0.6f * L.dragScale[i]) * (1f - 0.5f * wet);
            om += ((ahead ? -rate : rate) - om) * Math.min(1f, 20f * dt);
        } else {
            om = (om - 120f * s * (float) Math.cos(th) * dt) / (1f + 12f * dt);
        }
        th += om * dt;
        if (th > PI) th -= TWO_PI;
        else if (th < -PI) th += TWO_PI;
        L.theta[i] = th;
        L.omega[i] = om;
        return p.leafHalf * Math.abs((float) Math.sin(th));
    }

    /**
     * Bounces of ground leaf {@code i} at speed {@code v} (D48): height above the surface, 0 on it. Only what is seen
     * bounces; the leaf stays a ground leaf, so curbs, banks and friction hold it as they hold a sliding one.
     */
    private float bounce(int i, float v, float wet, float dt) {
        LeafParticles L = leaves;
        LeafParams p = params;
        float h = L.hop[i];
        if (h <= 0f) {
            if (v <= p.hopStart || nextFloat() >= p.hopRate * Math.min(v - p.hopStart, 1.5f) * (1f - 0.9f * wet) * dt) return 0f;
            L.vz[i] = p.hopKick * (0.5f + nextFloat());
        }
        h += L.vz[i] * dt;
        L.vz[i] -= p.hopGravity * dt;
        if (h <= 0f) {
            h = 0f;
            L.vz[i] = 0f;
        }
        L.hop[i] = h;
        return h;
    }

    /**
     * Layer growth (D31): a sliding leaf catches on the edge of a bank — the leaves of subcell {@code (ni, nj)} stand
     * more than {@code settleLeaves} leaves above the surface of {@code (i, j)} (floor steps aside) — and stops in
     * front of it, so a bank grows outwards from its edge a layer at a time.
     */
    private boolean catches(int i, int j, int ni, int nj) {
        DepositGrid d = deposit;
        float own = d.surface(i, j), floor = Math.max(d.base(ni, nj), d.base(i, j));
        return d.surface(ni, nj) - Math.max(own, floor) > params.settleLeaves * d.layer;
    }

    /**
     * Sets sliding leaf {@code i} moving along {@code (dx, dy)} fast enough to slide {@code dist} metres against the
     * kinetic friction {@code slideResist} (m/s²) before it stops: a visible slide, not a jump.
     */
    private void kick(int i, float dx, float dy, float dist, float slideResist) {
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1e-6f) return;
        float v = (float) Math.sqrt(2f * slideResist * dist) * 1.1f + params.restSpeed;
        leaves.vx[i] = dx / len * v;
        leaves.vy[i] = dy / len * v;
    }

    // ------------------------------------------------------------------------------------------------ deposit pass

    /**
     * The share of the pass due by {@code part} (0..1] of its period: every tile once per {@code ddt}, in as many
     * slices as there are steps in it, each with about the same number of leafy tiles (D43: the whole pass in one
     * step took up to 30 ms).
     */
    private void depositPass(float ddt, float part) {
        LeafParams p = params;
        DepositGrid d = deposit;
        if (passTile == 0) {
            passOccupied = d.occupiedTiles();
            passDone = 0;
            passTurn = (passTurn + 1) % WIND_TURNS;
            creepBudget = leaves.free() / 8; // creep never takes the pool from falling leaves
        }
        int from = passTile, to = d.tiles();
        if (part < 1f) {
            int due = (int) Math.ceil(part * passOccupied);
            to = from;
            while (to < d.tiles() && passDone < due) if (d.tileCount(to++) != 0) passDone++;
        }
        if (to > from) {
            d.relax((float) Math.tan(Math.toRadians(p.reposeDeg)), p.cliffHeight, spillHandler, from, to);
            d.relaxWetness(wetTarget, ddt / p.wettingTime, ddt / p.dryingTime, from, to);
            remobilize(ddt, from, to);
        }
        passTile = part < 1f ? to : 0;
    }

    /** No leaf creeps or lifts in a wind slower than this, m/s, whatever it lies on, dry and in the open. */
    private float calmBelow() {
        LeafParams p = params;
        float mu = Math.min(p.muLeaves, p.muReference);
        for (float m : p.muSurface) mu = Math.min(mu, m);
        return Math.min(1f, p.creepStart) * thresholdSpeed(mu, 0f);
    }

    /** Lifts leaves off subcells where the surface wind beats the threshold, as sliding leaves. */
    private void remobilize(float ddt, int t0, int t1) {
        if (leaves.free() == 0) return; // no room for a single moving leaf
        LeafParams p = params;
        float turnDt = ddt * WIND_TURNS;
        DepositGrid d = deposit;
        float calm = calmBelow(), calm2 = calm * calm;
        boolean eddies = p.eddyRate > 0f && ambientWind > p.dryThreshold * p.eddyStart;
        // a quarter of the subcells per pass, evenly spread; with a vehicle about also the others, for its short tail
        boolean lifts = wind.lifts();
        int stride = lifts ? 1 : 2, di0 = lifts ? 0 : passTurn & 1, dj0 = lifts ? 0 : passTurn >> 1;
        for (int t = t0; t < t1; t++) {
            if (d.tileCount(t) == 0) continue;
            int tx = t % d.tilesX, ty = t / d.tilesX;
            int i0 = tx * DepositGrid.TILE, j0 = ty * DepositGrid.TILE;
            int i1 = Math.min(i0 + DepositGrid.TILE, d.width), j1 = Math.min(j0 + DepositGrid.TILE, d.height);
            for (int j = j0 + dj0; j < j1; j += stride)
                for (int i = i0 + di0; i < i1; i += stride) {
                    int c = d.count(i, j);
                    if (c == 0) continue;
                    float s = d.surface(i, j);
                    float cx = originX + (i + 0.5f) * cell, cy = originY + (j + 0.5f) * cell;
                    float up = lifts ? wind.lift(cx, cy, s + p.surfaceProbe) : 0f;
                    boolean turn = (i & 1) + 2 * (j & 1) == passTurn;
                    if (!turn && up <= 0f) continue;
                    wind.sample(cx, cy, s + p.surfaceProbe, w);
                    float ws2 = w[0] * w[0] + w[1] * w[1];
                    if (ws2 < calm2 && up <= 0f && !eddies) continue; // nothing below could move it
                    float ws = (float) Math.sqrt(ws2);
                    float wet = d.wetness(i, j);
                    float thr = thresholdSpeed(frictionAt(i, j), wet) * shelterGrip(i, j);
                    if (up > 0f && ws + p.stirGust * up > thr) {
                        stir(i, j, c, wet, (ws + p.stirGust * up) / thr - 1f, up, ddt);
                        continue;
                    }
                    if (!turn) continue;
                    if (ws <= thr) {
                        creep(i, j, c, s, ws, thr, turnDt);
                        continue;
                    }
                    if (leaves.free() == 0) continue; // creep above still runs with a full pool
                    // the leaf must be able to move downwind: not against a wall or a higher step
                    int di = Math.round(w[0] / ws), dj = Math.round(w[1] / ws);
                    int ni = i + di, nj = j + dj;
                    if (d.inside(ni, nj) && d.surface(ni, nj) > s + p.stepUp) continue;
                    float expected = p.remobilizeRate * Math.min(c, p.exposedLeaves) * (ws / thr - 1f) * turnDt;
                    int n = (int) (expected + nextFloat());
                    n = Math.min(Math.min(n, c), Math.min(p.maxReleasePerCell * WIND_TURNS, leaves.free()));
                    if (n <= 0) continue;
                    int kind = d.colour(i, j);
                    d.remove(i, j, n);
                    float z = d.surface(i, j);
                    for (int k = 0; k < n; k++) {
                        float px = cx + (nextFloat() - 0.5f) * 0.9f * cell, py = cy + (nextFloat() - 0.5f) * 0.9f * cell;
                        spawn(px, py, z, 0f, 0f, 0f, kind, wet, LeafParticles.SLIDING);
                    }
                    released += n;
                }
        }
    }

    /**
     * Rising air (a vehicle's tail, D42) takes leaves of subcell {@code (i, j)} straight up into the air: {@code excess}
     * is how far it beats their threshold, {@code up} its speed. {@code w} holds the horizontal wind there.
     */
    private void stir(int i, int j, int c, float wet, float excess, float up, float ddt) {
        LeafParams p = params;
        float expected = p.stirRate * Math.min(c, p.exposedLeaves) * Math.min(excess, 2f) * ddt;
        int n = Math.min(Math.min((int) (expected + nextFloat()), c), Math.min(p.maxReleasePerCell, leaves.free()));
        if (n <= 0) return;
        float wx = w[0], wy = w[1];
        int kind = deposit.colour(i, j);
        deposit.remove(i, j, n);
        float z = deposit.surface(i, j) + 0.01f;
        for (int k = 0; k < n; k++) {
            float px = originX + (i + 0.05f + 0.9f * nextFloat()) * cell, py = originY + (j + 0.05f + 0.9f * nextFloat()) * cell;
            float share = 0.2f + 0.4f * nextFloat();
            int q = spawn(px, py, z, wx * share, wy * share, (p.liftKick + up) * (0.5f + nextFloat()), kind, wet, LeafParticles.FLYING);
            leaves.theta[q] = (nextFloat() * 2f - 1f) * PI;
            leaves.omega[q] = (nextFloat() * 2f - 1f) * 6f;
        }
        released += n;
    }

    /**
     * Creep below the threshold (D31) of subcell {@code (i, j)} with {@code c} leaves and surface {@code s}: gusts
     * push lying leaves one subcell downwind ({@code creepRate}, from {@code creepStart} × threshold up) and eddies
     * pull them towards the nearest wall, fence, curb or car within {@code attractRadius} ({@code eddyRate}, by the
     * ambient wind; along the obstacle distance field, so not on raised floors such as roofs). The two pushes add as
     * vectors; leaves are set sliding along the sum, {@code creepDistMin..Max} metres, at most {@code free/8} per pass.
     */
    private void creep(int i, int j, int c, float s, float ws, float thr, float ddt) {
        LeafParams p = params;
        float px = 0f, py = 0f;
        float ratio = ws / thr;
        if (ratio > p.creepStart && ws > 1e-4f) {
            float f = (ratio - p.creepStart) / (1f - p.creepStart);
            float r = p.creepRate * f * f / ws;
            px += w[0] * r;
            py += w[1] * r;
        }
        float amb = (ambientWind / (p.dryThreshold * (1f + p.wetGrip * deposit.wetness(i, j))) - p.eddyStart) / (1f - p.eddyStart);
        amb = amb <= 0f ? 0f : Math.min(1f, amb);
        float eddy = p.eddyRate * amb * amb;
        float dist = sdf.at(i, j);
        if (eddy > 0f && dist > 0f && dist < p.attractRadius) {
            sdf.gradient(i, j, grad); // away from the nearest obstacle: the pull is against it
            float r = eddy * Math.min(1f, 2f * (1f - dist / p.attractRadius));
            px -= grad[0] * r;
            py -= grad[1] * r;
        }
        float rate = (float) Math.sqrt(px * px + py * py);
        if (rate <= 0f || creepBudget <= 0) return;
        float expected = rate * Math.min(c, p.exposedLeaves) * ddt;
        // the budget was set at the start of the pass; lifting earlier in the same pass may have filled the pool
        int n = Math.min(Math.min((int) (expected + nextFloat()), c), Math.min(p.maxReleasePerCell, creepBudget));
        n = Math.min(n, leaves.free());
        if (n <= 0) return;
        // the leaf must be able to slide that way: not into a wall or up a step
        float ux = px / rate, uy = py / rate;
        int di = ux > 0.3827f ? 1 : (ux < -0.3827f ? -1 : 0);
        int dj = uy > 0.3827f ? 1 : (uy < -0.3827f ? -1 : 0);
        DepositGrid d = deposit;
        int ni = i + di, nj = j + dj;
        if (!d.inside(ni, nj) || !d.hasFloor(ni, nj) || d.surface(ni, nj) > s + p.stepUp) return;
        // gusts and eddies flick leaves as sliding leaves (visible), each a short way
        float wet = d.wetness(i, j);
        float wg = 1f + p.wetGrip * wet;
        float slideResist = p.gravity * frictionAt(i, j) * wg * wg * p.kineticRatio;
        int kind = d.colour(i, j);
        d.remove(i, j, n);
        float z = d.surface(i, j);
        float cx = originX + (i + 0.5f) * cell, cy = originY + (j + 0.5f) * cell;
        for (int k = 0; k < n; k++) {
            float px0 = cx + (nextFloat() - 0.5f) * 0.9f * cell, py0 = cy + (nextFloat() - 0.5f) * 0.9f * cell;
            int q = spawn(px0, py0, z, 0f, 0f, 0f, kind, wet, LeafParticles.SLIDING);
            if (q < 0) { // cannot happen after the clamp above; never lose the leaf
                d.add(i, j, kind, wet);
                continue;
            }
            float a = (nextFloat() - 0.5f) * 0.6f; // ±17° spread
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            float run = p.creepDistMin + (p.creepDistMax - p.creepDistMin) * nextFloat();
            kick(q, ux * ca - uy * sa, ux * sa + uy * ca, run, slideResist);
        }
        creepBudget -= n;
        crept += n;
    }

    /** Deposit spill over a roof edge: up to {@code n} leaves fall from the edge of {@code (i, j)} into {@code (ti, tj)}. */
    private int spill(int i, int j, int ti, int tj, int n) {
        int m = Math.min(n, Math.min(params.maxReleasePerCell, leaves.free()));
        if (m <= 0) return 0;
        float z = deposit.surface(i, j);
        int kind = deposit.colour(i, j);
        float wet = deposit.wetness(i, j);
        int di = ti - i, dj = tj - j;
        for (int k = 0; k < m; k++) {
            // just across the shared edge, inside the lower subcell
            float px = originX + (ti + 0.5f - 0.45f * di + (di == 0 ? (nextFloat() - 0.5f) * 0.9f : 0f)) * cell;
            float py = originY + (tj + 0.5f - 0.45f * dj + (dj == 0 ? (nextFloat() - 0.5f) * 0.9f : 0f)) * cell;
            spawn(px, py, z, 0.3f * di, 0.3f * dj, 0f, kind, wet, LeafParticles.FLYING);
        }
        released += m;
        return m;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private int spawn(float x, float y, float z, float vx, float vy, float vz, int kind, float wet, byte state) {
        int i = leaves.add();
        if (i < 0) return -1;
        LeafParticles L = leaves;
        LeafParams p = params;
        L.x[i] = x;
        L.y[i] = y;
        L.z[i] = z;
        L.vx[i] = vx;
        L.vy[i] = vy;
        L.vz[i] = vz;
        L.theta[i] = state == LeafParticles.FLYING ? (nextFloat() * 2f - 1f) * 0.6f : 0f;
        L.omega[i] = 0f;
        L.phi[i] = nextFloat() * TWO_PI;
        L.phiRate[i] = (nextFloat() * 2f - 1f) * p.spinRate;
        L.shedPhase[i] = nextFloat() * TWO_PI;
        L.shedFreq[i] = p.shedFreqMin + (p.shedFreqMax - p.shedFreqMin) * nextFloat();
        L.shedAmp[i] = 0.5f + nextFloat();
        L.dragScale[i] = 0.8f + 0.4f * nextFloat();
        L.wet[i] = wet < 0f ? 0f : (wet > 1f ? 1f : wet);
        L.still[i] = 0f;
        L.hop[i] = 0f;
        L.state[i] = state;
        L.kind[i] = (byte) kind;
        L.hops[i] = 0;
        // own sequence, not the physics RNG: adding the renderer's variant must not change any trajectory
        int v = ++variantSeq * 0x9E3779B9;
        L.variant[i] = (byte) ((v ^ (v >>> 15)) >>> 24);
        L.species[i] = species == null ? 0 : (byte) species.at(x, y, v >>> 13);
        return i;
    }

    private boolean exit(int i) {
        leaves.remove(i);
        exited++;
        return false;
    }

    private int cellX(float x) {
        return (int) Math.floor((x - originX) / cell);
    }

    private int cellY(float y) {
        return (int) Math.floor((y - originY) / cell);
    }

    private float nextFloat() {
        int x = rng;
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        rng = x;
        return (x >>> 8) / 16777216f;
    }
}
