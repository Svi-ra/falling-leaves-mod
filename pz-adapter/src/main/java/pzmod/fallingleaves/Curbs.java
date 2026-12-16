package pzmod.fallingleaves;

/**
 * Which tile edges carry a curb, by sprite name (plan §3.5, RECON §4: curbs have no height in the game data). Pure.
 * <p>
 * Built by eye from the sprites of {@code street_curbs_01} in {@code Tiles2x.floor.pack} (build 42.23, contact sheet
 * by {@code tools/curbsheet.py}). In the 2x tile frame the north floor corner of square (x, y) is the top vertex of the
 * diamond, so the upper-right side is the north edge (y = sy), upper-left the west edge (x = sx), lower-left the south
 * edge (y = sy + 1), lower-right the east edge (x = sx + 1). Partial curbs (ends, rounded corners) count as the whole
 * edge; corner nubs and the diagonal pieces (22, 23, 48–57, 59–62 and the {@code _diag} sets) are left out (MVP,
 * DECISIONS D24). The {@code street_curbs_01_blend_*} sets are ground blends, not curbs.
 */
final class Curbs {
    static final int N = 1, W = 2, S = 4, E = 8;
    private static final String PREFIX = "street_curbs_01_";

    /** Edge mask per sprite index of {@code street_curbs_01} (80 slots, 56 used). */
    private static final byte[] EDGES = new byte[80];

    static {
        set(S | E, 0, 2);
        set(E, 4, 6, 9, 11, 13, 15, 16, 19, 21, 25, 27, 34, 35, 43);
        set(S, 5, 7, 8, 10, 12, 14, 17, 18, 20, 24, 26, 32, 33, 42);
        set(W, 36, 37, 40);
        set(N, 38, 39, 41);
        set(W | N, 44);
        set(W | S, 45);
        set(N | E, 46);
    }

    private Curbs() {}

    private static void set(int mask, int... idx) {
        for (int i : idx) EDGES[i] = (byte) mask;
    }

    /** Curb edge mask of a sprite, 0 if it is not a curb. */
    static int edges(String spriteName) {
        if (spriteName == null || !spriteName.startsWith(PREFIX)) return 0;
        int idx = 0, n = spriteName.length();
        if (n == PREFIX.length() || n > PREFIX.length() + 2) return 0;
        for (int k = PREFIX.length(); k < n; k++) {
            char c = spriteName.charAt(k);
            if (c < '0' || c > '9') return 0; // "_blend_…", "_diag…"
            idx = idx * 10 + (c - '0');
        }
        return idx < EDGES.length ? EDGES[idx] : 0;
    }
}
