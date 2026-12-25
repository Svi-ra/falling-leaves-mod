package pzmod.fallingleaves.core.leaf;

/**
 * Pool of moving leaves as a structure of arrays (plan §3.6): position, velocity, plate orientation (pitch
 * {@code theta} about the horizontal axis across the flutter plane, azimuth {@code phi} of that plane), flutter
 * parameters, colour, wetness and phase. Leaves that lie still are not here: they are counts in the
 * {@code DepositGrid}. Removal swaps the last leaf in, so indices are not stable across steps. Read-only accessors
 * are for the renderer; {@link LeafSim} owns the state.
 */
public final class LeafParticles {
    /** In the air. */
    public static final byte FLYING = 0;
    /** On a surface, pushed by the wind against friction. */
    public static final byte SLIDING = 1;

    public final int capacity;
    int count;

    final float[] x;
    final float[] y;
    final float[] z;
    final float[] vx;
    final float[] vy;
    final float[] vz;
    final float[] theta;
    final float[] omega;
    final float[] phi;
    final float[] phiRate;
    final float[] shedPhase;
    final float[] shedFreq;
    final float[] shedAmp;
    final float[] dragScale;
    final float[] wet;
    final float[] still;
    /** Height of a bounce of a ground leaf above the surface, metres (its upward speed is {@link #vz}; D48). */
    final float[] hop;
    final byte[] state;
    final byte[] kind;
    /** Settling slides taken since the leaf last flew (D31). */
    final byte[] hops;
    /** Shape variant for the renderer (atlas cell within the colour stage, in-plane rotation); fixed for life. */
    final byte[] variant;
    /** Tree species for the renderer (D47); fixed for life. */
    final byte[] species;

    public LeafParticles(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity " + capacity);
        this.capacity = capacity;
        x = new float[capacity];
        y = new float[capacity];
        z = new float[capacity];
        vx = new float[capacity];
        vy = new float[capacity];
        vz = new float[capacity];
        theta = new float[capacity];
        omega = new float[capacity];
        phi = new float[capacity];
        phiRate = new float[capacity];
        shedPhase = new float[capacity];
        shedFreq = new float[capacity];
        shedAmp = new float[capacity];
        dragScale = new float[capacity];
        wet = new float[capacity];
        still = new float[capacity];
        hop = new float[capacity];
        state = new byte[capacity];
        kind = new byte[capacity];
        hops = new byte[capacity];
        variant = new byte[capacity];
        species = new byte[capacity];
    }

    public int count() { return count; }
    public int free() { return capacity - count; }
    public float x(int i) { return x[i]; }
    public float y(int i) { return y[i]; }
    public float z(int i) { return z[i]; }
    public float vx(int i) { return vx[i]; }
    public float vy(int i) { return vy[i]; }
    public float vz(int i) { return vz[i]; }
    /** Pitch of the plate, radians in [-π, π]; 0 or ±π lies flat. */
    public float theta(int i) { return theta[i]; }
    /** Azimuth of the flutter plane, radians (from +x towards +y). */
    public float phi(int i) { return phi[i]; }
    public float wetness(int i) { return wet[i]; }
    public byte state(int i) { return state[i]; }
    public int kind(int i) { return kind[i] & 0xff; }
    /** Shape variant 0..255, chosen at spawn and kept while the leaf moves (not part of the physics). */
    public int variant(int i) { return variant[i] & 0xff; }
    /** Tree species, not part of the physics: of the tree it fell from, or of the trees around where it was lifted. */
    public int species(int i) { return species[i]; }

    /** Index of a new leaf (fields to be set by the caller), or -1 when the pool is full. */
    int add() {
        return count < capacity ? count++ : -1;
    }

    /** Removes leaf {@code i}; the last leaf takes its index. */
    void remove(int i) {
        int last = --count;
        if (i == last) return;
        x[i] = x[last];
        y[i] = y[last];
        z[i] = z[last];
        vx[i] = vx[last];
        vy[i] = vy[last];
        vz[i] = vz[last];
        theta[i] = theta[last];
        omega[i] = omega[last];
        phi[i] = phi[last];
        phiRate[i] = phiRate[last];
        shedPhase[i] = shedPhase[last];
        shedFreq[i] = shedFreq[last];
        shedAmp[i] = shedAmp[last];
        dragScale[i] = dragScale[last];
        wet[i] = wet[last];
        still[i] = still[last];
        hop[i] = hop[last];
        state[i] = state[last];
        kind[i] = kind[last];
        hops[i] = hops[last];
        variant[i] = variant[last];
        species[i] = species[last];
    }

    void clear() {
        count = 0;
    }
}
