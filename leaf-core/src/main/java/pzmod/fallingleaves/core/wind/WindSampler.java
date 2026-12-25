package pzmod.fallingleaves.core.wind;

/**
 * Horizontal wind at a point, for the leaf simulation (plan §3.6). {@link WindSnapshot} is the real source; tests
 * use uniform winds. Implementations must not allocate.
 */
public interface WindSampler {
    /** Wind at world metres {@code (x, y)} and height {@code z} above the floor into {@code out[0..1]}, m/s. */
    void sample(float x, float y, float z, float[] out);

    /** Whether {@link #lift} may be above 0 anywhere. */
    default boolean lifts() {
        return false;
    }

    /** Upward air speed at the same point, m/s, ≥ 0: only the tail of a vehicle has one ({@link VehicleWake}). */
    default float lift(float x, float y, float z) {
        return 0f;
    }
}
