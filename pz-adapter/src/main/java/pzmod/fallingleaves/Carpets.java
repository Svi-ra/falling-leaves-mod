package pzmod.fallingleaves;

import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.leaf.SpeciesMap;

/**
 * Baked layer of lying leaves (plan §3.9, DECISIONS D29). Pure bookkeeping, no game classes, unit-tested; the game side
 * (camera, light, GL) is {@link LeafRender} and {@link LeafDrawer}.
 * <p>
 * <b>Layout.</b> The deposit grid is read in blocks of {@value #BLOCK_M} m. Leaf {@code k} of a block always lies at
 * the same place, turn, shape and height ({@link #leaf}, hashed from the world block and {@code k}); a block shows
 * its leaves {@code 0 .. min(n, KB)}. Adding leaves only appends, so what is drawn for {@code n} leaves is what was
 * drawn for fewer plus the new ones on top.
 * <p>
 * <b>Tiles.</b> The world is cut into {@value #TILE_M} m tiles per floor plane ({@link #levelOf}: the ground and the
 * flat roofs of levels 1–2). A tile's leaves are baked top-down into a slot of the {@link CarpetAtlas}: texture axes
 * are world x and y, so the tile is drawn as one flat quad per square with the square's own vertex light. A leaf
 * above the plane by {@code dz} is baked shifted by {@code −SHIFT·dz} in x and y, which projects it to the same
 * screen point. Leaves of the blocks just around the tile that reach into it are baked too ({@link #M_LO},
 * {@link #M_HI}), so neighbouring tiles join without a seam.
 * <p>
 * <b>Live layer.</b> Each tile keeps the counts it baked ({@code snap}) for its blocks and the margin. Leaf {@code k}
 * of block B is drawn as a separate quad while some tile that shows B has not baked it yet:
 * {@code k ≥ min(snap of every tile covering B)} (0 for a tile without a bake). Leaves blown away leave a ghost in the
 * bake ({@link Entry#deficit}) until the tile is baked again.
 */
final class Carpets {
    static final float TILE_M = 4f;
    static final float BLOCK_M = 0.25f;
    /** Blocks per tile side. */
    static final int BLOCKS = 16;
    /** Margin blocks baked into a tile: −x/−y side (half a leaf), +x/+y side (half a leaf plus the height shift). */
    static final int M_LO = 1, M_HI = 3;
    static final int SPAN = BLOCKS + M_LO + M_HI;
    /** Most leaves shown per block: 6 leaves of ~0.25 m cover a 0.25 m block several times over. */
    static final int KB = 6;
    /** Mod option (D49): leaves drawn per lying leaf, below {@link #KB}; only the picture. Changing it needs a rebake. */
    static volatile float density = 1f;
    static final float DENSITY_MIN = 0.1f, DENSITY_MAX = 3f;
    /** Blocks of this many leaves start to look solid whatever the density, from HEAP_FULL on they are (raked piles). */
    static final int HEAP_FROM = 60, HEAP_FULL = 120;
    /** Floor planes: ground, roofs of level 1 and 2. */
    static final int PLANES = 3;
    /** Pseudo-plane of the floors on no plane (cars, slopes, low walls): never baked, always drawn live. */
    static final int LOOSE = PLANES;
    static final int LEVELS = PLANES + 1;
    /** Tiles per side of the table: the region is 64 m = 16 tiles, so one world tile per table cell at a time. */
    static final int TABLE = 16;
    /** Screen-equivalent shift of a point raised by 1 m: (x + y)·32 = z/LEVEL_M·192 → 3/LEVEL_M per axis. */
    static final float SHIFT = 3f / LeafQuad.LEVEL_M;
    /** Deposit tiles (1 m) under a span, per side, at most. */
    static final int GRID_N = (SPAN * 2 + 2 * DepositGrid.TILE - 2) / DepositGrid.TILE + 1;
    static final float FINE_PPM = CarpetAtlas.PAGE / TILE_M, COARSE_PPM = FINE_PPM / 2;
    /** Floors this far from a plane still belong to it (curbs, a thick pile). */
    static final float PLANE_TOLERANCE = 0.45f;

