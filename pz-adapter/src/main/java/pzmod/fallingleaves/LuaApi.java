package pzmod.fallingleaves;

import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * Lua globals. ZombieBuddy discovers the class because it has static {@code @LuaMethod(global = true)} methods in our
 * package, and instantiates it through the no-arg constructor.
 * <pre>
 *   FallingLeaves_status()                 -> one-line state for bug reports (also printed once per world by Lua)
 *   FallingLeaves_verbose(bool)            -> diagnostic lines in console.txt (off by default: clean console)
 *   FallingLeaves_setEnabled(bool)         -> turn the mod off/on for this session
 *   FallingLeaves_frame()                  -> one simulation frame (FallingLeaves_Frame.lua, OnTickEvenPaused)
 *   FallingLeaves_overlay(bool)            -> all debug views on / off
 *   FallingLeaves_overlayMode(n)           -> bitmask: 1 text, 2 wind arrows, 4 obstacles, 8 leaf points (default 0)
 *   FallingLeaves_render(bool)             -> draw the leaves (default on)
 *   FallingLeaves_lyingLeaves(bool)        -> draw the lying leaves (default on)
 *   FallingLeaves_carpets(bool)            -> bake lying leaves into the carpet atlas (default on; off = one quad each)
 *   FallingLeaves_leafSize(m)              -> atlas cell side in metres (default 0.25)
 *   FallingLeaves_depthBias(x)             -> depth pulled towards the camera (default 0.00015)
 *   FallingLeaves_overlayText()            -> the overlay's text lines ("" when the text view is off)
 *   FallingLeaves_stats()                  -> one line of counters (for tests)
 *   FallingLeaves_edgeRatio()              -> lying leaves near walls/fences/curbs vs open ground
 *   FallingLeaves_forceSeason(season, p)   -> pretend ErosionSeason season (4 = autumn) at progress p (0..1)
 *   FallingLeaves_forceSeasonOff()
 *   FallingLeaves_forceWind(kph, deg)      -> pretend the climate wind (same angle convention as ClimateManager)
 *   FallingLeaves_forceWindOff()
 *   FallingLeaves_density(x)               -> leaf fall multiplier (0..20)
 *   FallingLeaves_clear()                  -> remove every leaf
 *   FallingLeaves_dropLeaves(x, y, n)      -> release n leaves 8 m above (x, y) (tests: roofs)
 *   FallingLeaves_ageLeaves(hours)         -> age the lying leaves by game hours now (tests: rot, browning)
 *   FallingLeaves_save()                   -> write the lying leaves to the client cache and wait (Lua OnSave)
 *   FallingLeaves_clearCache()             -> delete this world's cache files and generate the window again
 *   FallingLeaves_warmLeaves(n)            -> leaves a size-4 tree sheds over an autumn in the warm start (default 6000)
 *   FallingLeaves_leavesAt(x, y, z)        -> leaves lying on a world tile of floor plane z (-1 outside the window)
 *   FallingLeaves_rake(x, y, z, r)         -> one rake stroke: tiles within r into a pile on (x, y) (FallingLeaves_Rake.lua)
 *   FallingLeaves_sandbox(fs, rake, rot, fall) -> sandbox values (FallingLeaves_Sandbox.lua)
 *   FallingLeaves_options(max, lying, roofs)   -> mod options (FallingLeaves_Options.lua)
 *   FallingLeaves_footstepLeaves(n)        -> leaves on a tile from which steps sound like leaves (default 48)
 *   FallingLeaves_footstepProbe()          -> player 1's FootstepMaterial2 as FMOD gets it (tests)
 * </pre>
 * Lua needs the parentheses: {@code FallingLeaves_status} alone is a syntax error in the console.
 */
public final class LuaApi {
    public LuaApi() {}

    /** Logs and returns the status line: on request from the console, and once per world (FallingLeaves_Status.lua). */
    @LuaMethod(name = "FallingLeaves_status", global = true)
    public static String status() {
        String s = statusLine();
        FallingLeaves.log(s);
        return s;
    }

    @LuaMethod(name = "FallingLeaves_verbose", global = true)
    public static String verbose(boolean on) {
        FallingLeaves.verbose = on;
        return statusLine();
    }

    @LuaMethod(name = "FallingLeaves_setEnabled", global = true)
    public static String setEnabled(boolean on) {
        FallingLeaves.enabled = on;
        return statusLine();
    }

