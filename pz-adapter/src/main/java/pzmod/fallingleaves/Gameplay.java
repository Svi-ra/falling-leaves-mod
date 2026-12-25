package pzmod.fallingleaves;

import java.lang.reflect.Field;
import zombie.characters.IsoGameCharacter;
import zombie.iso.IsoGridSquare;

/**
 * Gameplay effects of the lying leaves (plan §3.11, Stage 8): footsteps on our layer sound like vanilla's floor
 * leaves, and raking gathers the leaves into a pile. Both are sandbox options (SandboxVars.FallingLeaves.*), read by
 * Lua and passed in through {@link LuaApi}; a client without them keeps the defaults. Main thread.
 */
final class Gameplay {
    private Gameplay() {}

    /** Sandbox Footsteps. */
    static volatile boolean footsteps = true;
    /**
     * Leaves on a tile from which steps sound like leaves: 48 per m² ≈ 0.75 per subcell — the carpet looks closed
     * from about 1.5 per subcell (D29), so a step sounds on leaves where the ground is mostly covered.
     */
    static volatile int footstepLeaves = 48;
    /** Sandbox Raking. */
    static volatile boolean raking = true;

    /** {@code FootstepMaterial2.Leaves.label} (ParameterFootstepMaterial2.java:62, 42.23). */
    static final float LEAVES = 5f;

    private static Field characterField;
    private static boolean fieldMissing;

    /**
     * Exit of {@code ParameterFootstepMaterial2.calculateCurrentValue()}: vanilla found nothing on the square (0 —
     * no glass, trash, floor leaves or puddle) and our layer on it is thick enough → leaves. Any other vanilla value
     * wins. Players and zombies alike; costs one tile lookup when the tile holds no leaves.
     */
    static float onFootstepMaterial(Object parameter, float value) {
        footstepCalls++;
        if (value != 0f || !footsteps || !FallingLeaves.active()) return value;
        Region r = FallingLeaves.region();
        if (r == null) return value;
        IsoGameCharacter c = character(parameter);
        if (c == null) return value;
        IsoGridSquare sq = c.getCurrentSquare();
        if (sq == null) return value;
        if (r.leavesOnTile(sq.getX(), sq.getY(), sq.getZ()) < footstepLeaves) return value;
        footstepHits++;
        return LEAVES;
    }

    /** Times a footstep parameter was turned into leaves (stats, tests). */
    static volatile long footstepHits;
    /** Calls of the footstep hook at all (hook watch, status line). */
    static volatile long footstepCalls;

    /**
     * Test probe (Lua FallingLeaves_footstepProbe): runs the first player's own {@code ParameterFootstepMaterial2}
     * through its public, patched {@code calculateCurrentValue()} — the value FMOD gets on the next update.
     */
    static float probeFootstep() throws ReflectiveOperationException {
        zombie.characters.IsoPlayer p = zombie.characters.IsoPlayer.players[0];
        if (p == null) return -1f;
        Field f = zombie.characters.IsoPlayer.class.getDeclaredField("parameterFootstepMaterial2");
        f.setAccessible(true);
        return ((zombie.audio.FMODParameter) f.get(p)).calculateCurrentValue();
    }

    /** The private {@code character} of the parameter (ParameterFootstepMaterial2.java:12); null if renamed. */
    private static IsoGameCharacter character(Object parameter) {
        if (fieldMissing) return null;
        try {
            Field f = characterField;
            if (f == null) {
                f = parameter.getClass().getDeclaredField("character");
                f.setAccessible(true);
                characterField = f;
            }
            return (IsoGameCharacter) f.get(parameter);
        } catch (ReflectiveOperationException | RuntimeException e) {
            fieldMissing = true;
            FallingLeaves.warn("footsteps off: ParameterFootstepMaterial2.character not found (" + e + ")");
            return null;
        }
    }

    /** Source area of one stroke, tiles per side at most; destination at most this far outside it (Chebyshev). */
    static final int RAKE_MAX_SIDE = 5;
    static final int RAKE_REACH = 3;

    /**
     * One rake stroke, local or relayed from another client: the leaves on tiles {@code [x0, x1] × [y0, y1]} of plane
     * {@code z} into a pile on {@code (dx, dy)} (D34). Returns leaves moved.
     */
    static long rake(int x0, int y0, int x1, int y1, int z, int dx, int dy) {
        if (!raking || !FallingLeaves.active()) return 0;
        Region r = FallingLeaves.region();
        if (r == null) return 0;
        int ax = Math.min(x0, x1), bx = Math.max(x0, x1), ay = Math.min(y0, y1), by = Math.max(y0, y1);
        if (bx - ax >= RAKE_MAX_SIDE || by - ay >= RAKE_MAX_SIDE) return 0;
        int far = Math.max(Math.max(ax - dx, dx - bx), Math.max(ay - dy, dy - by));
        if (far > RAKE_REACH) return 0;
        return r.rake(ax, ay, bx, by, z, dx, dy);
    }

    /** Leaves in one sack (D35): ~2 kg, 20 % of a composter. */
    static final int SACK_LEAVES = 1000;

    static long leavesAround(int x, int y, int z) {
        Region r = FallingLeaves.active() ? FallingLeaves.region() : null;
        return r == null ? -1 : r.leavesAround(x, y, z);
    }

    static String sackColours(int x, int y, int z) {
        Region r = FallingLeaves.active() ? FallingLeaves.region() : null;
        return r == null ? "" : r.sackColours(x, y, z, SACK_LEAVES);
    }

    /** Fills a sack from around (x, y, z): local or relayed. Returns leaves taken. */
    static long takeLeaves(int x, int y, int z, int n) {
        if (!raking) return 0;
        Region r = FallingLeaves.active() ? FallingLeaves.region() : null;
        return r == null ? 0 : r.takeLeaves(x, y, z, Math.max(0, Math.min(SACK_LEAVES, n)));
    }

    /** Empties a sack onto (x, y, z): local or relayed. Returns leaves laid. */
    static long dropLeaves(int x, int y, int z, int n, String colours) {
        if (!raking) return 0;
        Region r = FallingLeaves.active() ? FallingLeaves.region() : null;
        return r == null ? 0 : r.dropLeaves(x, y, z, Math.max(0, Math.min(SACK_LEAVES, n)), colours);
    }
}

