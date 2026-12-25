package pzmod.fallingleaves;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import zombie.GameTime;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.erosion.ErosionMain;
import zombie.erosion.season.ErosionSeason;
import zombie.iso.IsoCell;
import zombie.iso.IsoPuddles;
import zombie.iso.IsoWorld;
import zombie.iso.weather.ClimateManager;
import zombie.pathfind.VehiclePoly;
import zombie.vehicles.BaseVehicle;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositCodec;
import pzmod.fallingleaves.core.deposit.PileShaper;
import pzmod.fallingleaves.core.deposit.WarmStart;
import pzmod.fallingleaves.core.leaf.GroundWetness;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.leaf.LeafSim;
import pzmod.fallingleaves.core.leaf.SpeciesMap;
import pzmod.fallingleaves.core.wind.VehicleWake;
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
    /** Shortest time between two obstacle posts to the wind field, seconds. */
    static final float REFRESH_S = 0.5f;
    /**
     * Main-thread time per frame for refreshing the leaves' floors, distances and shelter after the obstacles changed
     * (D36): pieces of a chunk until this is spent, at least one.
     */
    static final long REFRESH_BUDGET_NS = 2_000_000L;

    final ObstacleGrid grid = new ObstacleGrid(SIZE, SIZE, CELL);
    final LeafSim sim;
    final WindWorker worker;
    private final TileObstacles tile = new TileObstacles();

    private boolean placed;
    /** Per slot, game hours its leaves have been aged up to (NaN: not yet seen). */
    private final double[] agedAt = new double[SLOTS];
    private final double[] tmpAged = new double[SLOTS];
    private int ageCursor;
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
    private final byte[] treeSpecies = new byte[SLOTS * MAX_TREES];
    /** The trees or the window changed: {@link #speciesMap} is rebuilt this frame. */
    private boolean speciesDirty = true;
    private final SpeciesMap speciesMap = new SpeciesMap(CHUNKS * CHUNK, TreeSpecies.NAMES.length);
    private final float[] treeAcc = new float[SLOTS * MAX_TREES];
    /** Per tree: leaves the season says it shed minus the leaves it dropped (D46); below 0 = shown too many. */
    private final float[] treeOwed = new float[SLOTS * MAX_TREES];
    private final float[] tmpOwed = new float[SLOTS * MAX_TREES];
    /** Game hours up to which the trees have shed (NaN: not yet in this world). */
    private double emitAt = Double.NaN;
    /** Leaves the season model has shed from the trees in the window since the game started (stats). */
    double leavesDue;
    /** Longest jump of game time shed at once, hours. */
    private static final double MAX_OWED_H = 72.0;
    /** Leaves laid directly per frame at most; the rest stays owed. */
    private static final int MAX_LAYS = 200;
    /** Surplus a tree remembers at most, and from which single leaves are taken too, not only from layers. */
    private static final float MAX_DEBT = 300f;
    private static final float THIN_DEBT = 60f;
    /** Subcells with more leaves are heaps (raked, drifts at walls): nothing is taken back from them. */
    private static final int HEAP_LEAVES = 16;
    // scratch for remapping slots on scroll
    private final boolean[] tmpScanned = new boolean[SLOTS];
    private final int[] tmpHash = new int[SLOTS];
    private final int[] tmpCount = new int[SLOTS];
    private final float[] tmpX = new float[SLOTS * MAX_TREES];
    private final float[] tmpY = new float[SLOTS * MAX_TREES];
    private final float[] tmpMagic = new float[SLOTS * MAX_TREES];
    private final byte[] tmpSize = new byte[SLOTS * MAX_TREES];
    private final byte[] tmpSpecies = new byte[SLOTS * MAX_TREES];
    private int cursor;

    // per chunk slot: client cache (Stage 7, D32)
    static final byte UNKNOWN = 0, LOADING = 1, LOADED = 2, READY = 3;
    /** Its trees are being laid over frames ({@link #job}); not saved yet, so a chunk that leaves now starts over. */
    static final byte APPLYING = 4;
    private final WarmJob job = new WarmJob();
    /** Main-thread time per frame for laying warm-start leaves (D39), at least one tree; larger while the window first fills. */
    static final long APPLY_BUDGET_NS = 1_000_000L, APPLY_BUDGET_FILL_NS = 6_000_000L;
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
    /** Longest {@link #cacheStep} laying in a frame since the last {@code FallingLeaves_perf()}. */
    float maxApplyMs;
    int slotsReady;

    /** The obstacles changed since the wind field last got them. */
    private boolean windDirty;
    private float sinceRefresh = REFRESH_S;
    private float sinceFull = REFRESH_S;
    private int rng = 0x2545F491;
    private final float[] free = new float[2];
    private WindSnapshot snapshot;
    /** Air dragged by moving vehicles (D39). */
    private final VehicleWake wake = new VehicleWake();
    /** Moving vehicles with a wake this frame; Lua FallingLeaves_wake. */
    int wakes;
    static volatile boolean wakeOn = true;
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
    /** Wetness of the leaves on the ground (D40); drawing, simulation and new leaves all read this one value. */
    final GroundWetness ground = new GroundWetness();
    /** World age at the last {@link #groundWetness}; NaN: a new world, the wetness starts from what the cache or weather say. */
    private double wetAt = Double.NaN;
    /** True until the first saved chunk of this world has told how wet its leaves were. */
    private boolean wetFromCache;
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
    /** Longest refresh in a frame since the world was entered (Lua FallingLeaves_stats resets nothing). */
    float maxRefreshMs;
    long refreshedCells;
    long windPosts;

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
    /** Mean sinking speed of a leaf in calm air, m/s (docs/SIM_BASELINE.md: 1.33), for {@link #emitLeaf} direct. */
    static final float FALL_SPEED = 1.33f;
    /** Lua FallingLeaves_lod: level of detail by zoom (D37) on / off. */
    static volatile boolean lodOn = true;
    /** Margin around the screen within which trees shed leaves into the air, metres (leaves drift into view). */
    static final float LOD_MARGIN_M = 8f;
    /** Zoom up to which the full {@link #maxMoving} fly; farther out the cap falls as 1/zoom, to {@link #LOD_MIN}. */
    static final float LOD_FULL_ZOOM = 1.25f;
    static final float LOD_MIN = 0.4f;
    /** This frame: radius around the player within which trees shed into the air, and the cap of moving leaves. */
    float lodRadius = Float.MAX_VALUE;
    int lodCap = 3000;
    /** Leaves laid straight onto the ground by the LOD so far. */
    long laidDirect;

    /** {@link #lodRadius} and {@link #lodCap} from player 1's view (zoom, screen size, split screen). */
    private void lod() {
        int cap = maxMoving;
        if (!lodOn) {
            lodRadius = Float.MAX_VALUE;
            lodCap = cap;
            return;
        }
        Core core = Core.getInstance();
        float zoom = core.getZoom(0);
        float w = core.getScreenWidth(), h = core.getScreenHeight();
        if (IsoPlayer.numPlayers > 1) w /= 2;
        if (IsoPlayer.numPlayers > 2) h /= 2;
        // a world circle of radius R is an ellipse of semi-axes 64·√2·R by 32·√2·R pixels (zoom 1): cover the screen
        float ax = 0.5f * w * zoom / 90.51f, ay = 0.5f * h * zoom / 45.25f;
        lodRadius = (float) Math.sqrt(ax * ax + ay * ay) + LOD_MARGIN_M;
        lodCap = zoom <= LOD_FULL_ZOOM ? cap : Math.round(cap * Math.max(LOD_MIN, LOD_FULL_ZOOM / zoom));
    }

    /** Lua FallingLeaves_stress: leaves kept in the air for a benchmark (0 = off). */
    static volatile int stress;
    /** Mod option: moving leaves at most (the particle pool holds 3000). */
    static volatile int maxMoving = 3000;
    private static final float ROT_HALF_LIFE_DAYS = new LeafParams().rotHalfLifeDays;
    private static final float BROWNING_DAYS = new LeafParams().browningDays;

    Region() {
        sim = new LeafSim(grid, new LeafParams(), 3000, 0x51ed);
        sim.species = speciesMap;
        worker = new WindWorker(WIND_N, WIND_N, WIND_CELL, grid, 0x7f4a);
        worker.start();
    }

    /** One game frame. Returns false when there is no world to simulate. */
    boolean frame() {
        IsoWorld world = IsoWorld.instance;
        IsoPlayer player = IsoPlayer.players[0];
        if (world == null || world.currentCell == null || player == null) return false;
        if (world.currentCell != cell) {
            // the old world is not saved here: OnSave did it, and the clock is already the new world's (D45)
            cell = world.currentCell;
            placed = false; // new world or reload
            wetAt = Double.NaN;
            emitAt = Double.NaN;
            cacheDir = worldCacheDir();
        }
        Perf.begin();
        worker.heartbeat();
        playerX = player.getX();
        playerY = player.getY();
        follow((int) Math.floor(playerX / CHUNK), (int) Math.floor(playerY / CHUNK));
        Perf.mark(Perf.Part.SCROLL);

        float dt = GameTime.isGamePaused() ? 0f : Math.min(0.1f, GameTime.getInstance().getRealworldSecondsSinceLastUpdate());
        scanChunks();
        if (speciesDirty) mapSpecies();
        Perf.mark(Perf.Part.SCAN);
        sinceRefresh += Math.max(dt, 1f / 60f);
        sinceFull += Math.max(dt, 1f / 60f);
        // a full recompute (load, teleport) at most every REFRESH_S while chunks keep streaming in, as before D36
        if (sim.pendingObstacles() > 0 && (sinceFull >= REFRESH_S || !sim.pendingIsLarge())) refresh();
        if (windDirty && sim.pendingObstacles() == 0 && sinceRefresh >= REFRESH_S) postWind();
        Perf.mark(Perf.Part.REFRESH);

        environment();
        groundWetness();
        applyRotSpeed();
        Perf.mark(Perf.Part.SEASON);
        cacheStep(Math.max(dt, 1f / 60f)); // after environment(): warm start and saves need the season
        Perf.mark(Perf.Part.CACHE);
        worker.setBackground(windX, windY);
        WindSnapshot s = worker.exchange.acquire();
        if (s != null) snapshot = s;
        free[0] = windX;
        free[1] = windY;
        sim.setWind(windWithWakes(snapshot != null ? snapshot : freeStream));
        sim.setWetness(ground.value());
        sim.setAmbientWind(windSpeed);
        Perf.mark(Perf.Part.WIND);
        if (dt > 0f) {
            emit(dt);
            Perf.mark(Perf.Part.EMIT);
            sim.update(dt);
            Perf.mark(Perf.Part.STEP);
        }
        ageLeaves();
        Perf.mark(Perf.Part.AGE);
        Perf.end();
        return true;
    }

    /** {@code wind} plus the wakes of the vehicles moving in the window; {@code wind} itself when there are none. */
    private WindSampler windWithWakes(WindSampler wind) {
        wakes = 0;
        var vehicles = wakeOn ? cell.getVehicles() : null;
        if (vehicles == null) return wind;
        wake.begin(wind);
        float x0 = sim.originX(), y0 = sim.originY(), side = CHUNKS * CHUNK;
        for (BaseVehicle v : vehicles) {
            if (!moving(v)) continue;
            VehiclePoly p = v.getPoly();
            if (p == null || p.z > 0.5f) continue;
            float x = 0.25f * (p.x1 + p.x2 + p.x3 + p.x4), y = 0.25f * (p.y1 + p.y2 + p.y3 + p.y4);
            if (x < x0 || y < y0 || x > x0 + side || y > y0 + side) continue;
            float a = 0.5f * (float) Math.hypot(p.x2 - p.x1, p.y2 - p.y1), b = 0.5f * (float) Math.hypot(p.x3 - p.x2, p.y3 - p.y2);
            // physics axes: x = world x, z = world y (VehiclePhysicsPacket.java:166, RECON §4)
            wake.add(x, y, v.jniLinearVelocity.x, v.jniLinearVelocity.z, Math.max(a, b), Math.min(a, b));
        }
        wakes = wake.count();
        return wakes == 0 ? wind : wake;
    }

    /** Sandbox RotSpeed into the leaf parameters (aging, catch-up and the warm-start model all read them). */
    private void applyRotSpeed() {
        float k = rotSpeed;
        sim.params.rotHalfLifeDays = k <= 0f ? 10000f : Math.min(10000f, ROT_HALF_LIFE_DAYS / k);
        sim.params.browningDays = k <= 0f ? 10000f : Math.min(10000f, BROWNING_DAYS / k);
    }

    /** Rot and browning by game time (plan §3.7, DECISIONS D30); a jump back in time (another save) restarts the clock. */
    private void groundWetness() {
        double h = GameTime.getInstance().getWorldAgeHours();
        if (Double.isNaN(wetAt)) {
            ground.reset(IsoPuddles.getInstance().getWetGroundFinalValue());
            wetFromCache = true;
        } else {
            ground.advance(h - wetAt, rain);
        }
        wetAt = h;
    }

    private void ageLeaves() {
        double h = GameTime.getInstance().getWorldAgeHours();
        float extra = extraAgeHours;
        if (extra > 0f) {
            extraAgeHours = 0f;
            sim.age(extra);
        }
        // one chunk a frame: the whole window at once took 20 ms every quarter of a game hour (D45)
        ageSlot(ageCursor, h);
        ageCursor = (ageCursor + 1) % SLOTS;
    }

    /** Brings the leaves of slot {@code s} up to game time {@code h} once {@link #AGE_STEP_H} has passed for it. */
    private void ageSlot(int s, double h) {
        // a slot not READY holds no leaves from the past yet: apply() catches up what it reads
        if (state[s] != READY || Double.isNaN(agedAt[s]) || h < agedAt[s]) {
            agedAt[s] = h;
            return;
        }
        double d = h - agedAt[s];
        if (d < AGE_STEP_H) return;
        agedAt[s] = h;
        int tx = s % CHUNKS * CHUNK, ty = s / CHUNKS * CHUNK; // deposit tiles are 1 m
        sim.ageTiles(tx, ty, tx + CHUNK, ty + CHUNK, (float) Math.min(d, 24.0 * 365));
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

    /** Highest floor step a raked pile spreads over, metres: curbs (0.15 m) yes, raised lawns and roof edges no. */
    static final float PILE_STEP = 0.2f;
    /** Reach of a pile's shape search, subcells (3 m): a pile of ~40 000 leaves on open ground. */
    static final int PILE_RADIUS = 24;
    private final PileShaper pile = new PileShaper(PILE_RADIUS, 0x1eaf);
    /** Last stroke, for stats: leaves moved, pile apex (m) and subcells covered. */
    long lastRakeLeaves;
    float lastRakeApex;
    int lastRakeCells;

    /**
     * Rake stroke (Stage 8, D34): the leaves lying on world tiles {@code [x0, x1] × [y0, y1]} on floor plane {@code z}
     * become one pile on tile {@code (dx, dy)} of the same plane, shaped by {@link PileShaper}: a cone in the open,
     * leaning on walls and into corners, draped over curbs. Tiles outside the window are left alone. Returns how many
     * leaves moved; 0 when the destination has no floor of plane {@code z} (then nothing is taken).
     */
    long rake(int x0, int y0, int x1, int y1, int z, int dx, int dy) {
        var d = sim.deposit;
        int centre = pileCentre(dx, dy, z);
        if (centre < 0) return 0;
        int ci = centre % d.width, cj = centre / d.width;
        int i0 = Math.round((Math.min(x0, x1) - sim.originX()) / CELL), j0 = Math.round((Math.min(y0, y1) - sim.originY()) / CELL);
        int i1 = Math.round((Math.max(x0, x1) + 1 - sim.originX()) / CELL) - 1, j1 = Math.round((Math.max(y0, y1) + 1 - sim.originY()) / CELL) - 1;
        float plane = d.base(ci, cj);
        var p = sim.params;
        pile.take(d, i0, j0, i1, j1, plane, PILE_STEP);
        long n = pile.place(d, ci, cj, (float) Math.tan(Math.toRadians(p.pileSlopeDeg)), p.pileBulk, PILE_STEP);
        lastRakeLeaves = n;
        lastRakeApex = pile.lastApex;
        lastRakeCells = pile.lastCells;
        return n;
    }

    /**
     * Where a pile on world tile {@code (x, y)} of plane {@code z} is centred, as {@code i + j·width}; −1 when the tile
     * is outside the window or has no floor of that plane. Leaves raked onto a tile by a wall, a fence or into a corner
     * go up against it (D34): the centre moves from the tile's middle towards the blocked subcells in and just around
     * the tile (their mean direction), as far as the floor of the plane goes. In the open it stays in the middle; on a
     * tree trunk or post in the middle it is the nearest floor subcell (seen in game 2026-12-16 under a dogwood).
     */
    int pileCentre(int x, int y, int z) {
        var d = sim.deposit;
        int ti = Math.round((x - sim.originX()) / CELL), tj = Math.round((y - sim.originY()) / CELL);
        if (!d.inside(ti, tj) || !d.inside(ti + SUB - 1, tj + SUB - 1)) return -1;
        // mean direction from the tile's middle to blocked subcells (wall, fence, other plane) within 2 of the tile
        float mid = 0.5f * (SUB - 1), vx = 0f, vy = 0f;
        for (int j = tj - 2; j < tj + SUB + 2; j++)
            for (int i = ti - 2; i < ti + SUB + 2; i++) {
                if (d.inside(i, j) && d.hasFloor(i, j) && Carpets.levelOf(d.base(i, j)) == z) continue;
                float ox = i - ti - mid, oy = j - tj - mid, r2 = ox * ox + oy * oy;
                vx += ox / r2;
                vy += oy / r2;
            }
        float len = (float) Math.sqrt(vx * vx + vy * vy);
        if (len > 0.05f) {
            // walk from the middle towards them; the last floor subcell of the plane before the edge or a block
            float ux = vx / len, uy = vy / len;
            int at = -1;
            for (float t = 0f; t <= SUB; t += 0.5f) {
                int i = ti + Math.round(mid + ux * t), j = tj + Math.round(mid + uy * t);
                if (i < ti || j < tj || i >= ti + SUB || j >= tj + SUB) break;
                if (!d.hasFloor(i, j) || Carpets.levelOf(d.base(i, j)) != z) {
                    if (at >= 0) break;
                    continue; // still inside a trunk in the middle
                }
                at = i + j * d.width;
            }
            if (at >= 0) return at;
        }
        int best = Integer.MAX_VALUE, at = -1;
        for (int j = tj; j < tj + SUB; j++)
            for (int i = ti; i < ti + SUB; i++) {
                if (!d.hasFloor(i, j) || Carpets.levelOf(d.base(i, j)) != z) continue;
                int di = 2 * (i - ti) - (SUB - 1), dj = 2 * (j - tj) - (SUB - 1), dd = di * di + dj * dj;
                if (dd < best) {
                    best = dd;
                    at = i + j * d.width;
                }
            }
        return at;
    }

    // ---------------------------------------------------------------- sacks (D35)

    /** Subcell rectangle of the 3 × 3 tiles around world tile (x, y), or null outside the window. */
    private int[] around(int x, int y) {
        var d = sim.deposit;
        int i0 = Math.round((x - 1 - sim.originX()) / CELL), j0 = Math.round((y - 1 - sim.originY()) / CELL);
        int i1 = i0 + 3 * SUB - 1, j1 = j0 + 3 * SUB - 1;
        if (!d.inside(i0, j0) || !d.inside(i1, j1)) return null;
        return new int[] {i0, j0, i1, j1};
    }

    /** Floor height of plane z under tile (x, y): the pile centre's base; NaN without such a floor. */
    private float planeAt(int x, int y, int z) {
        int c = pileCentre(x, y, z);
        return c < 0 ? Float.NaN : sim.deposit.base(c % sim.deposit.width, c / sim.deposit.width);
    }

    /** Leaves on plane z on the 3 × 3 tiles around (x, y); −1 outside the window. */
    long leavesAround(int x, int y, int z) {
        int[] r = around(x, y);
        float plane = planeAt(x, y, z);
        if (r == null || Float.isNaN(plane)) return -1;
        return PileShaper.countOn(sim.deposit, r[0], r[1], r[2], r[3], plane, PILE_STEP);
    }

    /**
     * Colours a sack filled at (x, y, z) would get, without taking anything: what {@link #takeLeaves} would take, as
     * {@code "kind:count;..."} (at most 8 kinds, most common first) and {@code "|wetness"}. Empty when there are none.
     */
    String sackColours(int x, int y, int z, int n) {
        int[] r = around(x, y);
        float plane = planeAt(x, y, z);
        if (r == null || Float.isNaN(plane)) return "";
        var d = sim.deposit;
        // take into a scratch shaper on a copy of the counts? Cheaper: take, read, put back exactly where they were.
        long[] byKind = new long[256];
        double wet = 0;
        long seen = 0;
        int[] cnt = new int[(r[2] - r[0] + 1) * (r[3] - r[1] + 1)];
        // thickest first, as takeLeaves
        int w = r[2] - r[0] + 1;
        for (int j = r[1]; j <= r[3]; j++)
            for (int i = r[0]; i <= r[2]; i++)
                if (d.hasFloor(i, j) && Math.abs(d.base(i, j) - plane) <= PILE_STEP) cnt[(i - r[0]) + (j - r[1]) * w] = d.count(i, j);
        while (seen < n) {
            int best = -1, bc = 0;
            for (int k = 0; k < cnt.length; k++) if (cnt[k] > bc) { bc = cnt[k]; best = k; }
            if (best < 0) break;
            int i = r[0] + best % w, j = r[1] + best / w;
            int m = (int) Math.min(bc, n - seen);
            byKind[d.colour(i, j) & 255] += m;
            wet += (double) d.wetness(i, j) * m;
            seen += m;
            cnt[best] = 0;
        }
        if (seen == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int t = 0; t < 8; t++) {
            int bk = -1;
            for (int k = 0; k < 256; k++) if (byKind[k] > 0 && (bk < 0 || byKind[k] > byKind[bk])) bk = k;
            if (bk < 0) break;
            if (sb.length() > 0) sb.append(';');
            sb.append(bk).append(':').append(byKind[bk]);
            byKind[bk] = 0;
        }
        sb.append('|').append(Math.round(wet / seen * 100) / 100f);
        return sb.toString();
    }

    /** Takes up to n leaves of plane z from the 3 × 3 tiles around (x, y), thickest first (into a sack). */
    long takeLeaves(int x, int y, int z, int n) {
        int[] r = around(x, y);
        float plane = planeAt(x, y, z);
        if (r == null || Float.isNaN(plane) || n <= 0) return 0;
        pile.discard();
        long got = pile.takeUpTo(sim.deposit, r[0], r[1], r[2], r[3], plane, PILE_STEP, n);
        pile.discard();
        return got;
    }

    /**
     * Lays the leaves of a sack as a pile on tile (x, y) of plane z: {@code colours} as {@link #sackColours} wrote
     * them, scaled to {@code n} leaves. Returns how many were laid (0 when the tile has no floor of that plane).
     */
    long dropLeaves(int x, int y, int z, int n, String colours) {
        int centre = pileCentre(x, y, z);
        if (centre < 0 || n <= 0) return 0;
        var d = sim.deposit;
        pile.discard();
        float wet = 0f;
        long total = 0;
        long[] parts = new long[256];
        if (colours != null && !colours.isEmpty()) {
            String[] halves = colours.split("\\|", 2);
            if (halves.length > 1) try { wet = Float.parseFloat(halves[1]); } catch (NumberFormatException ignored) {}
            for (String kv : halves[0].split(";")) {
                String[] p = kv.split(":");
                if (p.length != 2) continue;
                try {
                    int k = Integer.parseInt(p[0].trim()) & 255;
                    long c = Long.parseLong(p[1].trim());
                    if (c > 0) { parts[k] += c; total += c; }
                } catch (NumberFormatException ignored) {}
            }
        }
        if (total == 0) { parts[BROWN_KIND] = 1; total = 1; } // no colours recorded: dry brown
        long laid = 0;
        int last = -1;
        for (int k = 0; k < 256; k++) {
            if (parts[k] == 0) continue;
            long m = parts[k] * n / total;
            pile.hold(k, m, wet);
            laid += m;
            last = k;
        }
        if (laid < n) pile.hold(last, n - laid, wet);
        var p = sim.params;
        long put = pile.place(d, centre % d.width, centre / d.width, (float) Math.tan(Math.toRadians(p.pileSlopeDeg)), p.pileBulk, PILE_STEP);
        pile.discard(); // nothing may stay held: a full grid around would keep leaves in the shaper forever
        lastRakeLeaves = put;
        lastRakeApex = pile.lastApex;
        lastRakeCells = pile.lastCells;
        return put;
    }

    /** Colour byte of a dry brown leaf: the last atlas stage. */
    static final int BROWN_KIND = 255;

    /** Radius of the cone {@code n} leaves make on open ground, metres (cursor preview). */
    float pileRadius(long n) {
        var p = sim.params;
        double vol = n * sim.deposit.layer * p.pileBulk * CELL * CELL;
        return (float) Math.cbrt(3.0 * vol / (Math.PI * Math.tan(Math.toRadians(p.pileSlopeDeg))));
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
        Perf.mark(Perf.Part.SAVE);
        sim.scroll(dcx * CHUNK * SUB, dcy * CHUNK * SUB);
        originCX = wantX;
        originCY = wantY;
        remapSlots(dcx, dcy); // sim.scroll marked the seams
        windDirty = true;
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
        speciesDirty = true;
        Arrays.fill(treeOwed, 0f);
        Arrays.fill(state, UNKNOWN);
        Arrays.fill(agedAt, Double.NaN);
        Arrays.fill(loadedData, null);
        Arrays.fill(baseReady, false);
        snapshot = null;
        sim.markObstacles(0, 0, SIZE, SIZE);
        windDirty = true;
        FallingLeaves.debug("region placed at chunk " + cx + "," + cy);
    }

    private void remapSlots(int dcx, int dcy) {
        speciesDirty = true;
        System.arraycopy(treeSpecies, 0, tmpSpecies, 0, treeSpecies.length);
        System.arraycopy(scanned, 0, tmpScanned, 0, SLOTS);
        System.arraycopy(slotHash, 0, tmpHash, 0, SLOTS);
        System.arraycopy(treeCount, 0, tmpCount, 0, SLOTS);
        System.arraycopy(treeX, 0, tmpX, 0, treeX.length);
        System.arraycopy(treeY, 0, tmpY, 0, treeY.length);
        System.arraycopy(treeOwed, 0, tmpOwed, 0, treeOwed.length);
        System.arraycopy(treeMagic, 0, tmpMagic, 0, treeMagic.length);
        System.arraycopy(treeSize, 0, tmpSize, 0, treeSize.length);
        System.arraycopy(state, 0, tmpState, 0, SLOTS);
        System.arraycopy(loadedData, 0, tmpData, 0, SLOTS);
        System.arraycopy(savedStamp, 0, tmpStamp, 0, SLOTS);
        System.arraycopy(savedAgo, 0, tmpAgo, 0, SLOTS);
        System.arraycopy(waited, 0, tmpWaited, 0, SLOTS);
        System.arraycopy(agedAt, 0, tmpAged, 0, SLOTS);
        Arrays.fill(baseReady, false); // the deposit floor follows at the next refresh
        for (int sy = 0; sy < CHUNKS; sy++)
            for (int sx = 0; sx < CHUNKS; sx++) {
                int s = sx + sy * CHUNKS, ox = sx + dcx, oy = sy + dcy;
                if (ox < 0 || oy < 0 || ox >= CHUNKS || oy >= CHUNKS) {
                    scanned[s] = false;
                    slotHash[s] = 0;
                    treeCount[s] = 0;
                    Arrays.fill(treeOwed, s * MAX_TREES, (s + 1) * MAX_TREES, 0f);
                    state[s] = UNKNOWN;
                    loadedData[s] = null;
                    savedStamp[s] = 0;
                    savedAgo[s] = 0f;
                    waited[s] = 0f;
                    agedAt[s] = Double.NaN;
                    continue;
                }
                int o = ox + oy * CHUNKS;
                state[s] = tmpState[o];
                loadedData[s] = tmpData[o];
                savedStamp[s] = tmpStamp[o];
                savedAgo[s] = tmpAgo[o];
                waited[s] = tmpWaited[o];
                agedAt[s] = tmpAged[o];
                scanned[s] = tmpScanned[o];
                slotHash[s] = tmpHash[o];
                treeCount[s] = tmpCount[o];
                System.arraycopy(tmpX, o * MAX_TREES, treeX, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpY, o * MAX_TREES, treeY, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpOwed, o * MAX_TREES, treeOwed, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpMagic, o * MAX_TREES, treeMagic, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpSize, o * MAX_TREES, treeSize, s * MAX_TREES, MAX_TREES);
                System.arraycopy(tmpSpecies, o * MAX_TREES, treeSpecies, s * MAX_TREES, MAX_TREES);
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
                    int t = base + trees;
                    if (trees >= treeCount[s] || treeX[t] != wx0 + x + 0.5f || treeY[t] != wy0 + y + 0.5f
                            || treeSpecies[t] != WorldScan.treeSpecies || treeSize[t] != WorldScan.treeSize) speciesDirty = true;
                    treeSpecies[t] = (byte) WorldScan.treeSpecies;
                    treeX[base + trees] = wx0 + x + 0.5f;
                    treeY[base + trees] = wy0 + y + 0.5f;
                    treeMagic[base + trees] = WorldScan.treeMagic;
                    treeSize[base + trees] = (byte) WorldScan.treeSize;
                    trees++;
                }
            }
        hash = 31 * hash + vehicleHash(wx0, wy0);
        if (treeCount[s] != trees) speciesDirty = true;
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
        sim.markObstacles(i0, j0, i0 + CHUNK * SUB, j0 + CHUNK * SUB);
        windDirty = true;
    }

    /** Which species the leaves on the ground are, from the trees of the window (D47). */
    private void mapSpecies() {
        speciesDirty = false;
        speciesMap.begin(originCX * CHUNK, originCY * CHUNK);
        for (int s = 0; s < SLOTS; s++)
            for (int t = s * MAX_TREES, e = t + treeCount[s]; t < e; t++)
                speciesMap.tree(treeX[t], treeY[t], treeSize[t], treeSpecies[t]);
        speciesMap.end();
    }

    private void clearSlot(int i0, int j0) {
        for (int j = j0; j < j0 + CHUNK * SUB; j++)
            for (int i = i0; i < i0 + CHUNK * SUB; i++) grid.set(i, j, 0f, 1f, ObstacleGrid.SURFACE_GROUND);
        sim.markObstacles(i0, j0, i0 + CHUNK * SUB, j0 + CHUNK * SUB);
        windDirty = true;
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
     * Moving vehicles are left out of the obstacle map: the scan passes a chunk about once a second, so they would
     * leave ghosts behind (DECISIONS D25, D39). They drag air instead ({@link #windWithWakes}).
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

    /** Floors, distances and shelter around what changed, within the frame budget (D36). */
    private void refresh() {
        if (sim.pendingIsLarge()) sinceFull = 0f;
        long t0 = System.nanoTime();
        refreshedCells += sim.refreshObstacles(REFRESH_BUDGET_NS);
        float ms = (System.nanoTime() - t0) / 1e6f;
        lastRefreshMs = ms;
        if (ms > maxRefreshMs) maxRefreshMs = ms;
        refreshes++;
        if (sim.pendingObstacles() == 0)
            for (int s = 0; s < SLOTS; s++) baseReady[s] = scanned[s];
    }

    private void postWind() {
        worker.postObstacles(grid, sim.originX(), sim.originY());
        windDirty = false;
        sinceRefresh = 0f;
        windPosts++;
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
        if (job.active || applyAt >= 0) {
            long t0 = System.nanoTime();
            if (!job.active) apply(applyAt);
            if (job.active) layTrees(t0 + (slotsReady < SLOTS / 2 ? APPLY_BUDGET_FILL_NS : APPLY_BUDGET_NS));
            lastApplyMs = (System.nanoTime() - t0) / 1e6f;
            maxApplyMs = Math.max(maxApplyMs, lastApplyMs);
        }
        slotsReady = ready;
        // one slot a frame round-robin: write what changed, at most every SAVE_EVERY_S
        int s = saveCursor;
        saveCursor = (saveCursor + 1) % SLOTS;
        if (state[s] == READY && savedAgo[s] >= SAVE_EVERY_S && slotStamp(s) != savedStamp[s]) saveSlot(s);
    }

    /** The chunk's floor is in the deposit grid, and so are its neighbours' trees and floors (or waited long enough). */
    private boolean canApply(int s) {
        if (!baseReady[s] || sim.pendingObstacles() > 0) return false;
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

    /**
     * Puts the read file of slot {@code s} into the deposit and marks it READY; a warm start or a catch-up goes to
     * {@link #job} first, whose end marks it.
     */
    private void apply(int s) {
        byte[] data = loadedData[s];
        loadedData[s] = null;
        ready(s);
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
            startJob(s, 1f, 0f, 0f, 0, days, half, 0);
            chunksWarm++;
            return;
        }
        sim.deposit.addBlock(i0, j0, n, n, b.counts, b.wets, b.colours);
        long loaded = b.total();
        if (wetFromCache && loaded > 0) {
            // the game may not remember how wet the ground was; the saved leaves do
            wetFromCache = false;
            double sum = 0;
            for (int k = 0; k < b.counts.length; k++) sum += (double) b.counts[k] * (b.wets[k] & 0xff);
            ground.reset((float) (sum / 255.0 / loaded));
            ground.advance(now - b.savedHours, rain);
        }
        chunksLoaded++;
        leavesLoaded += loaded;
        double away = now - b.savedHours;
        if (away >= CATCH_UP_MIN_H) {
            float h = (float) Math.min(away, 24.0 * 365);
            int tx0 = i0 / SUB, ty0 = j0 / SUB; // deposit tiles are 1 m = SUB subcells
            sim.ageTiles(tx0, ty0, tx0 + CHUNK, ty0 + CHUNK, h);
            float decay = (float) Math.pow(0.5, h / (half * 24.0));
            startJob(s, 1f, decay, b.progress, b.season, days, half, (int) (b.savedHours * 4));
            chunksCaughtUp++;
            FallingLeaves.debug("chunk " + (originCX + sx) + "," + (originCY + sy) + " loaded " + loaded + ", away " + h + " h");
        }
    }

    private void ready(int s) {
        state[s] = READY;
        savedAgo[s] = SAVE_EVERY_S; // written at its next turn
        savedStamp[s] = 0;
        agedAt[s] = GameTime.getInstance().getWorldAgeHours();
    }

    /** Lays trees of {@link #job} until {@code deadline} (at least one); drops the job if its chunk is gone. */
    private void layTrees(long deadline) {
        int sx = job.cx - originCX, sy = job.cy - originCY, s = sx + sy * CHUNKS, n = CHUNK * SUB;
        if (sx < 0 || sy < 0 || sx >= CHUNKS || sy >= CHUNKS || state[s] != APPLYING) {
            job.active = false;
            return;
        }
        while (job.next < job.trees) {
            int k = job.next++;
            warm.crown = job.crown[k];
            job.laid += warm.layTree(sim.deposit, sim.shelter, sx * n, sy * n, n, n, (job.x[k] - sim.originX()) / CELL,
                    (job.y[k] - sim.originY()) / CELL, job.count[k], job.lo[k], job.hi[k], job.wet, job.seed[k]);
            if (System.nanoTime() >= deadline) break;
        }
        if (job.next < job.trees) return;
        job.active = false;
        leavesWarm += job.laid;
        ready(s);
        FallingLeaves.debug("chunk " + job.cx + "," + job.cy + ": +" + job.laid + " leaves from " + job.trees + " trees");
    }

    /**
     * Collects into {@link #job} for slot {@code s} the leaves the trees of it and its neighbours dropped: per tree
     * {@code K·(lying(now) − decay·lying(then))} (then = the save; decay 0 for a warm start).
     */
    private void startJob(int s, float scale, float decay, float thenProgress, int thenSeason, float days, float half, int salt) {
        int sx = s % CHUNKS, sy = s / CHUNKS;
        state[s] = APPLYING;
        job.begin(originCX + sx, originCY + sy, ground.value());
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
                    int wx = (int) Math.floor(treeX[t]), wy = (int) Math.floor(treeY[t]);
                    int seed = (wx * 73856093) ^ (wy * 19349663) ^ (salt * 83492791);
                    job.add(treeX[t], treeY[t], (0.8f + 0.3f * size) * SUB, count, lo, hi, seed);
                }
            }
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
        ageSlot(s, GameTime.getInstance().getWorldAgeHours()); // the file says its leaves are as old as now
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

    /**
     * Live leaf fall (D46). How many leaves reach the ground follows the season model in game time, the same as the warm
     * start: each tree's account {@link #treeOwed} grows by what it sheds. The leaves in the air are for the eye: trees
     * near the player drop them at a pleasant rate in real time, far more than the season has. What the account is
     * short of (unseen trees, fast-forward) is laid directly; every leaf shown beyond it is taken back out of the layer.
     */
    private void emit(float dt) {
        int active = 0;
        float total = 0f;
        float dens = density * serverDensity;
        double now = GameTime.getInstance().getWorldAgeHours();
        float hours = Double.isNaN(emitAt) ? 0f : (float) Math.max(0.0, Math.min(MAX_OWED_H, now - emitAt));
        emitAt = now;
        if (season == LeafFall.AUTUMN && dens > 0f) {
            float windBoost = 1f + 0.15f * windSpeed;
            float seasonDays = seasonDays();
            lod();
            int cap = lodCap, lays = MAX_LAYS;
            float px = playerX, py = playerY, r2 = lodRadius * lodRadius;
            for (int s = 0; s < SLOTS; s++) {
                int n = treeCount[s];
                for (int k = 0; k < n; k++) {
                    int t = s * MAX_TREES + k;
                    float ph = LeafFall.phase(progress, treeMagic[t]);
                    float in = LeafFall.intensity(ph);
                    if (in <= 0f) continue;
                    active++;
                    int size = treeSize[t];
                    float scale = (0.5f + 0.125f * size) * dens;
                    float due = warmPerTree * scale * LeafFall.perDay(in, seasonDays) * hours / 24f;
                    leavesDue += due;
                    float owed = treeOwed[t] + due;
                    float dx = treeX[t] - px, dy = treeY[t] - py;
                    if (dx * dx + dy * dy <= r2) {
                        float rate = BASE_RATE * in * scale * windBoost;
                        total += rate;
                        treeAcc[t] += rate * dt;
                        while (treeAcc[t] >= 1f) {
                            treeAcc[t] -= 1f;
                            if (sim.leaves.count() >= cap) continue;
                            emitLeaf(treeX[t], treeY[t], size, treeSpecies[t], ph, false);
                            owed -= 1f;
                        }
                    }
                    for (; owed >= 1f && lays > 0; lays--, owed -= 1f) emitLeaf(treeX[t], treeY[t], size, treeSpecies[t], ph, true);
                    for (int tries = 0; owed <= -1f && tries < 4; tries++)
                        if (takeBack(treeX[t], treeY[t], size, owed < -THIN_DEBT ? 1 : 2)) owed += 1f;
                    treeOwed[t] = Math.max(owed, -MAX_DEBT);
                }
            }
        }
        treesActive = active;
        emitRate = total;
        stressEmit();
    }

    /**
     * Lua FallingLeaves_stress (benchmark, plan Stage 9): tops the leaves in the air up to {@link #stress}, released
     * 3–8 m up anywhere within 24 m of the player, at most 300 a frame, whatever the season.
     */
    private void stressEmit() {
        int want = Math.min(stress, sim.leaves.capacity);
        for (int k = 0; k < 300 && sim.leaves.count() < want; k++) {
            float a = nextFloat() * 6.2831855f, d = 24f * (float) Math.sqrt(nextFloat());
            float x = playerX + d * (float) Math.cos(a), y = playerY + d * (float) Math.sin(a);
            sim.emit(x, y, 3f + 5f * nextFloat(), 0f, 0f, 0f, (int) (nextFloat() * 255f), 0f); // in a wall: skipped
        }
    }

    /**
     * One leaf off a tree: into the air, or with {@code direct} straight onto the ground where its fall would end on
     * average — under the crown, carried downwind for the time it takes to fall ({@link #FALL_SPEED}) — LOD, D37.
     */
    private void emitLeaf(float tx, float ty, int size, int species, float phase, boolean direct) {
        float r = 0.8f + 0.3f * size;
        float a = nextFloat() * 6.2831855f, d = r * (float) Math.sqrt(nextFloat());
        float h = 2f + 0.7f * size;
        float z = h * (0.55f + 0.45f * nextFloat());
        int kind = LeafFall.colour(phase, nextFloat());
        float x = tx + d * (float) Math.cos(a), y = ty + d * (float) Math.sin(a), wet = ground.value();
        if (!direct) {
            sim.emit(x, y, z, 0f, 0f, 0f, kind, wet, species);
            return;
        }
        float fall = z / FALL_SPEED;
        if (sim.lay(x + windX * fall, y + windY * fall, kind, wet)) laidDirect++;
    }

    /**
     * Takes one leaf back out of the layer somewhere between the tree and where its leaves land downwind (D46). A spot
     * outside the window counts as done: a leaf landing there has left as well.
     */
    private boolean takeBack(float tx, float ty, int size, int min) {
        float a = nextFloat() * 6.2831855f, d = (0.8f + 0.3f * size) * (float) Math.sqrt(nextFloat());
        float fall = nextFloat() * (2f + 0.7f * size) / FALL_SPEED;
        float x = tx + d * (float) Math.cos(a) + windX * fall, y = ty + d * (float) Math.sin(a) + windY * fall;
        float x0 = sim.originX(), y0 = sim.originY(), side = CHUNKS * CHUNK;
        if (x < x0 || y < y0 || x >= x0 + side || y >= y0 + side) return true;
        return sim.takeBack(x, y, min, HEAP_LEAVES);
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
