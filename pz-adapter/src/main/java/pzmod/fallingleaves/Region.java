package pzmod.fallingleaves;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import zombie.GameTime;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoPlayer;
import zombie.erosion.ErosionMain;
import zombie.erosion.season.ErosionSeason;
import zombie.iso.IsoCell;
import zombie.iso.IsoWorld;
import zombie.iso.weather.ClimateManager;
import zombie.pathfind.VehiclePoly;
import zombie.vehicles.BaseVehicle;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositCodec;
import pzmod.fallingleaves.core.deposit.WarmStart;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.leaf.LeafSim;
import pzmod.fallingleaves.core.wind.WindSampler;
import pzmod.fallingleaves.core.wind.WindSnapshot;

/**
 * The leaves around the first local player (plan §3.3, Stage 4): a 64 × 64 m window of 8 × 8 chunks at ground level,
 * aligned to chunks and scrolled by whole chunks when the player leaves its middle; the {@link LeafSim} over it, the
 * obstacle grid built from the world chunk by chunk, emitting trees, the season and the climate wind, and the
 * {@link WindWorker}. Runs from {@link #frame} once per game frame (Lua {@code OnTickEvenPaused}, DECISIONS D23).
 * Lying leaves of each chunk are kept on disk ({@link LeafCache}, Stage 7, DECISIONS D32): a chunk that enters the
 * window is read back (and caught up for the game time it was away) or, never seen before, warm-started from the
 * season ({@link WarmStart}); a chunk that leaves is written. Main thread only.
 */
final class Region {
    static final int CHUNK = 8;
    static final int CHUNKS = 8;
    static final int SUB = TileObstacles.SUB;
    static final float CELL = 1f / SUB;
    static final int SIZE = CHUNKS * CHUNK * SUB;
    static final int SLOTS = CHUNKS * CHUNKS;
    static final int MAX_TREES = CHUNK * CHUNK;
    /** Wind field: 128 × 128 cells of 0.5 m, centred in the region. */
    static final int WIND_N = 128;
    static final float WIND_CELL = 0.5f;
    /** Leaves shed per second by a size-4 tree at the peak, before wind and density. */
    static final float BASE_RATE = 1.5f;
    /** Shortest time between two obstacle refreshes (SDF + wind field), seconds. */
    static final float REFRESH_S = 0.5f;

    final ObstacleGrid grid = new ObstacleGrid(SIZE, SIZE, CELL);
    final LeafSim sim;
    final WindWorker worker;
    private final TileObstacles tile = new TileObstacles();

    private boolean placed;
    /** Game hours at the last rot step (NaN: not yet seen in this world). */
    private double agedAt = Double.NaN;
    /** Rot is applied in steps of this many game hours (and at once after a sleep). */
    static final double AGE_STEP_H = 0.25;
    /** Lua FallingLeaves_ageLeaves: game hours to add to the next rot step. */
    static volatile float extraAgeHours;
    private int originCX;
    private int originCY;
    private IsoCell cell;

    // per chunk slot (sx + sy·CHUNKS): scan state and trees
    private final boolean[] scanned = new boolean[SLOTS];
    private final int[] slotHash = new int[SLOTS];
    private final int[] treeCount = new int[SLOTS];
    private final float[] treeX = new float[SLOTS * MAX_TREES];
    private final float[] treeY = new float[SLOTS * MAX_TREES];
    private final float[] treeMagic = new float[SLOTS * MAX_TREES];
    private final byte[] treeSize = new byte[SLOTS * MAX_TREES];
    private final float[] treeAcc = new float[SLOTS * MAX_TREES];
    // scratch for remapping slots on scroll
    private final boolean[] tmpScanned = new boolean[SLOTS];
    private final int[] tmpHash = new int[SLOTS];
    private final int[] tmpCount = new int[SLOTS];
    private final float[] tmpX = new float[SLOTS * MAX_TREES];
    private final float[] tmpY = new float[SLOTS * MAX_TREES];
    private final float[] tmpMagic = new float[SLOTS * MAX_TREES];
    private final byte[] tmpSize = new byte[SLOTS * MAX_TREES];
    private int cursor;

