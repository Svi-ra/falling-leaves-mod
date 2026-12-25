package pzmod.fallingleaves;

/**
 * The trees still to be laid into one chunk by the warm start or the catch-up, worked off over frames (DECISIONS
 * D39). A copy of everything the laying needs, in world coordinates: the region may scroll or rescan its trees while
 * the job runs without changing what is laid.
 */
final class WarmJob {
    private static final int MAX = 9 * Region.MAX_TREES;

    final float[] x = new float[MAX], y = new float[MAX], crown = new float[MAX];
    final int[] count = new int[MAX], lo = new int[MAX], hi = new int[MAX], seed = new int[MAX];
    /** The chunk (world chunk coordinates). */
    int cx, cy;
    float wet;
    int trees;
    int next;
    long laid;
    boolean active;

    void begin(int chunkX, int chunkY, float wetness) {
        cx = chunkX;
        cy = chunkY;
        wet = wetness;
        trees = 0;
        next = 0;
        laid = 0;
        active = true;
    }

    void add(float wx, float wy, float crownCells, int leaves, int kindLo, int kindHi, int treeSeed) {
        int k = trees++;
        x[k] = wx;
        y[k] = wy;
        crown[k] = crownCells;
        count[k] = leaves;
        lo[k] = kindLo;
        hi[k] = kindHi;
        seed[k] = treeSeed;
    }
}