    /** cos/sin of the in-plane turn of a leaf, by an 8-bit hash. */
    static final float[] TURN_COS = new float[256], TURN_SIN = new float[256];

    static {
        for (int v = 0; v < 256; v++) {
            double psi = ((v * 37) & 255) * (Math.PI * 2 / 256);
            TURN_COS[v] = (float) Math.cos(psi);
            TURN_SIN[v] = (float) Math.sin(psi);
        }
    }

    /**
     * Plane of a floor height: 0 ground, 1–2 flat roofs, {@link #LOOSE} any other floor, −1 no floor. The simulation
     * makes a building {@link TileObstacles#ROOF_LIFT} taller than its levels (WorldScan), so a roof floor sits at
     * {@code L·LEVEL_M + ROOF_LIFT}; on screen the flat roof is the floor of level L.
     */
    static int levelOf(float base) {
        if (base == DepositGrid.NO_FLOOR) return -1;
        if (Math.abs(base) <= PLANE_TOLERANCE) return 0;
        for (int l = 1; l < PLANES; l++)
            if (Math.abs(base - l * LeafQuad.LEVEL_M - TileObstacles.ROOF_LIFT) <= PLANE_TOLERANCE
                    || Math.abs(base - l * LeafQuad.LEVEL_M) <= PLANE_TOLERANCE) return l;
        return LOOSE;
    }

    /** Height leaves are drawn on for a floor of {@code base} on {@code level}: roofs on their level's floor. */
    static float visualBase(float base, int level) {
        return level >= 1 && level < PLANES ? planeZ(level) : base;
    }

    static float planeZ(int level) {
        return level * LeafQuad.LEVEL_M;
    }

    /** One lying leaf, as {@link #leaf} lays it out. */
    static final class Leaf {
        float x, y, z, cos, sin, half;
        int kind, variant, species;
    }

    /**
     * Leaf {@code k} of world block {@code (gbx, gby)} on floor {@code base} with block colour {@code colour}: world
     * position, height {@code base + (k + 1)·layer/4} (a block is four subcells), turn, half size, atlas kind, shape and
     * species (from the trees around, {@code sp}; D47).
     */
    static void leaf(int gbx, int gby, int k, float base, int colour, float layer, float size, SpeciesMap sp, Leaf o) {
        int h = hash(gbx, gby, k);
        o.x = (gbx + ((h & 255) + 0.5f) / 256f) * BLOCK_M;
        o.y = (gby + (((h >>> 8) & 255) + 0.5f) / 256f) * BLOCK_M;
        o.z = base + (k + 1) * layer * 0.25f;
        int v = (h >>> 16) & 255, pv = (h >>> 24) & 255;
        o.variant = v;
        o.cos = TURN_COS[pv];
        o.sin = TURN_SIN[pv];
        o.half = 0.5f * size * (0.8f + 0.4f * ((v * 97) & 255) / 255f);
        int h2 = hash(gby, gbx, k + 0x55);
        o.kind = Math.max(0, Math.min(255, colour + ((h2 & 31) - 16)));
        o.species = sp == null ? 0 : sp.at(o.x, o.y, h2 >>> 8);
    }