    // per chunk slot: client cache (Stage 7, D32)
    static final byte UNKNOWN = 0, LOADING = 1, LOADED = 2, READY = 3;
    private final byte[] state = new byte[SLOTS];
    private final byte[][] loadedData = new byte[SLOTS][];
    private final int[] savedStamp = new int[SLOTS];
    private final float[] savedAgo = new float[SLOTS];
    private final float[] waited = new float[SLOTS];
    private final boolean[] baseReady = new boolean[SLOTS];
    private final byte[] tmpState = new byte[SLOTS];
    private final byte[][] tmpData = new byte[SLOTS][];
    private final int[] tmpStamp = new int[SLOTS];
    private final float[] tmpAgo = new float[SLOTS];
    private final float[] tmpWaited = new float[SLOTS];
    private int saveCursor;
    final LeafCache cache = new LeafCache();
    private final WarmStart warm = new WarmStart();
    /** Folder of the current world's cache; null until placed in a world. */
    private File cacheDir;
    private static boolean decodeWarned;
    /** A chunk is saved at most this often while it changes, real seconds. */
    static final float SAVE_EVERY_S = 15f;
    /** Longest wait for the neighbouring chunks to be scanned before a chunk is generated anyway, real seconds. */
    static final float NEIGHBOUR_WAIT_S = 3f;
    /** A chunk away for less than this many game hours is loaded as it was. */
    static final double CATCH_UP_MIN_H = 1.0;
    /** Leaves a size-4 tree sheds over a whole autumn, as laid by the warm start (Lua FallingLeaves_warmLeaves). */
    static volatile int warmPerTree = 6000;
    /** Lua FallingLeaves_clearCache: forget this world's files and generate the window again. */
    static volatile boolean clearCacheRequest;

    // cache statistics
    long chunksLoaded;
    long chunksWarm;
    long chunksCaughtUp;
    long chunksSaved;
    long leavesLoaded;
    long leavesWarm;
    float lastApplyMs;
    int slotsReady;

    private boolean dirty;
    private float sinceRefresh = REFRESH_S;
    private int rng = 0x2545F491;
    private final float[] free = new float[2];
    private WindSnapshot snapshot;
    private final WindSampler freeStream = (x, y, z, out) -> {
        out[0] = free[0];
        out[1] = free[1];
    };

    // environment of the current frame
    float windX;
    float windY;
    float windSpeed;
    float windAngle;
    float rain;
    int season = -1;
    float progress;
    float playerX;
    float playerY;

    // overlay statistics
    int treesActive;
    int slotsScanned;
    float emitRate;
    long refreshes;
    float lastRefreshMs;

    // dev overrides (Lua)
    static volatile boolean windForced;
    static volatile float forcedKph;
    static volatile float forcedAngle;
    static volatile boolean seasonForced;
    static volatile int forcedSeason;
    static volatile float forcedProgress;
    static volatile float density = 1f;
    /** Sandbox LeafFall: the server's multiplier on top of {@link #density} (live fall and warm start). */
    static volatile float serverDensity = 1f;
    /** Sandbox RotSpeed: × on rot and browning speed; 0 = leaves never rot. */
    static volatile float rotSpeed = 1f;
    /** Mod option: moving leaves at most (the particle pool holds 3000). */
    static volatile int maxMoving = 3000;
    private static final float ROT_HALF_LIFE_DAYS = new LeafParams().rotHalfLifeDays;
    private static final float BROWNING_DAYS = new LeafParams().browningDays;

    Region() {
        sim = new LeafSim(grid, new LeafParams(), 3000, 0x51ed);
        worker = new WindWorker(WIND_N, WIND_N, WIND_CELL, grid, 0x7f4a);
        worker.start();
    }

    /** One game frame. Returns false when there is no world to simulate. */
    boolean frame() {
        IsoWorld world = IsoWorld.instance;
        IsoPlayer player = IsoPlayer.players[0];
        if (world == null || world.currentCell == null || player == null) return false;
        if (world.currentCell != cell) {
            if (cell != null) saveAll(); // the old world (normally already saved by OnSave)
            cell = world.currentCell;
            placed = false; // new world or reload
            agedAt = Double.NaN;
            cacheDir = worldCacheDir();
        }
        worker.heartbeat();
        playerX = player.getX();
        playerY = player.getY();
        follow((int) Math.floor(playerX / CHUNK), (int) Math.floor(playerY / CHUNK));

        float dt = GameTime.isGamePaused() ? 0f : Math.min(0.1f, GameTime.getInstance().getRealworldSecondsSinceLastUpdate());
        scanChunks();
        sinceRefresh += Math.max(dt, 1f / 60f);
        if (dirty && sinceRefresh >= REFRESH_S) refresh();

        environment();
        applyRotSpeed();
        cacheStep(Math.max(dt, 1f / 60f)); // after environment(): warm start and saves need the season
        worker.setBackground(windX, windY);
        WindSnapshot s = worker.exchange.acquire();
        if (s != null) snapshot = s;
        free[0] = windX;
        free[1] = windY;
        sim.setWind(snapshot != null ? snapshot : freeStream);
        sim.setWetness(rain > 0.05f ? 1f : 0f);
        sim.setAmbientWind(windSpeed);
        if (dt > 0f) {
            emit(dt);
            sim.update(dt);
        }
        ageLeaves();
        return true;
    }

    /** Sandbox RotSpeed into the leaf parameters (aging, catch-up and the warm-start model all read them). */
    private void applyRotSpeed() {
        float k = rotSpeed;
        sim.params.rotHalfLifeDays = k <= 0f ? 10000f : Math.min(10000f, ROT_HALF_LIFE_DAYS / k);
        sim.params.browningDays = k <= 0f ? 10000f : Math.min(10000f, BROWNING_DAYS / k);
    }

