package pzmod.fallingleaves;

/**
 * Global mod state, logging and the failure kill-switch (as Floppy Fabrics).
 * <p>
 * Every hook calls into the mod inside try/catch. The first unexpected exception is logged once with its stack trace
 * and the mod disables itself for the rest of the session ({@link #failed}); while disabled every hook returns
 * "do vanilla" at once.
 * <p>
 * Console rule (ConsoleOutputTest): a session prints the version line, one status line per world, and WARN/ERROR lines.
 * Everything else goes through {@link #debug}.
 */
public final class FallingLeaves {
    /** Must equal {@code modversion} in mod/42/mod.info (VersionTest). */
    public static final String VERSION = "0.0.1";
    static final String TAG = "[FallingLeaves] ";

    /** User toggle (Lua: FallingLeaves_setEnabled). */
    static volatile boolean enabled = true;
    /** Set once on the first unexpected exception; never cleared during the session. */
    static volatile boolean failed;
    /** Where the first failure happened, for the status line. */
    static volatile String failedWhere = "";
    /**
     * Verbose diagnostics, off in normal play. On with {@code FallingLeaves_verbose(true)} or
     * {@code -Dfallingleaves.verbose=true}.
     */
    static volatile boolean verbose = Boolean.getBoolean("fallingleaves.verbose");

    private FallingLeaves() {}

    static boolean active() {
        return enabled && !failed;
    }

    /** Always printed: only for the version line, the per-world status line and explicit console commands. */
    static void log(String msg) {
        System.out.println(TAG + msg);
    }

    /** Printed only when {@link #verbose} is on. */
    static void debug(String msg) {
        if (verbose) System.out.println(TAG + msg);
    }

    static void warn(String msg) {
        System.out.println(TAG + "WARN " + msg);
    }

    /** Called from hooks' catch blocks. Logs once and disables the mod; the game falls back to vanilla. */
    static void fail(String where, Throwable t) {
        if (failed) return;
        failed = true;
        failedWhere = where;
        System.out.println(TAG + "ERROR in " + where + ": " + t + " — FallingLeaves disabled for this session, vanilla from now on.");
        for (StackTraceElement e : t.getStackTrace()) System.out.println(TAG + "    at " + e);
    }
}
