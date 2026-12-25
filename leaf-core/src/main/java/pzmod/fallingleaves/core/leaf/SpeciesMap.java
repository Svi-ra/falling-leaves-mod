package pzmod.fallingleaves.core.leaf;

import java.util.Arrays;

/**
 * Which tree species a leaf lying somewhere belongs to (DECISIONS D47). The deposit keeps only counts and colours, so
 * the species follows from the trees around: per metre of the window {@value #SLOTS} slots, shared among the species in
 * proportion to {@code size / (1 + d²)} of the trees within {@value #RADIUS} m; a leaf picks a slot by its own hash. Far
 * from any tree the mix of the whole window is used. Coordinates are world metres. No allocation after construction.
 */
public final class SpeciesMap {
    public static final int SLOTS = 8;
    public static final int RADIUS = 10;

    private final int side;
    private final int species;
    private final byte[] slots;
    private final float[] weight;
    private final float[] total;
    private int x0, y0;

    public SpeciesMap(int side, int species) {
        if (side <= 0 || species <= 0 || species > 127) throw new IllegalArgumentException(side + "/" + species);
        this.side = side;
        this.species = species;
        slots = new byte[side * side * SLOTS];
        weight = new float[side * side * species];
        total = new float[species];
    }

    /** Starts a rebuild for the window whose corner is world metre {@code (x0, y0)}. */
    public void begin(int x0, int y0) {
        this.x0 = x0;
        this.y0 = y0;
        Arrays.fill(weight, 0f);
        Arrays.fill(total, 0f);
    }

    /** Adds a tree at world {@code (x, y)}; {@code size} 1..8. */
    public void tree(float x, float y, int size, int sp) {
        if (sp < 0 || sp >= species) return;
        total[sp] += size;
        float lx = x - x0, ly = y - y0;
        int cx = (int) Math.floor(lx), cy = (int) Math.floor(ly);
        for (int j = Math.max(0, cy - RADIUS); j <= Math.min(side - 1, cy + RADIUS); j++) {
            float dy = j + 0.5f - ly;
            for (int i = Math.max(0, cx - RADIUS); i <= Math.min(side - 1, cx + RADIUS); i++) {
                float dx = i + 0.5f - lx, d2 = dx * dx + dy * dy;
                if (d2 <= RADIUS * RADIUS) weight[(i + j * side) * species + sp] += size / (1f + d2);
            }
        }
    }

    /** Ends the rebuild: shares out the slots. */
    public void end() {
        for (int t = 0; t < side * side; t++)
            if (!share(weight, t * species, t * SLOTS)) share(total, 0, t * SLOTS);
    }

    /** Slot q goes to the species under (q + ½)/SLOTS of the summed weights; false (all species 0) without weight. */
    private boolean share(float[] w, int o, int out) {
        float sum = 0f;
        for (int s = 0; s < species; s++) sum += w[o + s];
        if (sum <= 0f) {
            Arrays.fill(slots, out, out + SLOTS, (byte) 0);
            return false;
        }
        int s = 0;
        float acc = w[o];
        for (int q = 0; q < SLOTS; q++) {
            float at = (q + 0.5f) / SLOTS * sum;
            while (acc < at && s < species - 1) acc += w[o + ++s];
            slots[out + q] = (byte) s;
        }
        return true;
    }

    /** Species at world {@code (x, y)} for a leaf with {@code hash} (its low bits); the edge is used outside. */
    public int at(float x, float y, int hash) {
        int i = Math.max(0, Math.min(side - 1, (int) Math.floor(x) - x0));
        int j = Math.max(0, Math.min(side - 1, (int) Math.floor(y) - y0));
        return slots[(i + j * side) * SLOTS + (hash & (SLOTS - 1))];
    }
}