    /** A tile of one plane: its slot, its bake, and the deposit as last scanned. */
    static final class Entry {
        int wtx = Integer.MIN_VALUE, wty = Integer.MIN_VALUE, level;
        int slot = -1;
        boolean fine;
        /** The slot holds this tile's bake. */
        boolean baked;
        /** Leaves per block shown at the bake, margin included. */
        final byte[] snap = new byte[SPAN * SPAN];
        /** The deposit at the last scan: leaves shown per block (≤ KB), colour, floor. */
        final byte[] cur = new byte[SPAN * SPAN];
        final byte[] colour = new byte[SPAN * SPAN];
        final float[] base = new float[SPAN * SPAN];
        /** Other levels with leaves in the block (bits). */
        final byte[] otherBits = new byte[SPAN * SPAN];
        /** Deposit stamps of the 1 m tiles under the span at the last scan. */
        final int[] gridStamp = new int[GRID_N * GRID_N];
        /** Grows with every scan that found a change. */
        int scanStamp;
        int scanX0 = Integer.MIN_VALUE, scanY0;
        /** Leaves shown at the last scan (≤ KB per block), margin included / own blocks only. */
        int shown, own;
        /** Blocks with fewer leaves than the bake shows. */
        boolean deficit;
        /** Other levels with leaves under this tile (bits), found by the ground-level scan. */
        int others;
        /** Leaves shown now and not in the bake (margin included). */
        int fresh;
        /** Squares of the tile (bit x + 4y) that the bake touches. */
        int mask;
        long seenFrame = Long.MIN_VALUE;
        float bakedAt;
        /**
         * The pile mesh found no thick subcell at {@link #scanStamp} {@code == meshNoneAt} (D38): skipped until the
         * deposit under the tile or its margin changes (the scan bumps the stamp, also when the region scrolled).
         */
        int meshNoneAt = -1;

        boolean is(int tx, int ty, int lv) {
            return wtx == tx && wty == ty && level == lv;
        }

        /** World block of the first margin block. */
        int gbx0() {
            return wtx * BLOCKS - M_LO;
        }

        int gby0() {
            return wty * BLOCKS - M_LO;
        }
    }

    final CarpetAtlas atlas = new CarpetAtlas();
    private final Entry[] table = new Entry[TABLE * TABLE * LEVELS];
    /** Grows on every bake and eviction. */
    int epoch;
    /** The frame being filled: tiles seen in it have {@code seenFrame == frame}. */
    long frame;

    Carpets() {
        for (int i = 0; i < table.length; i++) table[i] = new Entry();
    }

    /** The entry of world tile {@code (tx, ty)} on {@code level}; a stale entry (another tile) is released first. */
    Entry entry(int tx, int ty, int level) {
        Entry e = table[(Math.floorMod(tx, TABLE) + Math.floorMod(ty, TABLE) * TABLE) * LEVELS + level];
        if (!e.is(tx, ty, level)) {
            release(e);
            e.wtx = tx;
            e.wty = ty;
            e.level = level;
        }
        return e;
    }

    /** The entry of the tile if the table holds it, else null (no side effects). */
    Entry peek(int tx, int ty, int level) {
        Entry e = table[(Math.floorMod(tx, TABLE) + Math.floorMod(ty, TABLE) * TABLE) * LEVELS + level];
        return e.is(tx, ty, level) ? e : null;
    }

    /** Frees the entry's slot and forgets it. */
    void release(Entry e) {
        if (e.slot >= 0) {
            atlas.free(e.slot);
            epoch++;
        }
        e.slot = -1;
        e.baked = false;
        e.wtx = e.wty = Integer.MIN_VALUE;
        e.scanX0 = Integer.MIN_VALUE;
        e.shown = e.own = e.fresh = 0;
        e.deficit = false;
        e.others = 0;
        e.mask = 0;
        e.seenFrame = Long.MIN_VALUE;
    }

    /** Releases the tile with a slot that was seen longest ago and not this frame (not {@code keep}); false if none. */
    boolean evictOldest(Entry keep) {
        Entry old = null;
        for (Entry e : table) {
            if (e.slot < 0 || e == keep || e.seenFrame == frame) continue;
            if (old == null || e.seenFrame < old.seenFrame) old = e;
        }
        if (old == null) return false;
        release(old);
        return true;
    }

    /** Drops every bake (new world, the atlas texture was lost). */
    void reset() {
        for (Entry e : table) release(e);
        atlas.clear();
        epoch++;
    }