    /** Called by Lua once per game frame; never throws. */
    @LuaMethod(name = "FallingLeaves_frame", global = true)
    public static void frame() {
        FallingLeaves.frame();
    }

    @LuaMethod(name = "FallingLeaves_overlay", global = true)
    public static String overlay(boolean on) {
        Overlay.mode = on ? Overlay.TEXT | Overlay.WIND | Overlay.OBSTACLES | Overlay.POINTS : 0;
        return "overlay mode " + Overlay.mode;
    }

    @LuaMethod(name = "FallingLeaves_render", global = true)
    public static String render(boolean on) {
        LeafRender.enabled = on;
        return "render " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_lyingLeaves", global = true)
    public static String lyingLeaves(boolean on) {
        LeafRender.lying = on;
        return "lying leaves " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_carpets", global = true)
    public static String carpets(boolean on) {
        LeafRender.carpetsOn = on;
        LeafRender.rebakeAll = true;
        return "carpets " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_leafSize", global = true)
    public static String leafSize(double m) {
        LeafRender.leafSize = (float) Math.max(0.02, Math.min(1.0, m));
        LeafRender.rebakeAll = true;
        return "leaf size " + LeafRender.leafSize + " m";
    }

    @LuaMethod(name = "FallingLeaves_depthBias", global = true)
    public static String depthBias(double x) {
        LeafRender.depthBias = (float) Math.max(-0.01, Math.min(0.01, x));
        return "depth bias " + LeafRender.depthBias;
    }

    @LuaMethod(name = "FallingLeaves_overlayMode", global = true)
    public static String overlayMode(double mode) {
        Overlay.mode = Math.max(0, Math.min(15, (int) mode));
        return "overlay mode " + Overlay.mode;
    }

    @LuaMethod(name = "FallingLeaves_overlayText", global = true)
    public static String overlayText() {
        return FallingLeaves.active() ? Overlay.text() : "";
    }

    @LuaMethod(name = "FallingLeaves_stats", global = true)
    public static String stats() {
        return FallingLeaves.stats();
    }

    /** Leaves per subcell near walls/fences/curbs ÷ elsewhere on open ground (> 1: they gather at edges). */
    @LuaMethod(name = "FallingLeaves_edgeRatio", global = true)
    public static String edgeRatio() {
        return FallingLeaves.edgeRatio();
    }

    @LuaMethod(name = "FallingLeaves_forceSeason", global = true)
    public static String forceSeason(double season, double progress) {
        Region.forcedSeason = (int) season;
        Region.forcedProgress = (float) Math.max(0.0, Math.min(1.0, progress));
        Region.seasonForced = true;
        return "season forced to " + Region.forcedSeason + " at " + Region.forcedProgress;
    }

    @LuaMethod(name = "FallingLeaves_forceSeasonOff", global = true)
    public static String forceSeasonOff() {
        Region.seasonForced = false;
        return "season from the game";
    }

    @LuaMethod(name = "FallingLeaves_forceWind", global = true)
    public static String forceWind(double kph, double angleDeg) {
        Region.forcedKph = (float) Math.max(0.0, Math.min(200.0, kph));
        Region.forcedAngle = (float) angleDeg;
        Region.windForced = true;
        return "wind forced to " + Region.forcedKph + " km/h at " + Region.forcedAngle + " deg";
    }

    @LuaMethod(name = "FallingLeaves_forceWindOff", global = true)
    public static String forceWindOff() {
        Region.windForced = false;
        return "wind from the climate";
    }

    @LuaMethod(name = "FallingLeaves_density", global = true)
    public static String density(double x) {
        Region.density = (float) Math.max(0.0, Math.min(20.0, x));
        return "density x" + Region.density;
    }

    @LuaMethod(name = "FallingLeaves_dropLeaves", global = true)
    public static String dropLeaves(double x, double y, double n) {
        Region r = FallingLeaves.region();
        if (r == null) return "no region";
        int k = r.dropLeaves((float) x, (float) y, (int) Math.max(0, Math.min(5000, n)));
        return "dropped " + k;
    }

    @LuaMethod(name = "FallingLeaves_ageLeaves", global = true)
    public static String ageLeaves(double hours) {
        Region.extraAgeHours += (float) Math.max(0.0, Math.min(24.0 * 365, hours));
        return "aging by " + Region.extraAgeHours + " h";
    }

    @LuaMethod(name = "FallingLeaves_save", global = true)
    public static String save() {
        return FallingLeaves.saveCache();
    }

    @LuaMethod(name = "FallingLeaves_clearCache", global = true)
    public static String clearCache() {
        Region.clearCacheRequest = true;
        return "leaf cache cleared at the next frame";
    }

    @LuaMethod(name = "FallingLeaves_warmLeaves", global = true)
    public static String warmLeaves(double n) {
        Region.warmPerTree = (int) Math.max(0.0, Math.min(100000.0, n));
        return "warm start: " + Region.warmPerTree + " leaves per size-4 tree and autumn";
    }

    /** Leaves lying on world tile (x, y) on floor plane z (0 ground, 1–2 flat roofs); −1 outside the leaf window. */
    @LuaMethod(name = "FallingLeaves_leavesAt", global = true)
    public static double leavesAt(double x, double y, double z) {
        Region r = FallingLeaves.region();
        if (r == null || !FallingLeaves.active()) return -1;
        try {
            return r.leavesOnTile((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        } catch (Throwable t) {
            FallingLeaves.fail("leavesAt", t);
            return -1;
        }
    }

    /** One rake stroke: leaves on the tiles within r of (x, y, z) go into a pile on (x, y). Returns leaves moved. */
    @LuaMethod(name = "FallingLeaves_rake", global = true)
    public static double rake(double x, double y, double z, double r) {
        try {
            return Gameplay.rake((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), (int) r);
        } catch (Throwable t) {
            FallingLeaves.fail("rake", t);
            return 0;
        }
    }

    /** Sandbox values (FallingLeaves_Sandbox.lua): footsteps, raking, rot speed multiplier, leaf fall multiplier. */
    @LuaMethod(name = "FallingLeaves_sandbox", global = true)
    public static String sandbox(boolean footsteps, boolean raking, double rotSpeed, double leafFall) {
        Gameplay.footsteps = footsteps;
        Gameplay.raking = raking;
        Region.rotSpeed = (float) Math.max(0.0, Math.min(10.0, rotSpeed));
        Region.serverDensity = (float) Math.max(0.0, Math.min(5.0, leafFall));
        return "sandbox footsteps=" + footsteps + " raking=" + raking + " rot x" + Region.rotSpeed + " fall x" + Region.serverDensity;
    }

    /** The first player's FootstepMaterial2 value as FMOD gets it (5 = leaves, 0 = none); for tests. */
    @LuaMethod(name = "FallingLeaves_footstepProbe", global = true)
    public static double footstepProbe() {
        try {
            return Gameplay.probeFootstep();
        } catch (Throwable t) {
            FallingLeaves.warn("footstep probe failed: " + t);
            return -1;
        }
    }

    /** Leaves on a tile from which footsteps sound like leaves (default 48). */
    @LuaMethod(name = "FallingLeaves_footstepLeaves", global = true)
    public static String footstepLeaves(double n) {
        Gameplay.footstepLeaves = (int) Math.max(1.0, Math.min(10000.0, n));
        return "footsteps on leaves from " + Gameplay.footstepLeaves + " leaves per tile";
    }

    /**
     * Mod options (FallingLeaves_Options.lua): particle cap (100..3000), lying leaves on the ground, on roofs.
     * The leaf fall multiplier stays {@link #density}.
     */
    @LuaMethod(name = "FallingLeaves_options", global = true)
    public static String options(double maxLeaves, boolean lying, boolean roofs) {
        Region.maxMoving = (int) Math.max(100.0, Math.min(3000.0, maxLeaves));
        LeafRender.lying = lying;
        LeafRender.roofs = roofs;
        LeafRender.rebakeAll = true;
        return "options maxLeaves=" + Region.maxMoving + " lying=" + lying + " roofs=" + roofs;
    }

    @LuaMethod(name = "FallingLeaves_clear", global = true)
    public static String clear() {
        FallingLeaves.clearLeaves();
        return "leaves cleared";
    }

    /** The status line, not printed: setters return it to the Lua caller. */
    static String statusLine() {
        return "FallingLeaves " + FallingLeaves.VERSION + " enabled=" + FallingLeaves.enabled + " failed=" + FallingLeaves.failed
                + (FallingLeaves.failed ? "@" + FallingLeaves.failedWhere : "") + " verbose=" + FallingLeaves.verbose
                + " format=" + pzmod.fallingleaves.core.LeafCore.FORMAT_VERSION;
    }
}
