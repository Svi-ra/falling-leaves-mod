package pzmod.fallingleaves.core.deposit;

/**
 * Lays the leaves a tree has dropped so far straight into a {@link DepositGrid}, without flight (plan §3.7
 * "statistical settling", §3.10 warm start, Stage 7): a street seen for the first time in mid-autumn is already
 * covered. Each leaf lands under the crown (uniform over a disc of radius {@link #crown}), drifts by a random offset
 * of up to {@link #drift} (the many winds of the weeks it fell in), then with probability {@link #attract} walks up the
 * shelter gradient of the {@link ShelterMap} at most {@link #climb} subcells — towards walls, fences, curbs and into
 * corners, as the live leaves creep (D31) — and finally settles in layers ({@link DepositGrid#addSettled}).
 *
 * <p>The leaves of one tree come from its own seed in the same order, whichever block is being filled; a block keeps
 * only the leaves that end inside it. So two neighbouring chunks generated at different times agree about the leaves
 * of a tree standing between them. Leaves that end on a wall or outside the grid are dropped.
 *
 * <p>Not part of a simulation step; no allocation.
 */
public final class WarmStart {
    /** Crown radius, subcells. */
    public float crown = 16f;
    /** Largest drift from where a leaf left the crown, subcells. */
    public float drift = 16f;
    /** Probability that a leaf walks towards shelter. */
    public float attract = 0.6f;
    /** Longest walk up the shelter gradient, subcells. */
    public int climb = 24;
    /** Largest floor rise or drop a walking leaf crosses, metres (curb tops and roof edges stop it). */
    public float stepUp = 0.03f;
    /** Layer growth on arrival (D31): see {@link DepositGrid#addSettled}. */
    public int stepLeaves = 3;
    public int maxHops = 6;
    public float maxBaseDrop = 0.03f;

    private int rng;

    /**
     * Lays the leaves of one tree that end inside the block {@code [i0, i0 + w) × [j0, j0 + h)}.
     *
     * @param ti      trunk position, subcells of the grid (may lie outside it)
     * @param n       leaves the tree has on the ground in total (all blocks)
     * @param kindLo  colours are drawn uniformly from {@code [kindLo, kindHi]}
     * @param wet     wetness 0..1
     * @param seed    the tree's seed (from its world position)
     * @return leaves laid into the block
     */
    public int layTree(DepositGrid g, ShelterMap shelter, int i0, int j0, int w, int h,
                       float ti, float tj, int n, int kindLo, int kindHi, float wet, int seed) {
        float reach = crown + drift + climb + maxHops + 2;
        if (ti + reach < i0 || tj + reach < j0 || ti - reach >= i0 + w || tj - reach >= j0 + h) return 0;
        rng = (seed * 0x9E3779B9) ^ 0x7F4A7C15;
        if (rng == 0) rng = 1;
        int span = Math.max(0, kindHi - kindLo);
        int laid = 0;
        for (int k = 0; k < n; k++) {
            // always draw the same numbers per leaf, so the sequence does not depend on the block
            float a = nextFloat() * 6.2831855f, r = crown * (float) Math.sqrt(nextFloat());
            float b = nextFloat() * 6.2831855f, d = drift * nextFloat() * nextFloat(); // most drift little
            float pick = nextFloat(), colourU = nextFloat();
            int i = (int) Math.floor(ti + r * Math.cos(a) + d * Math.cos(b));
            int j = (int) Math.floor(tj + r * Math.sin(a) + d * Math.sin(b));
            if (!g.inside(i, j) || !g.hasFloor(i, j)) continue;
            if (pick < attract) {
                int ij = walk(g, shelter, i, j);
                i = ij % g.width;
                j = ij / g.width;
            }
            if (i < i0 || j < j0 || i >= i0 + w || j >= j0 + h) continue;
            int kind = kindLo + Math.min(span, (int) (colourU * (span + 1)));
            if (g.addSettled(i, j, kind, wet, stepLeaves, maxHops, maxBaseDrop)) laid++;
        }
        return laid;
    }

    /** Steepest ascent of shelter from {@code (i, j)} over floors within {@link #stepUp}; returns {@code i + j·width}. */
    private int walk(DepositGrid g, ShelterMap shelter, int i, int j) {
        float here = shelter.at(i, j);
        for (int s = 0; s < climb; s++) {
            float best = here + 1e-4f, b0 = g.base(i, j);
            int bi = -1, bj = -1;
            for (int dj = -1; dj <= 1; dj++)
                for (int di = -1; di <= 1; di++) {
                    if ((di | dj) == 0) continue;
                    int ni = i + di, nj = j + dj;
                    if (!g.inside(ni, nj) || !g.hasFloor(ni, nj) || Math.abs(g.base(ni, nj) - b0) > stepUp) continue;
                    float v = shelter.at(ni, nj);
                    if (v > best) {
                        best = v;
                        bi = ni;
                        bj = nj;
                    }
                }
            if (bi < 0) break;
            i = bi;
            j = bj;
            here = best;
        }
        return i + j * g.width;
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
