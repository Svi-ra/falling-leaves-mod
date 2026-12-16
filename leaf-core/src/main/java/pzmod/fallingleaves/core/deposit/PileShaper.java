package pzmod.fallingleaves.core.deposit;

/**
 * Raked piles (Stage 8 polish, DECISIONS D34). {@link #take} lifts the leaves of a source area off the deposit grid
 * and holds them (count per colour, mean wetness); {@link #place} lays them as one pile around a destination subcell.
 *
 * <p><b>Shape.</b> The pile's visual surface is {@code apex − slope · distance}, where the distance is the shortest
 * path from the centre over subcells with a floor: walls and fences ({@link DepositGrid#NO_FLOOR}) block it, and so
 * do floor steps higher than {@code maxStep} (a curb is crossed, a roof edge or a raised lawn is not). The apex is
 * solved so that the volume between that surface and what lies there already holds exactly the held leaves. On open
 * ground this is a cone; against a wall the far half of the cone is missing, so the same leaves stand higher as a
 * half-cone leaning on the wall, a quarter-cone in a corner, a ridge along a fence; around a post the pile wraps the
 * post. Over a curb the pile drapes: the same surface, less thick where the floor is higher. A new pile on an old one
 * grows it, because the surface starts from what lies there.
 *
 * <p>Distances: Dijkstra over a window of {@code (2·radius + 1)²} subcells with the 16 moves of a 5 × 5 stencil
 * (orthogonal, diagonal, knight), which is within 3 % of Euclidean in the open; a diagonal or knight move needs the
 * subcells it cuts across free, so a pile does not leak through a thin wall. Visual thickness of a leaf in a pile is
 * {@code layer · bulk} ({@code LeafParams.pileBulk}); the grid keeps counts. Leaves are conserved and keep their
 * colours and mean wetness. No allocation after construction.
 */
public final class PileShaper {
    /** 16 moves: 4 orthogonal, 4 diagonal, 8 knight. */
    private static final int[] MOVE_I = {1, -1, 0, 0, 1, 1, -1, -1, 2, 2, -2, -2, 1, 1, -1, -1};
    private static final int[] MOVE_J = {0, 0, 1, -1, 1, -1, 1, -1, 1, -1, 1, -1, 2, -2, 2, -2};

    public final int radius;
    private final int side;
    private final float[] dist;
    private final int[] heap;
    private final int[] heapPos;
    private int heapSize;
    /** Window cells in order of distance (settled order of the search). */
    private final int[] order;
    private int ordered;
    private final float[] target;
    private final int[] put;

    private final long[] kinds = new long[256];
    private final int[] used = new int[256];
    private long held;
    private double wetSum;
    private int rng;

    /** Peak visual height of the last {@link #place}, metres above the centre's floor (tests, overlay). */
    public float lastApex;
    /** Subcells the last pile reached. */
    public int lastCells;

    public PileShaper(int radius, int seed) {
        if (radius < 1 || radius > 64) throw new IllegalArgumentException("pile radius " + radius);
        this.radius = radius;
        side = 2 * radius + 1;
        int n = side * side;
        dist = new float[n];
        heap = new int[n];
        heapPos = new int[n];
        order = new int[n];
        target = new float[n];
        put = new int[n];
        rng = seed * 0x2545F491 | 1;
    }

    /** Leaves taken and not yet placed. */
    public long held() {
        return held;
    }

    /**
     * Takes every leaf lying in {@code [i0, i1] × [j0, j1]} (clipped to the grid) on a floor within {@code maxStep} of
     * {@code planeBase}, adding to what is held. Returns how many.
     */
    public long take(DepositGrid d, int i0, int j0, int i1, int j1, float planeBase, float maxStep) {
        i0 = Math.max(0, i0);
        j0 = Math.max(0, j0);
        i1 = Math.min(d.width - 1, i1);
        j1 = Math.min(d.height - 1, j1);
        long n = 0;
        for (int j = j0; j <= j1; j++)
            for (int i = i0; i <= i1; i++) {
                int c = d.count(i, j);
                if (c == 0 || !d.hasFloor(i, j) || Math.abs(d.base(i, j) - planeBase) > maxStep) continue;
                int kind = d.colour(i, j);
                float w = d.wetness(i, j);
                int m = d.remove(i, j, c);
                kinds[kind] += m;
                wetSum += (double) w * m;
                n += m;
            }
        held += n;
        return n;
    }

    /**
     * Takes up to {@code max} leaves from {@code [i0, i1] × [j0, j1]} on the plane, thickest subcells first (a sack is
     * filled from the pile, not by scraping the whole area). Adds them to what is held; returns how many.
     */
    public long takeUpTo(DepositGrid d, int i0, int j0, int i1, int j1, float planeBase, float maxStep, long max) {
        i0 = Math.max(0, i0);
        j0 = Math.max(0, j0);
        i1 = Math.min(d.width - 1, i1);
        j1 = Math.min(d.height - 1, j1);
        long n = 0;
        while (n < max) {
            int bi = -1, bj = -1, bc = 0;
            for (int j = j0; j <= j1; j++)
                for (int i = i0; i <= i1; i++) {
                    int c = d.count(i, j);
                    if (c <= bc || !d.hasFloor(i, j) || Math.abs(d.base(i, j) - planeBase) > maxStep) continue;
                    bc = c;
                    bi = i;
                    bj = j;
                }
            if (bi < 0) break;
            int kind = d.colour(bi, bj);
            float w = d.wetness(bi, bj);
            int m = d.remove(bi, bj, (int) Math.min(bc, max - n));
            if (m <= 0) break;
            kinds[kind] += m;
            wetSum += (double) w * m;
            n += m;
        }
        held += n;
        return n;
    }

