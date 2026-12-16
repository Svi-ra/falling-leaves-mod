package pzmod.fallingleaves.core;

/**
 * Root of the pure-Java simulation (wind field, obstacles, leaf particles, deposits, cache format; plan §3.2).
 * Nothing here may import Project Zomboid or ZombieBuddy classes (NoPzImportsTest), and a simulation step must not
 * allocate. Stage 1 holds only the format version the client cache will carry (plan §3.10).
 */
public final class LeafCore {
    /** Version of the simulation and cache format; bumped when saved deposits become incompatible. */
    public static final int FORMAT_VERSION = 1;

    private LeafCore() {}
}
