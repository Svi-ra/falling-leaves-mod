package pzmod.fallingleaves.core.deposit;

import java.util.Arrays;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * Leaves lying on one z level (plan §3.7): per subcell (8 × 8 per tile, same grid as the {@link ObstacleGrid}) the
 * number of leaves, their mean wetness and a representative colour. A lying leaf adds {@code layer} metres to the
 * surface, so piles have height and slopes: {@link #relax} lets them slide down to the angle of repose (sandpile
 * automaton), and the leaf simulation lifts leaves off where the wind is strong enough. Integer counts: leaves are
 * never created or lost here, only moved or handed over.
 *
 * <p>The floor under the leaves ({@link #base}) comes from the obstacles: open ground 0, the top of curbs, roofs and
 * vehicles; walls and fences carry no leaves ({@link #NO_FLOOR}). Work is limited to tiles that hold leaves.
 * Every change of a tile's leaves or floor gives it a new {@link #tileStamp}, so a renderer that baked the tile can
 * tell cheaply whether to look again. No allocation after construction.
 */
public final class DepositGrid {
    /** Subcells per tile side. */
    public static final int TILE = 8;
    /** Base height of subcells where leaves cannot lie (walls, fences). */
    public static final float NO_FLOOR = Float.POSITIVE_INFINITY;
    public static final int MAX_COUNT = 65535;

    public final int width;
    public final int height;
    public final float cell;
    /** Thickness one leaf adds to the layer of its subcell, metres. */
    public final float layer;
    public final int tilesX;
    public final int tilesY;

    private final char[] count;
    private final byte[] wet;
    private final byte[] colour;
    private final float[] base;
    private final int[] tileCount;
    private final int[] tileStamp;
    /** {@link #stamp} when {@link #relax} last found every slope of the tile at rest, −1 when it did not (D43). */
    private final int[] restStamp;
    private float restSlope = Float.NaN;
    private int stamp;
    private long total;
    private int rng;

    public DepositGrid(int width, int height, float cell, float layer, int seed) {
        if (width <= 0 || height <= 0 || !(cell > 0f) || !(layer > 0f))
            throw new IllegalArgumentException("bad deposit grid " + width + "x" + height + " cell " + cell + " layer " + layer);
        this.width = width;
        this.height = height;
        this.cell = cell;
        this.layer = layer;
        tilesX = (width + TILE - 1) / TILE;
        tilesY = (height + TILE - 1) / TILE;
        int n = width * height;
        count = new char[n];
        wet = new byte[n];
        colour = new byte[n];
        base = new float[n];
        tileCount = new int[tilesX * tilesY];
        tileStamp = new int[tilesX * tilesY];
        restStamp = new int[tilesX * tilesY];
        Arrays.fill(restStamp, -1);
        rng = seed * 0x2545F491 | 1;
    }

    /** Takes the floor heights from {@code grid} (same size); call again when the obstacles change. */
    public void setBase(ObstacleGrid grid) {
        setBase(grid, 0, 0, width, height);
    }

    /**
     * {@link #setBase(ObstacleGrid)} for the subcells {@code [i0, i1) × [j0, j1)} only (clipped); only tiles whose
     * floor changed get new stamps.
     */
    public void setBase(ObstacleGrid grid, int i0, int j0, int i1, int j1) {
        if (grid.width != width || grid.height != height)
            throw new IllegalArgumentException("grid " + grid.width + "x" + grid.height + " vs deposit " + width + "x" + height);
        i0 = Math.max(0, i0);
        j0 = Math.max(0, j0);
        i1 = Math.min(width, i1);
        j1 = Math.min(height, j1);
        int newStamp = stamp + 1;
        boolean any = false;
        for (int j = j0; j < j1; j++)
            for (int i = i0; i < i1; i++) {
                float h = grid.obstacleHeight(i, j);
                byte s = grid.surface(i, j);
                float b = h > 0f && (s == ObstacleGrid.SURFACE_WALL || s == ObstacleGrid.SURFACE_FENCE) ? NO_FLOOR : h;
                int k = i + j * width;
                if (Float.floatToRawIntBits(base[k]) == Float.floatToRawIntBits(b)) continue;
                base[k] = b;
                tileStamp[tile(i, j)] = newStamp;
                any = true;
            }
        if (any) stamp = newStamp;
    }

    /** Removes every leaf. */
    public void clear() {
        Arrays.fill(count, (char) 0);
        Arrays.fill(wet, (byte) 0);
        Arrays.fill(colour, (byte) 0);
        Arrays.fill(tileCount, 0);
        total = 0;
        touchAll();
    }

    /**
     * Moves the leaves by whole subcells (the window scrolled by {@code (di, dj)}): afterwards subcell {@code (i, j)}
     * holds what was {@code (i + di, j + dj)}. Returns how many leaves scrolled out of the grid (they are gone).
     * The floor ({@link #base}) moves too; what scrolled in is open ground (as {@link ObstacleGrid#shift}).
     */
    public long shift(int di, int dj) {
        if (di == 0 && dj == 0) return 0;
        long before = total;
        int n = width * height;
        // in place, in an order that never overwrites a subcell still to be read
        boolean fwdJ = dj >= 0, fwdI = di >= 0;
        for (int jj = 0; jj < height; jj++) {
            int j = fwdJ ? jj : height - 1 - jj;
            int sj = j + dj;
            for (int ii = 0; ii < width; ii++) {
                int i = fwdI ? ii : width - 1 - ii;
                int si = i + di;
                int k = i + j * width;
                if (si < 0 || sj < 0 || si >= width || sj >= height) {
                    count[k] = 0;
                    wet[k] = 0;
                    colour[k] = 0;
                    base[k] = 0f;
                } else {
                    int s = si + sj * width;
                    count[k] = count[s];
                    wet[k] = wet[s];
                    colour[k] = colour[s];
                    base[k] = base[s];
                }
            }
        }
        Arrays.fill(tileCount, 0);
        total = 0;
        for (int k = 0; k < n; k++) {
            int c = count[k];
            if (c == 0) continue;
            tileCount[tile(k % width, k / width)] += c;
            total += c;
        }
        touchAll();
        return before - total;
    }

    public boolean inside(int i, int j) {
        return i >= 0 && j >= 0 && i < width && j < height;
    }

    public int count(int i, int j) { return count[i + j * width]; }
    /** Mean wetness of the leaves in the subcell, 0..1. */
    public float wetness(int i, int j) { return (wet[i + j * width] & 0xff) / 255f; }
    /** Colour (atlas kind) of a leaf drawn uniformly from the subcell. */
    public int colour(int i, int j) { return colour[i + j * width] & 0xff; }
    /** Floor height under the leaves, or {@link #NO_FLOOR}. */
    public float base(int i, int j) { return base[i + j * width]; }
    public boolean hasFloor(int i, int j) { return base[i + j * width] != NO_FLOOR; }
    /** The floor heights, row-major; read-only, for {@link ShelterMap}. */
    float[] baseArray() { return base; }
    /** Top of the leaf layer: floor + count × layer ({@link #NO_FLOOR} on walls). */
    public float surface(int i, int j) {
        int k = i + j * width;
        return base[k] + count[k] * layer;
    }
    /** Leaves in tile {@code (tx, ty)}. */
    public int tileCount(int tx, int ty) { return tileCount[tx + ty * tilesX]; }
    /** Changes whenever the leaves (count, colour) or the floor of tile {@code (tx, ty)} change; never 0 after one. */
    public int tileStamp(int tx, int ty) { return tileStamp[tx + ty * tilesX]; }
    public long total() { return total; }
    public int tiles() { return tileCount.length; }
    /** Leaves in tile {@code t = tx + ty·tilesX}. */
    public int tileCount(int t) { return tileCount[t]; }

    /** Tiles with leaves. */
    public int occupiedTiles() {
        int n = 0;
        for (int c : tileCount) if (c != 0) n++;
        return n;
    }

    /**
     * Lays one leaf of colour {@code kind} and wetness {@code leafWet} (0..1) into subcell {@code (i, j)}.
     * Refused (false) where there is no floor or the subcell is full.
     */
    public boolean add(int i, int j, int kind, float leafWet) {
        int k = i + j * width;
        if (base[k] == NO_FLOOR || count[k] >= MAX_COUNT) return false;
        int c = count[k];
        wet[k] = (byte) Math.round(((wet[k] & 0xff) * c + clamp01(leafWet) * 255f) / (c + 1));
        if (nextInt(c + 1) == 0) colour[k] = (byte) kind; // reservoir sampling: a uniform pick of the contents
        count[k] = (char) (c + 1);
        int t = tile(i, j);
        tileCount[t]++;
        tileStamp[t] = ++stamp;
        total++;
        return true;
    }

    /**
     * Lays one leaf like {@link #add}, but first lets it settle (layer growth, D31): while some neighbour (8, with a
     * floor at most {@code maxBaseDrop} lower — not over a roof edge) has a surface more than {@code stepLeaves}
     * leaves lower (× √2 diagonally), the leaf moves on to the lowest such neighbour (ties at random), at most
     * {@code maxHops} times. A bank against a wall thus grows outwards a layer at a time instead of piling into one
     * row of subcells. Returns false where {@link #add} refuses.
     */
    public boolean addSettled(int i, int j, int kind, float leafWet, int stepLeaves, int maxHops, float maxBaseDrop) {
        if (!inside(i, j) || base[i + j * width] == NO_FLOOR) return false;
        for (int hop = 0; hop < maxHops; hop++) {
            int t = settleTarget(i, j, stepLeaves, maxBaseDrop);
            if (t < 0) break;
            i = t % width;
            j = t / width;
        }
        return add(i, j, kind, leafWet);
    }

    /**
     * Where a leaf coming to rest on {@code (i, j)} would slide on to (layer growth, D31): the lowest 8-neighbour with
     * a floor at most {@code maxBaseDrop} lower whose surface is more than {@code stepLeaves} leaves lower (× √2
     * diagonally), ties at random, as {@code ni + nj·width}; −1 when the leaf stays.
     */
    public int settleTarget(int i, int j, int stepLeaves, float maxBaseDrop) {
        int k = i + j * width;
        if (base[k] == NO_FLOOR) return -1;
        float straight = stepLeaves * layer, diagonal = straight * 1.41421356f;
        float s = base[k] + count[k] * layer;
        float best = 0f;
        int target = -1, ties = 0;
        for (int dj = -1; dj <= 1; dj++)
            for (int di = -1; di <= 1; di++) {
                if ((di | dj) == 0) continue;
                int ni = i + di, nj = j + dj;
                if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                int nk = ni + nj * width;
                float nb = base[nk];
                if (nb == NO_FLOOR || base[k] - nb > maxBaseDrop) continue;
                float drop = s - (nb + count[nk] * layer) - ((di & dj) != 0 ? diagonal : straight);
                if (drop <= 0f) continue;
                if (drop > best + 1e-7f) {
                    best = drop;
                    target = nk;
                    ties = 1;
                } else if (drop >= best - 1e-7f && nextInt(++ties) == 0) {
                    target = nk;
                }
            }
        return target;
    }

    /** Takes up to {@code n} leaves out of subcell {@code (i, j)}; returns how many were taken. */
    public int remove(int i, int j, int n) {
        int k = i + j * width;
        int m = Math.min(n, count[k]);
        if (m <= 0) return 0;
        count[k] = (char) (count[k] - m);
        if (count[k] == 0) wet[k] = 0;
        int t = tile(i, j);
        tileCount[t] -= m;
        tileStamp[t] = ++stamp;
        total -= m;
        return m;
    }

    /** Receives the leaves {@link #relax} wants to drop over an edge higher than its cliff height. */
    public interface Spill {
        /**
         * {@code n} leaves of subcell {@code (i, j)} fall towards the lower subcell {@code (toI, toJ)}; returns how
         * many were accepted (turned into falling leaves) — those are removed from the grid.
         */
        int spill(int i, int j, int toI, int toJ, int n);
    }

    /**
     * One pass of the sandpile automaton over the tiles with leaves: where the surface drops to a neighbour (8
     * neighbours) more steeply than {@code maxSlope} (tan of the angle of repose), enough leaves to restore the slope
     * move to the steepest one. Over an edge whose floor drops more than {@code cliffHeight} (roof edge) they are
     * handed to {@code spill} instead of jumping down. Repeated passes converge; one pass moves each subcell once.
     */
    public void relax(float maxSlope, float cliffHeight, Spill spill) {
        relax(maxSlope, cliffHeight, spill, 0, tiles());
    }

    /**
     * {@link #relax(float, float, Spill)} for the tiles {@code [t0, t1)} only (row-major). A tile found at rest is
     * skipped until it or one of the 8 around it changes (D43).
     */
    public void relax(float maxSlope, float cliffHeight, Spill spill, int t0, int t1) {
        if (maxSlope != restSlope) {
            restSlope = maxSlope;
            Arrays.fill(restStamp, -1);
        }
        float straight = maxSlope * cell, diagonal = straight * 1.41421356f;
        for (int t = t0; t < t1; t++) {
            if (tileCount[t] == 0) continue;
            int tx = t % tilesX, ty = t / tilesX;
            if (atRest(t, tx, ty)) continue;
            int seen = stamp;
            boolean rest = true;
            int i0 = tx * TILE, j0 = ty * TILE;
            int i1 = Math.min(i0 + TILE, width), j1 = Math.min(j0 + TILE, height);
            for (int j = j0; j < j1; j++)
                for (int i = i0; i < i1; i++) {
                    int k = i + j * width;
                    int c = count[k];
                    if (c == 0) continue;
                    float s = base[k] + c * layer;
                    float best = 0f;
                    int bi = -1, bj = -1;
                    for (int dj = -1; dj <= 1; dj++)
                        for (int di = -1; di <= 1; di++) {
                            if ((di | dj) == 0) continue;
                            int ni = i + di, nj = j + dj;
                            if (ni < 0 || nj < 0 || ni >= width || nj >= height) continue;
                            int nk = ni + nj * width;
                            if (base[nk] == NO_FLOOR) continue;
                            float excess = s - (base[nk] + count[nk] * layer) - ((di & dj) != 0 ? diagonal : straight);
                            if (excess > best) {
                                best = excess;
                                bi = ni;
                                bj = nj;
                            }
                        }
                    if (bi < 0) continue;
                    rest = false;
                    int n = Math.min(c, (int) Math.ceil(best / (2f * layer)));
                    int bk = bi + bj * width;
                    if (base[k] - base[bk] > cliffHeight) {
                        int taken = spill.spill(i, j, bi, bj, n);
                        if (taken > 0) remove(i, j, Math.min(taken, n));
                    } else {
                        move(k, i, j, bk, bi, bj, n);
                    }
                }
            restStamp[t] = rest ? seen : -1;
        }
    }

    private boolean atRest(int t, int tx, int ty) {
        int at = restStamp[t];
        if (at < 0) return false;
        for (int y = Math.max(0, ty - 1); y <= Math.min(tilesY - 1, ty + 1); y++)
            for (int x = Math.max(0, tx - 1); x <= Math.min(tilesX - 1, tx + 1); x++)
                if (tileStamp[x + y * tilesX] > at) return false;
        return true;
    }

    /**
     * Moves the wetness of every subcell with leaves towards {@code target} (0..1) by the fraction {@code wetRate}
     * when wetting and {@code dryRate} when drying; stochastic rounding keeps slow drying exact on average.
     */
    public void relaxWetness(float target, float wetRate, float dryRate) {
        relaxWetness(target, wetRate, dryRate, 0, tiles());
    }

    /** {@link #relaxWetness(float, float, float)} for the tiles {@code [t0, t1)} only (row-major). */
    public void relaxWetness(float target, float wetRate, float dryRate, int t0, int t1) {
        float t = clamp01(target) * 255f;
        for (int q = t0; q < t1; q++) {
            if (tileCount[q] == 0) continue;
            int tx = q % tilesX, ty = q / tilesX;
            int i0 = tx * TILE, j0 = ty * TILE;
            int i1 = Math.min(i0 + TILE, width), j1 = Math.min(j0 + TILE, height);
            for (int j = j0; j < j1; j++)
                for (int i = i0; i < i1; i++) {
                    int k = i + j * width;
                    if (count[k] == 0) continue;
                    int w = wet[k] & 0xff;
                    if (t == w) continue; // settled, the usual case in dry weather
                    float d = (t - w) * (t > w ? wetRate : dryRate);
                    int nw = w + (int) Math.floor(d + nextFloat());
                    wet[k] = (byte) Math.max(0, Math.min(255, nw));
                }
        }
    }

    /**
     * Rot and browning: in every subcell with leaves each leaf is removed with probability {@code 1 − e^(−λ)},
     * {@code λ = rate·(1 + (wetFactor − 1)·wetness)}, and the colour moves {@code browning} (0..255 units, stochastic
     * rounding) towards 255 (brown). Returns the leaves removed. Changed tiles get new stamps. No allocation.
     */
    public long age(float rate, float wetFactor, float browning) {
        return ageTiles(0, 0, tilesX, tilesY, rate, wetFactor, browning);
    }

    /**
     * {@link #age} limited to tiles {@code [tx0, tx1) × [ty0, ty1)} (a chunk caught up after it was away, Stage 7).
     */
    public long ageTiles(int tx0, int ty0, int tx1, int ty1, float rate, float wetFactor, float browning) {
        long removed = 0;
        tx0 = Math.max(0, tx0);
        ty0 = Math.max(0, ty0);
        tx1 = Math.min(tilesX, tx1);
        ty1 = Math.min(tilesY, ty1);
        for (int ty = ty0; ty < ty1; ty++)
            for (int tx = tx0; tx < tx1; tx++) {
                int t = tx + ty * tilesX;
                if (tileCount[t] == 0) continue;
                int i0 = tx * TILE, j0 = ty * TILE;
                int i1 = Math.min(i0 + TILE, width), j1 = Math.min(j0 + TILE, height);
                boolean changed = false;
                for (int j = j0; j < j1; j++)
                    for (int i = i0; i < i1; i++) {
                        int k = i + j * width;
                        int c = count[k];
                        if (c == 0) continue;
                        float w = (wet[k] & 0xff) / 255f;
                        double pr = 1.0 - Math.exp(-rate * (1f + (wetFactor - 1f) * w));
                        int gone = binomial(c, pr);
                        int col = colour[k] & 0xff;
                        int ncol = Math.min(255, col + (int) Math.floor(browning + nextFloat()));
                        if (ncol != col) {
                            colour[k] = (byte) ncol;
                            changed = true;
                        }
                        if (gone > 0) {
                            count[k] = (char) (c - gone);
                            if (count[k] == 0) wet[k] = 0;
                            tileCount[t] -= gone;
                            total -= gone;
                            removed += gone;
                            changed = true;
                        }
                    }
                if (changed) tileStamp[t] = ++stamp;
            }
        return removed;
    }

    // ---------------------------------------------------------------- blocks (client cache, Stage 7)

    /**
     * Copies the leaves of the {@code w × h} block at {@code (i0, j0)} (inside the grid) into the arrays, row-major
     * {@code w} wide. For the cache: allocation-free, but not part of a simulation step.
     */
    public void readBlock(int i0, int j0, int w, int h, char[] counts, byte[] wets, byte[] colours) {
        checkBlock(i0, j0, w, h);
        for (int j = 0; j < h; j++) {
            int k = i0 + (j0 + j) * width, o = j * w;
            System.arraycopy(count, k, counts, o, w);
            System.arraycopy(wet, k, wets, o, w);
            System.arraycopy(colour, k, colours, o, w);
        }
    }

    /**
     * Adds saved leaves to the block at {@code (i0, j0)} on top of whatever lies there (leaves that landed while the
     * file was being read are kept). Subcells without floor now refuse them; the refused leaves are returned.
     */
    public long addBlock(int i0, int j0, int w, int h, char[] counts, byte[] wets, byte[] colours) {
        checkBlock(i0, j0, w, h);
        long refused = 0;
        for (int j = 0; j < h; j++)
            for (int i = 0; i < w; i++) {
                int o = i + j * w, n = counts[o];
                if (n == 0) continue;
                int k = i0 + i + (j0 + j) * width;
                if (base[k] == NO_FLOOR) {
                    refused += n;
                    continue;
                }
                int c = count[k], m = Math.min(n, MAX_COUNT - c);
                refused += n - m;
                if (m <= 0) continue;
                wet[k] = (byte) Math.round(((wet[k] & 0xff) * c + (wets[o] & 0xff) * m) / (float) (c + m));
                if (c == 0 || nextInt(c + m) < m) colour[k] = colours[o];
                count[k] = (char) (c + m);
                int t = tile(i0 + i, j0 + j);
                tileCount[t] += m;
                tileStamp[t] = ++stamp;
                total += m;
            }
        return refused;
    }

    /** Leaves in the block at {@code (i0, j0)}. */
    public long blockTotal(int i0, int j0, int w, int h) {
        checkBlock(i0, j0, w, h);
        long n = 0;
        for (int ty = j0 / TILE; ty < (j0 + h + TILE - 1) / TILE; ty++)
            for (int tx = i0 / TILE; tx < (i0 + w + TILE - 1) / TILE; tx++) n += tileCount[tx + ty * tilesX];
        return n;
    }

    /** Highest tile stamp in the block at {@code (i0, j0)}: changes whenever anything in it changes. */
    public int blockStamp(int i0, int j0, int w, int h) {
        checkBlock(i0, j0, w, h);
        int s = 0;
        for (int ty = j0 / TILE; ty < (j0 + h + TILE - 1) / TILE; ty++)
            for (int tx = i0 / TILE; tx < (i0 + w + TILE - 1) / TILE; tx++) s = Math.max(s, tileStamp[tx + ty * tilesX]);
        return s;
    }

    private void checkBlock(int i0, int j0, int w, int h) {
        if (i0 < 0 || j0 < 0 || w <= 0 || h <= 0 || i0 + w > width || j0 + h > height)
            throw new IllegalArgumentException("block " + i0 + "," + j0 + " " + w + "x" + h + " outside " + width + "x" + height);
    }

    /** Binomial(n, p) draw: exact by trials for small n, normal approximation above. */
    private int binomial(int n, double p) {
        if (p <= 0.0) return 0;
        if (p >= 1.0) return n;
        if (n <= 24) {
            int k = 0;
            for (int t = 0; t < n; t++) if (nextFloat() < p) k++;
            return k;
        }
        double mean = n * p, sd = Math.sqrt(mean * (1.0 - p));
        // Irwin–Hall: sum of 12 uniforms − 6 ≈ N(0, 1)
        double z = -6.0;
        for (int t = 0; t < 12; t++) z += nextFloat();
        return (int) Math.max(0, Math.min(n, Math.round(mean + sd * z)));
    }

    private void move(int k, int i, int j, int bk, int bi, int bj, int n) {
        int cb = count[bk];
        n = Math.min(n, MAX_COUNT - cb);
        if (n <= 0) return;
        wet[bk] = (byte) Math.round(((wet[bk] & 0xff) * cb + (wet[k] & 0xff) * n) / (float) (cb + n));
        if (nextInt(cb + n) < n) colour[bk] = colour[k];
        count[bk] = (char) (cb + n);
        count[k] = (char) (count[k] - n);
        if (count[k] == 0) wet[k] = 0;
        int t = tile(i, j), bt = tile(bi, bj);
        tileCount[t] -= n;
        tileCount[bt] += n;
        tileStamp[t] = ++stamp;
        tileStamp[bt] = ++stamp;
    }

    private void touchAll() {
        Arrays.fill(tileStamp, ++stamp);
    }

    private int tile(int i, int j) {
        return i / TILE + (j / TILE) * tilesX;
    }

    private int nextRaw() {
        int x = rng;
        x ^= x << 13;
        x ^= x >>> 17;
        x ^= x << 5;
        rng = x;
        return x;
    }

    private int nextInt(int bound) {
        return (int) (((nextRaw() >>> 1) & 0xffffffffL) * bound >>> 31);
    }

    private float nextFloat() {
        return (nextRaw() >>> 8) / 16777216f;
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }
}