    /** Rot and browning by game time (plan §3.7, DECISIONS D30); a jump back in time (another save) restarts the clock. */
    private void ageLeaves() {
        double h = GameTime.getInstance().getWorldAgeHours();
        float extra = extraAgeHours;
        if (extra > 0f) {
            extraAgeHours = 0f;
            sim.age(extra);
        }
        if (Double.isNaN(agedAt) || h < agedAt) {
            agedAt = h;
            return;
        }
        double d = h - agedAt;
        if (d < AGE_STEP_H) return;
        agedAt = h;
        sim.age((float) Math.min(d, 24.0 * 365));
    }

    WindSnapshot snapshot() {
        return snapshot;
    }

    /** Lua FallingLeaves_dropLeaves: {@code n} leaves released 8 m above (x, y), spread over a 1.5 m disc. */
    int dropLeaves(float x, float y, int n) {
        int ok = 0;
        for (int k = 0; k < n; k++) {
            double a = k * 2.399963, d = 1.5 * Math.sqrt((k + 0.5) / n);
            if (sim.emit(x + (float) (d * Math.cos(a)), y + (float) (d * Math.sin(a)), 8f, 0f, 0f, 0f, 110 + (k * 37) % 60, 0f)) ok++;
        }
        return ok;
    }

    /**
     * Leaves lying on world tile {@code (x, y)} on a floor of plane {@code z} (0 ground, 1–2 flat roofs, as
     * {@link Carpets#levelOf}); −1 when the tile is outside the window. Footsteps (Stage 8) ask this for every
     * walking character, so a tile without leaves costs one lookup.
     */
    int leavesOnTile(int x, int y, int z) {
        var d = sim.deposit;
        int i0 = Math.round((x - sim.originX()) / CELL), j0 = Math.round((y - sim.originY()) / CELL);
        if (!d.inside(i0, j0) || !d.inside(i0 + SUB - 1, j0 + SUB - 1)) return -1;
        if (d.tileCount(i0 / SUB, j0 / SUB) == 0) return 0;
        int n = 0;
        for (int j = j0; j < j0 + SUB; j++)
            for (int i = i0; i < i0 + SUB; i++) {
                int c = d.count(i, j);
                if (c > 0 && Carpets.levelOf(d.base(i, j)) == z) n += c;
            }
        return n;
    }

    /** Pile radius of a rake stroke, subcells (0.375 m). */
    static final float RAKE_PILE = 3f;

    /**
     * Rake (Stage 8, plan §3.11): the leaves lying on the {@code (2r+1)²} tiles around world tile {@code (x, y)} on the
     * floor plane of that tile go into one pile in its middle ({@link pzmod.fallingleaves.core.deposit.DepositGrid#gather}).
     * Only leaves on plane {@code z}; the tiles outside the window are left alone. Returns how many leaves moved.
     */
    long rake(int x, int y, int z, int r) {
        var d = sim.deposit;
        int ti = Math.round((x - sim.originX()) / CELL), tj = Math.round((y - sim.originY()) / CELL);
        if (!d.inside(ti, tj) || !d.inside(ti + SUB - 1, tj + SUB - 1)) return 0;
        // the pile goes on the floor subcell of plane z nearest the tile's middle (a tree trunk, a post or a
        // fence may stand in the middle; seen in game 2026-12-16 under a dogwood)
        int ci = -1, cj = -1, best = Integer.MAX_VALUE;
        for (int j = tj; j < tj + SUB; j++)
            for (int i = ti; i < ti + SUB; i++) {
                if (Carpets.levelOf(d.base(i, j)) != z) continue;
                int di = 2 * (i - ti) - (SUB - 1), dj = 2 * (j - tj) - (SUB - 1), dd = di * di + dj * dj;
                if (dd < best) {
                    best = dd;
                    ci = i;
                    cj = j;
                }
            }
        if (ci < 0) return 0;
        int i0 = Math.round((x - r - sim.originX()) / CELL), j0 = Math.round((y - r - sim.originY()) / CELL);
        int i1 = i0 + (2 * r + 1) * SUB - 1, j1 = j0 + (2 * r + 1) * SUB - 1;
        return d.gather(i0, j0, i1, j1, ci, cj, RAKE_PILE, sim.params.stepUp);
    }

    /** Removes all leaves (Lua FallingLeaves_clear). */
    void clearLeaves() {
        sim.clear();
    }

    // ---------------------------------------------------------------- window