    /**
     * Reads the deposit under the tile and its margin into {@link Entry#cur}, unless the stamp says nothing changed.
     * Returns true when it scanned.
     */
    static boolean scan(DepositGrid g, float ox, float oy, Entry e) {
        int per = cellsPerBlock(g);
        int cox = cellOf(ox, g), coy = cellOf(oy, g);
        int ci0 = e.gbx0() * per - cox, cj0 = e.gby0() * per - coy;
        int T = DepositGrid.TILE;
        int t0 = Math.floorDiv(ci0, T), t1 = Math.floorDiv(ci0 + SPAN * per - 1, T);
        int u0 = Math.floorDiv(cj0, T), u1 = Math.floorDiv(cj0 + SPAN * per - 1, T);
        boolean full = ci0 != e.scanX0 || cj0 != e.scanY0;
        boolean any = full;
        for (int u = u0; u <= u1; u++)
            for (int t = t0; t <= t1; t++) {
                int st = t >= 0 && u >= 0 && t < g.tilesX && u < g.tilesY ? g.tileStamp(t, u) : 0;
                int k = (t - t0) + (u - u0) * GRID_N;
                if (!full && e.gridStamp[k] == st) continue;
                e.gridStamp[k] = st;
                if (full) continue;
                any = true;
                // only the blocks over this 1 m tile of the deposit
                int bx0 = Math.max(0, Math.floorDiv(t * T - ci0, per)), bx1 = Math.min(SPAN - 1, Math.floorDiv(t * T + T - 1 - ci0, per));
                int by0 = Math.max(0, Math.floorDiv(u * T - cj0, per)), by1 = Math.min(SPAN - 1, Math.floorDiv(u * T + T - 1 - cj0, per));
                for (int by = by0; by <= by1; by++)
                    for (int bx = bx0; bx <= bx1; bx++) readBlock(g, e, bx, by, ci0, cj0, per);
            }
        if (!any) return false;
        if (full) {
            e.scanX0 = ci0;
            e.scanY0 = cj0;
            for (int by = 0; by < SPAN; by++)
                for (int bx = 0; bx < SPAN; bx++) readBlock(g, e, bx, by, ci0, cj0, per);
        }
        e.scanStamp++;
        int shown = 0, own = 0, fresh = 0, others = 0;
        boolean deficit = false;
        for (int by = 0; by < SPAN; by++)
            for (int bx = 0; bx < SPAN; bx++) {
                int idx = bx + by * SPAN;
                int show = e.cur[idx];
                others |= e.otherBits[idx];
                if (show == 0 && !e.baked) continue;
                shown += show;
                if (bx >= M_LO && bx < M_LO + BLOCKS && by >= M_LO && by < M_LO + BLOCKS) own += show;
                if (e.baked) {
                    int s = e.snap[idx];
                    if (show < s) deficit = true;
                    else fresh += show - s;
                }
            }
        e.shown = shown;
        e.own = own;
        e.others = others;
        e.deficit = deficit;
        e.fresh = e.baked ? fresh : shown;
        return true;
    }

    /**
     * Leaves drawn for the {@code n} lying in world block {@code (gbx, gby)} at density {@code d} (D49): all of them up
     * to {@link #KB} at 1. Fractions are rounded by the block's own hash, so a thin layer thins out evenly instead of
     * vanishing. Never falls when {@code n} grows (leaves are only appended), and heaps stay solid.
     */
    static int shown(int n, float d, int gbx, int gby) {
        if (n <= 0) return 0;
        if (d == 1f) return Math.min(n, KB);
        float want = d > 1f ? n * d : Math.min(n, KB) * d;
        if (n > HEAP_FROM && want < KB) want += (KB - want) * Math.min(1f, (n - HEAP_FROM) / (float) (HEAP_FULL - HEAP_FROM));
        return Math.min(KB, (int) (want + ((hash(gbx, gby, 0x3D) & 255) + 0.5f) / 256f));
    }

