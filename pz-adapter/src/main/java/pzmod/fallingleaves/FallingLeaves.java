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

    /** The leaf region around player 1, created on the first frame with a world (it starts the wind thread). */
    private static Region region;

    /** One game frame (Lua OnTickEvenPaused, DECISIONS D23): simulation, then the debug drawing. Never throws. */
    static void frame() {
        if (!active()) return;
        try {
            long t0 = System.nanoTime();
            if (region == null) region = new Region();
            if (!region.frame()) return;
            long t1 = System.nanoTime();
            Overlay.draw(region);
            long t2 = System.nanoTime();
            Overlay.noteTimes((t1 - t0) / 1e6f, (t2 - t1) / 1e6f);
            Perf.sim((t1 - t0) / 1e6f);
            watchHooks();
        } catch (Throwable t) {
            fail("frame", t);
        }
    }

    /** Frames with a world after which a render hook that never ran is reported (about 5 s). */
    static final long HOOK_GRACE_FRAMES = 300;
    private static boolean hookWarned;

    /**
     * Hook watch (as Floppy Fabrics' HookWatch, plan Stage 9): the render hook runs every frame the world is drawn; if
     * it never ran after {@link #HOOK_GRACE_FRAMES} frames, ZombieBuddy did not apply it (another mod's patch, a game
     * update) and the leaves are simulated but invisible. Warned once; the simulation stays on (cheap, and footsteps
     * and raking still work).
     */
    private static void watchHooks() {
        if (hookWarned || LeafRender.hookCalls > 0 || Perf.frames() < HOOK_GRACE_FRAMES || !LeafRender.enabled) return;
        hookWarned = true;
        warn("render hook FBORenderObjectHighlight.render never ran in " + Perf.frames()
                + " frames: leaves are not drawn (patch not applied?)");
    }

    /** The leaf region, or null before the first frame with a world. Main thread. */
    static Region region() {
        return region;
    }

    static void clearLeaves() {
        Region r = region;
        if (r != null) r.clearLeaves();
    }

    /** OnSave: queue every loaded chunk and wait for the writes (at most 3 s). Never throws. */
    static String saveCache() {
        Region r = region;
        if (r == null || !active()) return "no region";
        try {
            r.saveAll();
            boolean ok = r.cache.flush(3000);
            return "leaf cache " + (ok ? "saved" : "still writing") + ", writes=" + r.cache.writes;
        } catch (Throwable t) {
            fail("saveCache", t);
            return "failed";
        }
    }

    /** One line of counters for tests (TestBridge) and bug reports. */
    static String stats() {
        Region r = region;
        if (r == null) return "no region";
        var sim = r.sim;
        return "moving=" + sim.leaves.count() + " lying=" + sim.deposit.total() + " emitted=" + sim.emitted()
                + " exited=" + sim.exited() + " rotted=" + sim.rotted() + " recycled=" + sim.recycled() + " due=" + Math.round(r.leavesDue) + " trees=" + r.treeTotal() + " shedding=" + r.treesActive
                + " season=" + r.season + " progress=" + r.progress + " wet=" + r.ground.value() + " crept=" + r.sim.crept() + " released=" + r.sim.released()
                + " wind=" + r.windSpeed + "@" + r.windAngle
                + " origin=" + sim.originX() + "," + sim.originY() + " scanned=" + r.slotsScanned
                + " windSteps=" + r.worker.steps + " windMs=" + r.worker.stepMs + " refreshes=" + r.refreshes
                + " refreshMs=" + r.lastRefreshMs + " refreshMaxMs=" + r.maxRefreshMs + " windPosts=" + r.windPosts + " ready=" + r.slotsReady + " loaded=" + r.chunksLoaded + "/" + r.leavesLoaded
                + " warm=" + r.chunksWarm + " caughtUp=" + r.chunksCaughtUp + " warmLeaves=" + r.leavesWarm
                + " saved=" + r.chunksSaved + " writes=" + r.cache.writes + " ioPending=" + r.cache.pending()
                + " applyMs=" + r.lastApplyMs + " footstepHits=" + Gameplay.footstepHits + " " + LeafRender.stats();
    }

    static String edgeRatio() {
        Region r = region;
        if (r == null) return "no region";
        try {
            return "edgeRatio=" + r.edgeRatio();
        } catch (Throwable t) {
            fail("edgeRatio", t);
            return "failed";
        }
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