    private void follow(int pcx, int pcy) {
        int wantX = pcx - CHUNKS / 2, wantY = pcy - CHUNKS / 2;
        if (!placed) {
            reset(wantX, wantY);
            return;
        }
        int sx = pcx - originCX, sy = pcy - originCY;
        if (sx >= 2 && sx <= CHUNKS - 3 && sy >= 2 && sy <= CHUNKS - 3) return;
        int dcx = wantX - originCX, dcy = wantY - originCY;
        if (Math.abs(dcx) >= CHUNKS || Math.abs(dcy) >= CHUNKS) {
            reset(wantX, wantY); // teleport: nothing to keep
            return;
        }
        for (int s = 0; s < SLOTS; s++) {
            int nx = s % CHUNKS - dcx, ny = s / CHUNKS - dcy; // where the slot will be after the scroll
            if (nx < 0 || ny < 0 || nx >= CHUNKS || ny >= CHUNKS) saveSlot(s);
        }
        sim.scroll(dcx * CHUNK * SUB, dcy * CHUNK * SUB);
        originCX = wantX;
        originCY = wantY;
        remapSlots(dcx, dcy);
        dirty = true;
        FallingLeaves.debug("region scrolled by " + dcx + "," + dcy + " chunks to " + originCX + "," + originCY);
    }

    private void reset(int cx, int cy) {
        if (placed) saveAll(); // teleport: keep what lay around the old place
        originCX = cx;
        originCY = cy;
        placed = true;
        sim.clear();
        grid.clear();
        sim.setOrigin(cx * CHUNK, cy * CHUNK);
        Arrays.fill(scanned, false);
        Arrays.fill(slotHash, 0);
        Arrays.fill(treeCount, 0);
        Arrays.fill(state, UNKNOWN);
        Arrays.fill(loadedData, null);
        Arrays.fill(baseReady, false);
        snapshot = null;
        dirty = true;
        FallingLeaves.debug("region placed at chunk " + cx + "," + cy);
    }

    private void remapSlots(int dcx, int dcy) {
        System.arraycopy(scanned, 0, tmpScanned, 0, SLOTS);
        System.arraycopy(slotHash, 0, tmpHash, 0, SLOTS);
        System.arraycopy(treeCount, 0, tmpCount, 0, SLOTS);
        System.arraycopy(treeX, 0, tmpX, 0, treeX.length);
        System.arraycopy(treeY, 0, tmpY, 0, treeY.length);
        System.arraycopy(treeMagic, 0, tmpMagic, 0, treeMagic.length);
        System.arraycopy(treeSize, 0, tmpSize, 0, treeSize.length);
        System.arraycopy(state, 0, tmpState, 0, SLOTS);
        System.arraycopy(loadedData, 0, tmpData, 0, SLOTS);
        System.arraycopy(savedStamp, 0, tmpStamp, 0, SLOTS);
        System.arraycopy(savedAgo, 0, tmpAgo, 0, SLOTS);
        System.arraycopy(waited, 0, tmpWaited, 0, SLOTS);
        Arrays.fill(baseReady, false); // the deposit floor follows at the next refresh
        for (int sy = 0; sy < CHUNKS; sy++)
            for (int sx = 0; sx < CHUNKS; sx++) {
                int s = sx + sy * CHUNKS, ox = sx + dcx, oy = sy + dcy;
                if (ox < 0 || oy < 0 || ox >= CHUNKS || oy >= CHUNKS) {
                    scanned[s] = false;
                    slotHash[s] = 0;
                    treeCount[s] = 0;
                    state[s] = UNKNOWN;
                    loadedData[s] = null;
                    savedStamp[s] = 0;
                    savedAgo[s] = 0f;
                    waited[s] = 0f;
                    continue;
                }
                int o = ox + oy * CHUNKS;
                state[s] = tmpState[o];
                loadedData[s] = tmpData[o];
                savedStamp[s] = tmpStamp[o];
                savedAgo[s] = tmpAgo[o];
                waited[s] = tmpWaited[o];
                scanned[s] = tmpScanned[o];
                slotHash[s] = tmpHash[o];
                treeCount[s] = tmpCount[o];
                System.arraycopy(tmpX, o * MAX_TREES, treeX, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpY, o * MAX_TREES, treeY, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpMagic, o * MAX_TREES, treeMagic, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpSize, o * MAX_TREES, treeSize, s * MAX_TREES, MAX_TREES);
            }
    }

    // ---------------------------------------------------------------- obstacles

    /** New slots first (up to 4 a frame), then one slot a frame round-robin: the whole window in about a second. */
    private void scanChunks() {
        int budget = 4;
        for (int s = 0; s < SLOTS && budget > 0; s++)
            if (!scanned[s]) {
                scanSlot(s);
                budget--;
            }
        if (budget == 4) {
            scanSlot(cursor);
            cursor = (cursor + 1) % SLOTS;
        }
        int n = 0;
        for (int s = 0; s < SLOTS; s++) if (scanned[s]) n++;
        slotsScanned = n;
    }