    /** Reads block (bx, by) of the tile's span from the deposit: leaves shown, colour and floor of the fullest cell. */
    private static void readBlock(DepositGrid g, Entry e, int bx, int by, int ci0, int cj0, int per) {
        int idx = bx + by * SPAN;
        int i0 = ci0 + bx * per, j0 = cj0 + by * per;
        int n = 0, best = 0, col = 0, others = 0;
        float b = 0f;
        for (int jj = j0; jj < j0 + per; jj++) {
            if (jj < 0 || jj >= g.height) continue;
            for (int ii = i0; ii < i0 + per; ii++) {
                if (ii < 0 || ii >= g.width) continue;
                int c = g.count(ii, jj);
                if (c == 0) continue;
                float fb = g.base(ii, jj);
                int lv = levelOf(fb);
                if (lv != e.level) {
                    if (lv >= 0) others |= 1 << lv;
                    continue;
                }
                n += c;
                if (c > best) {
                    best = c;
                    col = g.colour(ii, jj);
                    b = fb;
                }
            }
        }
        e.cur[idx] = (byte) shown(n, density, e.gbx0() + bx, e.gby0() + by);
        e.colour[idx] = (byte) col;
        e.base[idx] = visualBase(b, e.level);
        e.otherBits[idx] = (byte) others;
    }

    /**
     * First leaf of block {@code (gbx, gby)} (world) that some covering tile of {@code level} has not baked: the live
     * layer draws {@code k ≥ liveFrom}. {@code owner} is the tile holding the block (seen this frame); tiles off
     * screen are not asked.
     */
    int liveFrom(Entry owner, int gbx, int gby) {
        if (owner.level == LOOSE || !owner.baked) return 0;
        int lo = Integer.MAX_VALUE;
        int tx = Math.floorDiv(gbx, BLOCKS), ty = Math.floorDiv(gby, BLOCKS);
        int lx = gbx - tx * BLOCKS, ly = gby - ty * BLOCKS;
        int ax0 = lx < M_HI ? tx - 1 : tx, ax1 = lx >= BLOCKS - M_LO ? tx + 1 : tx;
        int ay0 = ly < M_HI ? ty - 1 : ty, ay1 = ly >= BLOCKS - M_LO ? ty + 1 : ty;
        for (int y = ay0; y <= ay1; y++)
            for (int x = ax0; x <= ax1; x++) {
                Entry e = x == owner.wtx && y == owner.wty ? owner : peek(x, y, owner.level);
                // a tile off screen does not show its part of the leaf
                if (e == null || e.seenFrame != frame) continue;
                if (!e.baked) return 0;
                int s = e.snap[(gbx - e.gbx0()) + (gby - e.gby0()) * SPAN];
                if (s < lo) lo = s;
            }
        return lo == Integer.MAX_VALUE ? 0 : lo;
    }