    /** Leaves on the plane in the area, as {@link #takeUpTo} would see them (no change). */
    public static long countOn(DepositGrid d, int i0, int j0, int i1, int j1, float planeBase, float maxStep) {
        long n = 0;
        for (int j = Math.max(0, j0); j <= Math.min(d.height - 1, j1); j++)
            for (int i = Math.max(0, i0); i <= Math.min(d.width - 1, i1); i++)
                if (d.hasFloor(i, j) && Math.abs(d.base(i, j) - planeBase) <= maxStep) n += d.count(i, j);
        return n;
    }

    /** Adds {@code n} leaves of colour {@code kind} and wetness {@code wet} to what is held (leaves out of a sack). */
    public void hold(int kind, long n, float wet) {
        if (n <= 0) return;
        kinds[kind & 255] += n;
        wetSum += (double) Math.max(0f, Math.min(1f, wet)) * n;
        held += n;
    }

    /** Held leaves of colour {@code kind}. */
    public long heldOf(int kind) {
        return kinds[kind & 255];
    }

    /** Mean wetness of the held leaves, 0..1. */
    public float heldWetness() {
        return held > 0 ? (float) (wetSum / held) : 0f;
    }

    /** Forgets what is held (the leaves went into a sack). */
    public void discard() {
        java.util.Arrays.fill(kinds, 0L);
        held = 0;
        wetSum = 0.0;
    }

    /** True where {@link #place} can put a pile: inside the grid, on a floor. */
    public static boolean canPlace(DepositGrid d, int ci, int cj) {
        return d.inside(ci, cj) && d.hasFloor(ci, cj);
    }

    /**
     * Lays every held leaf as one pile around subcell {@code (ci, cj)} with side slope {@code slopeTan} (rise per metre)
     * and loose bulk {@code bulk}; {@code maxStep} is the highest floor step the pile spreads over. Returns how many
     * leaves were laid: all held, or 0 (they stay held) where {@link #canPlace} is false.
     */
    public long place(DepositGrid d, int ci, int cj, float slopeTan, float bulk, float maxStep) {
        lastApex = 0f;
        lastCells = 0;
        if (held == 0 || !canPlace(d, ci, cj)) return 0;
        search(d, ci, cj, maxStep);
        float unit = d.layer * Math.max(1f, bulk); // visual metres per leaf
        float c0 = d.cell;
        // visual tops and the bracket of the apex
        double lo = Double.POSITIVE_INFINITY;
        for (int k = 0; k < ordered; k++) {
            int w = order[k];
            int i = ci + w % side - radius, j = cj + w / side - radius;
            float top = d.base(i, j) + d.count(i, j) * unit;
            target[w] = top; // reused below for the leaves per cell
            lo = Math.min(lo, top);
        }
        float topC = target[radius + radius * side];
        double hi = topC + held * unit;
        for (int it = 0; it < 64; it++) {
            double a = 0.5 * (lo + hi);
            if (volume(a, slopeTan * c0, unit) < held) lo = a;
            else hi = a;
        }
        double apex = hi;
        // leaves per cell: the floor of each share, the rest in order of distance where the share has a fraction
        long sum = 0;
        for (int k = 0; k < ordered; k++) {
            int w = order[k];
            int i = ci + w % side - radius, j = cj + w / side - radius;
            double share = Math.max(0.0, (apex - slopeTan * c0 * dist[w] - target[w]) / unit);
            int room = DepositGrid.MAX_COUNT - d.count(i, j);
            int p = (int) Math.min(room, Math.floor(share));
            put[w] = p;
            target[w] = (float) Math.min(room, share);
            sum += p;
        }
        long rest = held - sum;
        for (int pass = 0; pass < 3 && rest > 0; pass++)
            for (int k = 0; k < ordered && rest > 0; k++) {
                int w = order[k];
                int i = ci + w % side - radius, j = cj + w / side - radius;
                if (d.count(i, j) + put[w] >= DepositGrid.MAX_COUNT) continue;
                boolean takes = pass == 0 ? target[w] > put[w] : pass == 1 ? target[w] > 0f : true;
                if (!takes) continue;
                put[w]++;
                rest--;
            }
        // lay them with colours drawn from what was raked
        int nk = 0;
        for (int c = 0; c < 256; c++) if (kinds[c] > 0) used[nk++] = c;
        float wet = held > 0 ? (float) (wetSum / held) : 0f;
        long laid = 0, left = held;
        int cells = 0;
        for (int k = 0; k < ordered; k++) {
            int w = order[k];
            int p = put[w];
            if (p == 0) continue;
            cells++;
            int i = ci + w % side - radius, j = cj + w / side - radius;
            for (int n = 0; n < p; n++) {
                long r = (long) (nextFloat() * left);
                int kind = used[0];
                for (int u = 0; u < nk; u++) {
                    long kc = kinds[used[u]];
                    if (r < kc) {
                        kind = used[u];
                        break;
                    }
                    r -= kc;
                }
                if (kinds[kind] == 0) for (int u = 0; u < nk; u++) if (kinds[used[u]] > 0) kind = used[u];
                if (d.add(i, j, kind, wet)) {
                    kinds[kind]--;
                    left--;
                    laid++;
                }
            }
        }
        held -= laid;
        wetSum = held > 0 ? wetSum * held / (held + laid) : 0.0;
        lastApex = (float) (apex - d.base(ci, cj));
        lastCells = cells;
        return laid;
    }