    private void scanSlot(int s) {
        int sx = s % CHUNKS, sy = s / CHUNKS;
        int wx0 = (originCX + sx) * CHUNK, wy0 = (originCY + sy) * CHUNK;
        int i0 = sx * CHUNK * SUB, j0 = sy * CHUNK * SUB;
        int hash = 17, loaded = 0, trees = 0;
        int base = s * MAX_TREES;
        for (int y = 0; y < CHUNK; y++)
            for (int x = 0; x < CHUNK; x++) {
                var sq = cell.getGridSquare(wx0 + x, wy0 + y, 0);
                if (sq != null) loaded++;
                WorldScan.scan(sq, tile);
                hash = 31 * hash + tile.hash();
                if (WorldScan.treeSize > 0 && trees < MAX_TREES) {
                    treeX[base + trees] = wx0 + x + 0.5f;
                    treeY[base + trees] = wy0 + y + 0.5f;
                    treeMagic[base + trees] = WorldScan.treeMagic;
                    treeSize[base + trees] = (byte) WorldScan.treeSize;
                    trees++;
                }
            }
        hash = 31 * hash + vehicleHash(wx0, wy0);
        treeCount[s] = trees;
        if (loaded == 0) {
            // not streamed in yet: open ground for now, try again soon
            if (scanned[s] || slotHash[s] != 0) clearSlot(i0, j0);
            scanned[s] = false;
            baseReady[s] = false;
            slotHash[s] = 0;
            return;
        }
        boolean changed = !scanned[s] || slotHash[s] != hash;
        scanned[s] = true;
        if (!changed) return;
        slotHash[s] = hash;
        baseReady[s] = false;
        for (int y = 0; y < CHUNK; y++)
            for (int x = 0; x < CHUNK; x++) {
                WorldScan.scan(cell.getGridSquare(wx0 + x, wy0 + y, 0), tile);
                tile.write(grid, i0 + x * SUB, j0 + y * SUB);
            }
        stampVehicles(wx0, wy0, i0, j0);
        dirty = true;
    }

    private void clearSlot(int i0, int j0) {
        for (int j = j0; j < j0 + CHUNK * SUB; j++)
            for (int i = i0; i < i0 + CHUNK * SUB; i++) grid.set(i, j, 0f, 1f, ObstacleGrid.SURFACE_GROUND);
        dirty = true;
    }

    /** Pose of the vehicles overlapping chunk (wx0, wy0), quantised to 0.1 m, so a moved vehicle restamps the chunk. */
    private int vehicleHash(int wx0, int wy0) {
        int h = 0;
        var vehicles = cell.getVehicles();
        if (vehicles == null) return 0;
        for (BaseVehicle v : vehicles) {
            if (moving(v)) continue;
            VehiclePoly p = v.getPoly();
            if (p == null || !overlaps(p, wx0, wy0)) continue;
            h = 31 * h + Math.round(p.x1 * 10f);
            h = 31 * h + Math.round(p.y1 * 10f);
            h = 31 * h + Math.round(p.x3 * 10f);
            h = 31 * h + Math.round(p.y3 * 10f);
        }
        return h;
    }

    private void stampVehicles(int wx0, int wy0, int i0, int j0) {
        var vehicles = cell.getVehicles();
        if (vehicles == null) return;
        for (BaseVehicle v : vehicles) {
            if (moving(v)) continue;
            VehiclePoly p = v.getPoly();
            if (p == null || p.z > 0.5f || !overlaps(p, wx0, wy0)) continue;
            for (int j = 0; j < CHUNK * SUB; j++)
                for (int i = 0; i < CHUNK * SUB; i++) {
                    float x = wx0 + (i + 0.5f) * CELL, y = wy0 + (j + 0.5f) * CELL;
                    if (insideQuad(p, x, y)) grid.set(i0 + i, j0 + j, 1.4f, 0f, ObstacleGrid.SURFACE_VEHICLE);
                }
        }
    }

    /**
     * Moving vehicles are left out of the obstacle map: each move would restamp chunks and recompute the SDF
     * (~15 ms for the region, DECISIONS D25). Their air wake is Stage 9.
     */
    private static boolean moving(BaseVehicle v) {
        return Math.abs(v.getCurrentSpeedKmHour()) > 1f;
    }

    private static boolean overlaps(VehiclePoly p, int wx0, int wy0) {
        float minX = Math.min(Math.min(p.x1, p.x2), Math.min(p.x3, p.x4));
        float maxX = Math.max(Math.max(p.x1, p.x2), Math.max(p.x3, p.x4));
        float minY = Math.min(Math.min(p.y1, p.y2), Math.min(p.y3, p.y4));
        float maxY = Math.max(Math.max(p.y1, p.y2), Math.max(p.y3, p.y4));
        return maxX >= wx0 && minX <= wx0 + CHUNK && maxY >= wy0 && minY <= wy0 + CHUNK;
    }

    /** Point in the convex quad 1-2-3-4 (either winding). */
    static boolean insideQuad(VehiclePoly p, float x, float y) {
        float c1 = cross(p.x1, p.y1, p.x2, p.y2, x, y), c2 = cross(p.x2, p.y2, p.x3, p.y3, x, y);
        float c3 = cross(p.x3, p.y3, p.x4, p.y4, x, y), c4 = cross(p.x4, p.y4, p.x1, p.y1, x, y);
        return (c1 >= 0 && c2 >= 0 && c3 >= 0 && c4 >= 0) || (c1 <= 0 && c2 <= 0 && c3 <= 0 && c4 <= 0);
    }

