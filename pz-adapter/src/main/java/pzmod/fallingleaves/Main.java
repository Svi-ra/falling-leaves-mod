package pzmod.fallingleaves;

/**
 * ZombieBuddy entry point (class {@code <javaPkgName>.Main}, optional {@code main(String[])}).
 * Runs once when ZombieBuddy loads the jar. {@code @Patch} classes must sit exactly in {@code pzmod.fallingleaves}
 * (ZombieBuddy ignores subpackages, as recorded in Floppy Fabrics). Nothing here touches game state.
 */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        FallingLeaves.log("v" + FallingLeaves.VERSION + " loaded (ZombieBuddy " + zombieBuddyVersion() + ", game "
                + gameVersion() + ", java " + System.getProperty("java.version") + ")");
        FallingLeaves.debug("Lua: FallingLeaves_status(), FallingLeaves_verbose(bool), FallingLeaves_setEnabled(bool)");
    }

    private static String zombieBuddyVersion() {
        try {
            return me.zed_0xff.zombie_buddy.ZombieBuddy.getVersion();
        } catch (Throwable ignored) {
            return "?"; // older ZombieBuddy without getVersion()
        }
    }

    private static String gameVersion() {
        try {
            return zombie.core.Core.getInstance().getVersion();
        } catch (Throwable ignored) {
            return "?"; // Core not initialised yet on some launch paths
        }
    }
}
