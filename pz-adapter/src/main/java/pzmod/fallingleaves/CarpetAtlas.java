package pzmod.fallingleaves;

/**
 * Slot allocator of the carpet atlas (DECISIONS D29): a {@link #SIZE}² texture cut into 8 × 8 pages of
 * {@link #PAGE}² px. A fine slot (64 px/m, a 4 m tile) takes a whole page, a coarse one (32 px/m) a quarter of a
 * page; coarse slots fill pages that already hold coarse slots before opening a free page. Pure, no allocation.
 * <p>
 * A slot id is {@code page·4 + quarter}; fine slots always have quarter 0. Pixel coordinates are y-up, as the bake
 * renders with a y-up orthographic projection: texture row {@code y} is texture coordinate {@code y / SIZE}.
 */
final class CarpetAtlas {
    static final int SIZE = 2048;
    static final int PAGE = 256;
    static final int PER_ROW = SIZE / PAGE;
    static final int PAGES = PER_ROW * PER_ROW;

    private static final int FREE = 0, FINE = 16, COARSE = 32;
    /** FREE, FINE, or COARSE | mask of the quarters in use. */
    private final int[] page = new int[PAGES];
    private int used;

    /** Allocates a slot, or −1 when the atlas is full. */
    int alloc(boolean fine) {
        if (!fine) {
            for (int p = 0; p < PAGES; p++) {
                int s = page[p];
                if ((s & COARSE) != 0 && (s & 15) != 15) {
                    for (int q = 0; q < 4; q++)
                        if ((s & (1 << q)) == 0) {
                            page[p] = s | (1 << q);
                            used++;
                            return p * 4 + q;
                        }
                }
            }
        }
        for (int p = 0; p < PAGES; p++)
            if (page[p] == FREE) {
                page[p] = fine ? FINE : COARSE | 1;
                used++;
                return p * 4;
            }
        return -1;
    }

    void free(int slot) {
        int p = slot >> 2, q = slot & 3;
        int s = page[p];
        if (s == FINE) {
            page[p] = FREE;
            used--;
        } else if ((s & COARSE) != 0 && (s & (1 << q)) != 0) {
            s &= ~(1 << q);
            page[p] = (s & 15) == 0 ? FREE : s;
            used--;
        }
    }

    void clear() {
        java.util.Arrays.fill(page, FREE);
        used = 0;
    }

    /** Slots in use. */
    int used() {
        return used;
    }

    static int size(boolean fine) {
        return fine ? PAGE : PAGE / 2;
    }

    /** Left pixel of the slot. */
    static int x(int slot, boolean fine) {
        int p = slot >> 2, q = slot & 3;
        return (p % PER_ROW) * PAGE + (fine ? 0 : (q & 1) * (PAGE / 2));
    }

    /** Bottom pixel of the slot (y-up). */
    static int y(int slot, boolean fine) {
        int p = slot >> 2, q = slot & 3;
        return (p / PER_ROW) * PAGE + (fine ? 0 : (q >> 1) * (PAGE / 2));
    }
}