    private static float cross(float ax, float ay, float bx, float by, float px, float py) {
        return (bx - ax) * (py - ay) - (by - ay) * (px - ax);
    }

    private void refresh() {
        long t0 = System.nanoTime();
        sim.obstaclesChanged();
        for (int s = 0; s < SLOTS; s++) baseReady[s] = scanned[s];
        worker.postObstacles(grid, sim.originX(), sim.originY());
        lastRefreshMs = (System.nanoTime() - t0) / 1e6f;
        refreshes++;
        dirty = false;
        sinceRefresh = 0f;
    }

    // ---------------------------------------------------------------- client cache (Stage 7, D32)

    /** {@code ~/Zomboid/FallingLeaves/<GameMode>/<save>/0}: the last two parts of the game's own save folder (RECON §7). */
    private static File worldCacheDir() {
        ZomboidFileSystem fs = ZomboidFileSystem.instance;
        File save = new File(fs.getCurrentSaveDir());
        String mode = save.getParentFile() == null ? "_" : save.getParentFile().getName();
        return LeafCache.worldDir(fs.getCacheDir(), mode, save.getName());
    }

    private void cacheStep(float dt) {
        if (clearCacheRequest) {
            clearCacheRequest = false;
            if (cacheDir != null) {
                cache.clear(cacheDir);
                placed = false; // reset() below the next follow; nothing is saved first
                sim.clear();
                Arrays.fill(state, UNKNOWN);
                FallingLeaves.debug("leaf cache cleared: " + cacheDir);
            }
            return;
        }
        if (cacheDir == null) return;
        for (LeafCache.Loaded l; (l = cache.poll()) != null; ) {
            if (l.dir != cacheDir) continue; // another world
            int sx = l.cx - originCX, sy = l.cy - originCY;
            if (sx < 0 || sy < 0 || sx >= CHUNKS || sy >= CHUNKS) continue; // scrolled away meanwhile
            int s = sx + sy * CHUNKS;
            if (state[s] != LOADING) continue;
            state[s] = LOADED;
            loadedData[s] = l.data;
            waited[s] = 0f;
        }
        int ready = 0, applyAt = -1;
        for (int s = 0; s < SLOTS; s++) {
            savedAgo[s] += dt;
            switch (state[s]) {
                case UNKNOWN -> {
                    state[s] = LOADING;
                    cache.load(cacheDir, originCX + s % CHUNKS, originCY + s / CHUNKS);
                }
                case LOADED -> {
                    waited[s] += dt;
                    if (applyAt < 0 && canApply(s)) applyAt = s;
                }
                case READY -> ready++;
                default -> {}
            }
        }
        if (applyAt >= 0) {
            long t0 = System.nanoTime();
            apply(applyAt);
            lastApplyMs = (System.nanoTime() - t0) / 1e6f;
            ready++;
        }
        slotsReady = ready;
        // one slot a frame round-robin: write what changed, at most every SAVE_EVERY_S
        int s = saveCursor;
        saveCursor = (saveCursor + 1) % SLOTS;
        if (state[s] == READY && savedAgo[s] >= SAVE_EVERY_S && slotStamp(s) != savedStamp[s]) saveSlot(s);
    }