    /** Leaves the surface {@code a − slope·dist} holds above the current tops ({@code target}). */
    private double volume(double a, float slopePerCell, float unit) {
        double v = 0;
        for (int k = 0; k < ordered; k++) {
            int w = order[k];
            double h = a - slopePerCell * dist[w] - target[w];
            if (h > 0) v += h;
        }
        return v / unit;
    }

    /** Dijkstra from the centre over floor subcells of the window; fills {@link #dist} and {@link #order}. */
    private void search(DepositGrid d, int ci, int cj, float maxStep) {
        int n = side * side;
        for (int w = 0; w < n; w++) {
            dist[w] = Float.POSITIVE_INFINITY;
            heapPos[w] = -1;
        }
        heapSize = 0;
        ordered = 0;
        int start = radius + radius * side;
        dist[start] = 0f;
        push(start);
        while (heapSize > 0) {
            int w = pop();
            order[ordered++] = w;
            int wi = w % side, wj = w / side;
            int i = ci + wi - radius, j = cj + wj - radius;
            float b = d.base(i, j);
            for (int m = 0; m < 16; m++) {
                int di = MOVE_I[m], dj = MOVE_J[m];
                int ni = wi + di, nj = wj + dj;
                if (ni < 0 || nj < 0 || ni >= side || nj >= side) continue;
                int nw = ni + nj * side;
                if (heapPos[nw] == -2) continue; // settled
                if (!passable(d, i + di, j + dj, b, maxStep)) continue;
                // a diagonal or knight move must not cut a corner: the cells it crosses are free too
                if (di != 0 && dj != 0) {
                    int ai = Math.abs(di), aj = Math.abs(dj);
                    int hi = Integer.signum(di), hj = Integer.signum(dj);
                    if (ai == 1 && aj == 1) {
                        if (!passable(d, i + hi, j, b, maxStep) || !passable(d, i, j + hj, b, maxStep)) continue;
                    } else if (ai == 2) {
                        if (!passable(d, i + hi, j, b, maxStep) || !passable(d, i + hi, j + hj, b, maxStep)) continue;
                    } else {
                        if (!passable(d, i, j + hj, b, maxStep) || !passable(d, i + hi, j + hj, b, maxStep)) continue;
                    }
                }
                float nd = dist[w] + (float) Math.sqrt(di * di + dj * dj);
                if (nd < dist[nw]) {
                    dist[nw] = nd;
                    if (heapPos[nw] >= 0) up(heapPos[nw]);
                    else push(nw);
                }
            }
        }
    }

    private static boolean passable(DepositGrid d, int i, int j, float fromBase, float maxStep) {
        return d.inside(i, j) && d.hasFloor(i, j) && Math.abs(d.base(i, j) - fromBase) <= maxStep;
    }

    // ---- binary heap of window cells keyed by dist; heapPos −1 = not queued, −2 = settled

    private void push(int w) {
        heap[heapSize] = w;
        heapPos[w] = heapSize;
        up(heapSize++);
    }

    private int pop() {
        int top = heap[0];
        heapPos[top] = -2;
        int last = heap[--heapSize];
        if (heapSize > 0) {
            heap[0] = last;
            heapPos[last] = 0;
            down(0);
        }
        return top;
    }

    private void up(int k) {
        int w = heap[k];
        float key = dist[w];
        while (k > 0) {
            int p = (k - 1) >> 1;
            int pw = heap[p];
            if (dist[pw] <= key) break;
            heap[k] = pw;
            heapPos[pw] = k;
            k = p;
        }
        heap[k] = w;
        heapPos[w] = k;
    }

    private void down(int k) {
        int w = heap[k];
        float key = dist[w];
        while (true) {
            int c = 2 * k + 1;
            if (c >= heapSize) break;
            if (c + 1 < heapSize && dist[heap[c + 1]] < dist[heap[c]]) c++;
            if (dist[heap[c]] >= key) break;
            heap[k] = heap[c];
            heapPos[heap[k]] = k;
            k = c;
        }
        heap[k] = w;
        heapPos[w] = k;
    }

    private float nextFloat() {
        rng ^= rng << 13;
        rng ^= rng >>> 17;
        rng ^= rng << 5;
        return (rng >>> 8) / 16777216f;
    }
}