    /**
     * Nothing of this tile is live: it and every neighbour in view that shares blocks with it are baked with no leaf
     * added since ({@code fresh == 0}; a deficit only hides leaves, it never adds live ones).
     */
    boolean quiet(Entry e) {
        if (e.level == LOOSE || !e.baked || e.fresh != 0) return false;
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                if ((dx | dy) == 0) continue;
                Entry n = peek(e.wtx + dx, e.wty + dy, e.level);
                if (n == null || n.seenFrame != frame) continue;
                if (!n.baked || n.fresh != 0) return false;
            }
        return true;
    }

    /** Receives the quads of a bake, in atlas pixels (y-up), corners in the order of {@link LeafQuad#project}. */
    interface BakeSink {
        /** Room for {@code n} more quads. */
        boolean room(int n);

        void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int cell);
    }

    private final Leaf tmp = new Leaf();

    /**
     * Bakes the scanned tile into its slot (which the caller allocated, {@link Entry#fine} set): every shown leaf of
     * its blocks and margin that reaches into the tile, shifted onto the plane; updates the snapshot and the square
     * mask. Returns the number of quads, or −1 (nothing changed) when the sink has no room for the worst case.
     */
    int bake(Entry e, DepositGrid g, float size, SpeciesMap sp, BakeSink sink, AtlasManifest m, float now) {
        if (!sink.room(e.shown)) return -1;
        float ppm = e.fine ? FINE_PPM : COARSE_PPM;
        int px = CarpetAtlas.x(e.slot, e.fine), py = CarpetAtlas.y(e.slot, e.fine);
        float x0 = e.wtx * TILE_M, y0 = e.wty * TILE_M, plane = planeZ(e.level);
        int gb0 = e.gbx0(), gc0 = e.gby0();
        int mask = 0, quads = 0;
        Leaf L = tmp;
        for (int by = 0; by < SPAN; by++)
            for (int bx = 0; bx < SPAN; bx++) {
                int idx = bx + by * SPAN;
                int n = e.cur[idx];
                for (int k = 0; k < n; k++) {
                    leaf(gb0 + bx, gc0 + by, k, e.base[idx], e.colour[idx] & 0xff, g.layer, size, sp, L);
                    float d = SHIFT * (L.z - plane);
                    float cx = L.x - d - x0, cy = L.y - d - y0;
                    float h = L.half;
                    // corners as LeafQuad.project with a flat plate: u = (cos, sin), r = (−sin, cos)
                    float ux = L.cos * h, uy = L.sin * h, rx = -L.sin * h, ry = L.cos * h;
                    float ext = Math.abs(ux) + Math.abs(rx);
                    if (cx + ext <= 0f || cy + ext <= 0f || cx - ext >= TILE_M || cy - ext >= TILE_M) continue;
                    mask |= squares(cx - ext, cy - ext, cx + ext, cy + ext);
                    sink.quad(px + (cx - rx + ux) * ppm, py + (cy - ry + uy) * ppm,
                            px + (cx + rx + ux) * ppm, py + (cy + ry + uy) * ppm,
                            px + (cx + rx - ux) * ppm, py + (cy + ry - uy) * ppm,
                            px + (cx - rx - ux) * ppm, py + (cy - ry - uy) * ppm,
                            m.cellOf(L.species, L.kind, L.variant));
                    quads++;
                }
            }
        System.arraycopy(e.cur, 0, e.snap, 0, e.snap.length);
        e.baked = true;
        e.mask = mask;
        e.deficit = false;
        e.fresh = 0;
        e.bakedAt = now;
        epoch++;
        return quads;
    }

    /** Bits (x + 4y) of the squares a box in tile metres touches. */
    static int squares(float ax, float ay, float bx, float by) {
        int x0 = Math.max(0, (int) Math.floor(ax)), x1 = Math.min(3, (int) Math.floor(bx));
        int y0 = Math.max(0, (int) Math.floor(ay)), y1 = Math.min(3, (int) Math.floor(by));
        int m = 0;
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) m |= 1 << (x + 4 * y);
        return m;
    }

    /**
     * Texture coordinate (0..1) of world x (or y) {@code w} in a tile starting at {@code t0} whose slot starts at
     * pixel {@code p}: half a texel inside the slot at its edges, so linear filtering never reads the next slot.
     */
    static float texcoord(float w, float t0, int p, boolean fine) {
        float ppm = fine ? FINE_PPM : COARSE_PPM;
        int size = CarpetAtlas.size(fine);
        float px = Math.max(0.5f, Math.min(size - 0.5f, (w - t0) * ppm));
        return (p + px) / CarpetAtlas.SIZE;
    }

    static int cellsPerBlock(DepositGrid g) {
        return Math.max(1, Math.round(BLOCK_M / g.cell));
    }

    private static int cellOf(float o, DepositGrid g) {
        return Math.round(o / g.cell);
    }

    static int hash(int a, int b, int c) {
        int h = a * 0x8DA6B343 ^ b * 0xD8163841 ^ c * 0xCB1AB31F;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        h *= 0x297A2D39;
        return h ^ (h >>> 15);
    }
}