    /** The chunk's floor is in the deposit grid, and so are its neighbours' trees and floors (or waited long enough). */
    private boolean canApply(int s) {
        if (!baseReady[s] || dirty) return false;
        if (waited[s] >= NEIGHBOUR_WAIT_S) return true;
        int sx = s % CHUNKS, sy = s / CHUNKS;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                int nx = sx + dx, ny = sy + dy;
                if (nx < 0 || ny < 0 || nx >= CHUNKS || ny >= CHUNKS) continue;
                if (!baseReady[nx + ny * CHUNKS]) return false;
            }
        return true;
    }

    /** Puts the read file (or the warm start) of slot {@code s} into the deposit and marks it READY. */
    private void apply(int s) {
        byte[] data = loadedData[s];
        loadedData[s] = null;
        state[s] = READY;
        savedAgo[s] = SAVE_EVERY_S; // written at its next turn
        savedStamp[s] = 0;
        int sx = s % CHUNKS, sy = s / CHUNKS, n = CHUNK * SUB;
        int i0 = sx * n, j0 = sy * n;
        double now = GameTime.getInstance().getWorldAgeHours();
        float days = seasonDays();
        float half = sim.params.rotHalfLifeDays;
        DepositCodec.Block b = null;
        if (data != null) {
            try {
                b = DepositCodec.decode(data, n, n);
            } catch (IOException e) {
                String msg = "leaf cache: chunk " + (originCX + sx) + "," + (originCY + sy) + " ignored (" + e.getMessage() + "), generated again";
                if (!decodeWarned) {
                    decodeWarned = true;
                    FallingLeaves.warn(msg);
                } else {
                    FallingLeaves.debug(msg);
                }
            }
        }
        if (b == null) {
            long laid = layTrees(s, 1f, 0f, 0f, 0, days, half, 0);
            chunksWarm++;
            leavesWarm += laid;
            FallingLeaves.debug("chunk " + (originCX + sx) + "," + (originCY + sy) + " warm-started: " + laid + " leaves");
            return;
        }
        sim.deposit.addBlock(i0, j0, n, n, b.counts, b.wets, b.colours);
        long loaded = b.total();
        chunksLoaded++;
        leavesLoaded += loaded;
        double away = now - b.savedHours;
        if (away >= CATCH_UP_MIN_H) {
            float h = (float) Math.min(away, 24.0 * 365);
            int tx0 = i0 / SUB, ty0 = j0 / SUB; // deposit tiles are 1 m = SUB subcells
            sim.ageTiles(tx0, ty0, tx0 + CHUNK, ty0 + CHUNK, h);
            float decay = (float) Math.pow(0.5, h / (half * 24.0));
            long laid = layTrees(s, 1f, decay, b.progress, b.season, days, half, (int) (b.savedHours * 4));
            chunksCaughtUp++;
            leavesWarm += laid;
            FallingLeaves.debug("chunk " + (originCX + sx) + "," + (originCY + sy) + " loaded " + loaded + ", away " + h + " h, +" + laid);
        }
    }

    /**
     * Lays into slot {@code s} the leaves the trees of it and its neighbours dropped: per tree
     * {@code K·(lying(now) − decay·lying(then))} (then = the save; decay 0 for a warm start).
     */
    private long layTrees(int s, float scale, float decay, float thenProgress, int thenSeason, float days, float half, int salt) {
        int sx = s % CHUNKS, sy = s / CHUNKS, n = CHUNK * SUB;
        int i0 = sx * n, j0 = sy * n;
        float wet = rain > 0.05f ? 1f : 0f;
        long laid = 0;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                int nx = sx + dx, ny = sy + dy;
                if (nx < 0 || ny < 0 || nx >= CHUNKS || ny >= CHUNKS) continue;
                int o = nx + ny * CHUNKS;
                for (int k = 0; k < treeCount[o]; k++) {
                    int t = o * MAX_TREES + k;
                    float magic = treeMagic[t];
                    float share = LeafFall.lying(season, progress, magic, days, half);
                    if (decay > 0f) share -= decay * LeafFall.lying(thenSeason, thenProgress, magic, days, half);
                    int size = treeSize[t];
                    int count = Math.round(scale * share * warmPerTree * (0.5f + 0.125f * size) * density * serverDensity);
                    if (count <= 0) continue;
                    float ph = LeafFall.phase(progress, magic);
                    int lo = season == LeafFall.AUTUMN ? LeafFall.colour(ph - 0.5f, 0f) : 200;
                    int hi = season == LeafFall.AUTUMN ? LeafFall.colour(ph, 1f) : 255;
                    warm.crown = (0.8f + 0.3f * size) * SUB;
                    int wx = (int) Math.floor(treeX[t]), wy = (int) Math.floor(treeY[t]);
                    int seed = (wx * 73856093) ^ (wy * 19349663) ^ (salt * 83492791);
                    laid += warm.layTree(sim.deposit, sim.shelter, i0, j0, n, n,
                            (treeX[t] - sim.originX()) / CELL, (treeY[t] - sim.originY()) / CELL,
                            count, lo, hi, wet, seed);
                }
            }
        return laid;
    }

    /** Days of the current season (ErosionSeason), 90 when unknown. */
    private static float seasonDays() {
        ErosionMain em = ErosionMain.getInstance();
        ErosionSeason es = em == null ? null : em.getSeasons();
        float d = es == null ? 0f : es.getSeasonDays();
        return d > 0f ? d : 90f;
    }

    private int slotStamp(int s) {
        int n = CHUNK * SUB;
        return sim.deposit.blockStamp((s % CHUNKS) * n, (s / CHUNKS) * n, n, n);
    }

    /** Queues slot {@code s} for writing if it is READY (a slot not yet loaded would overwrite its file with less). */
    private void saveSlot(int s) {
        if (cacheDir == null || state[s] != READY) return;
        int n = CHUNK * SUB;
        DepositCodec.Block b = DepositCodec.read(sim.deposit, (s % CHUNKS) * n, (s / CHUNKS) * n, n, n);
        b.savedHours = GameTime.getInstance().getWorldAgeHours();
        b.season = season;
        b.progress = progress;
        savedStamp[s] = slotStamp(s);
        savedAgo[s] = 0f;
        chunksSaved++;
        cache.save(cacheDir, originCX + s % CHUNKS, originCY + s / CHUNKS, () -> DepositCodec.encode(b));
    }

    /** Queues every READY slot (OnSave, teleport, world change). */
    void saveAll() {
        if (!placed) return;
        for (int s = 0; s < SLOTS; s++) saveSlot(s);
    }

    // ---------------------------------------------------------------- environment and emission

    private void environment() {
        float kph, angle;
        if (windForced) {
            kph = forcedKph;
            angle = forcedAngle;
        } else {
            ClimateManager cm = ClimateManager.getInstance();
            kph = cm.getWindspeedKph();
            angle = cm.getWindAngleDegrees();
            rain = cm.getRainIntensity();
        }
        if (windForced) rain = ClimateManager.getInstance().getRainIntensity();
        if (!Float.isFinite(kph) || kph < 0f) kph = 0f;
        if (!Float.isFinite(rain)) rain = 0f;
        windSpeed = kph / 3.6f;
        windAngle = angle;
        // ClimateManager's angle: the wind blows toward (sin θ, cos θ) in world x/y (FF DECISIONS D32, RECON §9)
        double th = Math.toRadians(angle);
        windX = (float) Math.sin(th) * windSpeed;
        windY = (float) Math.cos(th) * windSpeed;

        if (seasonForced) {
            season = forcedSeason;
            progress = forcedProgress;
        } else {
            ErosionMain em = ErosionMain.getInstance();
            ErosionSeason es = em == null ? null : em.getSeasons();
            if (es == null) {
                season = -1;
                progress = 0f;
            } else {
                season = es.getSeason();
                float days = es.getSeasonDays();
                progress = days > 0f ? es.getSeasonDay() / days : 0f;
            }
        }
    }

    private void emit(float dt) {
        int active = 0;
        float total = 0f;
        float dens = density * serverDensity;
        if (season == LeafFall.AUTUMN && dens > 0f) {
            float windBoost = 1f + 0.15f * windSpeed;
            int cap = maxMoving;
            for (int s = 0; s < SLOTS; s++) {
                int n = treeCount[s];
                for (int k = 0; k < n; k++) {
                    int t = s * MAX_TREES + k;
                    float ph = LeafFall.phase(progress, treeMagic[t]);
                    float in = LeafFall.intensity(ph);
                    if (in <= 0f) continue;
                    active++;
                    int size = treeSize[t];
                    float rate = BASE_RATE * in * (0.5f + 0.125f * size) * windBoost * dens;
                    total += rate;
                    treeAcc[t] += rate * dt;
                    while (treeAcc[t] >= 1f) {
                        treeAcc[t] -= 1f;
                        if (sim.leaves.count() < cap) emitLeaf(treeX[t], treeY[t], size, ph);
                    }
                }
            }
        }
        treesActive = active;
        emitRate = total;
    }

    private void emitLeaf(float tx, float ty, int size, float phase) {
        float r = 0.8f + 0.3f * size;
        float a = nextFloat() * 6.2831855f, d = r * (float) Math.sqrt(nextFloat());
        float h = 2f + 0.7f * size;
        float z = h * (0.55f + 0.45f * nextFloat());
        int kind = LeafFall.colour(phase, nextFloat());
        sim.emit(tx + d * (float) Math.cos(a), ty + d * (float) Math.sin(a), z, 0f, 0f, 0f, kind, rain > 0.05f ? 1f : 0f);
    }

    /**
     * Mean leaves per floor subcell within 0.5 m of a wall, fence or curb, divided by the mean over the other open
     * ground subcells (on demand, for tests: "leaves gather at walls" > 1). NaN when nothing lies yet.
     */
    float edgeRatio() {
        var d = sim.deposit;
        long nearSum = 0, farSum = 0;
        int nearN = 0, farN = 0;
        for (int j = 0; j < SIZE; j++)
            for (int i = 0; i < SIZE; i++) {
                if (!d.hasFloor(i, j) || grid.obstacleHeight(i, j) > 0.2f) continue;
                boolean near = false;
                for (int dj = -4; dj <= 4 && !near; dj++)
                    for (int di = -4; di <= 4; di++) {
                        int ni = i + di, nj = j + dj;
                        if (!grid.inside(ni, nj)) continue;
                        byte sf = grid.surface(ni, nj);
                        if (grid.obstacleHeight(ni, nj) > 0f && (sf == ObstacleGrid.SURFACE_WALL || sf == ObstacleGrid.SURFACE_FENCE
                                || sf == ObstacleGrid.SURFACE_CURB || sf == ObstacleGrid.SURFACE_ROOF)) {
                            near = true;
                            break;
                        }
                    }
                if (near) { nearSum += d.count(i, j); nearN++; } else { farSum += d.count(i, j); farN++; }
            }
        if (nearN == 0 || farN == 0 || nearSum + farSum == 0) return Float.NaN;
        return (nearSum / (float) nearN) / Math.max(1e-6f, farSum / (float) farN);
    }

    int treeTotal() {
        int n = 0;
        for (int s = 0; s < SLOTS; s++) n += treeCount[s];
        return n;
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
