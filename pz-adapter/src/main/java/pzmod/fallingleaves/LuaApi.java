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
 *   FallingLeaves_groundDensity(x)         -> leaves drawn per lying leaf (0.1..3, picture only; D49)
 *   FallingLeaves_clear()                  -> remove every leaf
 *   FallingLeaves_dropLeaves(x, y, n)      -> release n leaves 8 m above (x, y) (tests: roofs)
 *   FallingLeaves_ageLeaves(hours)         -> age the lying leaves by game hours now (tests: rot, browning)
 *   FallingLeaves_save()                   -> write the lying leaves to the client cache and wait (Lua OnSave)
 *   FallingLeaves_clearCache()             -> delete this world's cache files and generate the window again
 *   FallingLeaves_warmLeaves(n)            -> leaves a size-4 tree sheds over an autumn in the warm start (default 6000)
 *   FallingLeaves_leavesAt(x, y, z)        -> leaves lying on a world tile of floor plane z (-1 outside the window)
 *   FallingLeaves_rake(x0, y0, x1, y1, z, dx, dy) -> rake tiles [x0..x1]×[y0..y1] into a pile on (dx, dy) (FallingLeaves_Rake.lua)
 *   FallingLeaves_lastRake()               -> leaves, apex (m) and subcells of the last pile
 *   FallingLeaves_pileMesh(bool)           -> thick layers and piles as a mesh (default on)
 *   FallingLeaves_canPile(x, y, z)         -> a pile can go on this tile (rake cursor)
 *   FallingLeaves_sackLeaves()             -> leaves in one sack (D35)
 *   FallingLeaves_leavesAround(x, y, z)    -> leaves on the 3×3 tiles around
 *   FallingLeaves_sackColours(x, y, z)     -> colours a sack filled here would hold
 *   FallingLeaves_takeLeaves(x, y, z, n)   -> fill a sack: take n leaves around, thickest first
 *   FallingLeaves_dropLeaves(x, y, z, n, colours) -> empty a sack into a pile on this tile
 *   FallingLeaves_pileRadius(n)            -> radius (m) of the pile n leaves make in the open (rake cursor)
 *   FallingLeaves_sandbox(fs, rake, rot, fall) -> sandbox values (FallingLeaves_Sandbox.lua)
 *   FallingLeaves_options(max, lying, roofs)   -> mod options (FallingLeaves_Options.lua)
 *   FallingLeaves_footstepLeaves(n)        -> leaves on a tile from which steps sound like leaves (default 48)
 *   FallingLeaves_footstepProbe()          -> player 1's FootstepMaterial2 as FMOD gets it (tests)
 *   FallingLeaves_stress(n)                -> keep n leaves in the air around player 1 (benchmark; 0 = off)
 *   FallingLeaves_lod(bool)                -> level of detail by zoom: off-screen trees and leaves over the cap land directly (default on)
 *   FallingLeaves_wake(bool)               -> moving vehicles drag air and leaves along (default on)
 *   FallingLeaves_cameraFix(bool)          -> leaves follow the ground's sub-pixel correction (default on; D41)
 *   FallingLeaves_perf()                   -> main-thread ms, avg and max over 60 frames, wind step, longest refresh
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

    /**
     * One rake stroke (D34): leaves on tiles [x0, x1] × [y0, y1] of plane z into a pile on (dx, dy). At most 5 × 5
     * tiles, the pile at most 3 tiles outside them. Returns leaves moved.
     */
    @LuaMethod(name = "FallingLeaves_rake", global = true)
    public static double rake(double x0, double y0, double x1, double y1, double z, double dx, double dy) {
        try {
            return Gameplay.rake((int) Math.floor(x0), (int) Math.floor(y0), (int) Math.floor(x1), (int) Math.floor(y1),
                    (int) Math.floor(z), (int) Math.floor(dx), (int) Math.floor(dy));
        } catch (Throwable t) {
            FallingLeaves.fail("rake", t);
            return 0;
        }
    }

    /** Leaves in one sack (FallingLeaves_Sacks.lua). */
    @LuaMethod(name = "FallingLeaves_sackLeaves", global = true)
    public static double sackLeaves() {
        return Gameplay.SACK_LEAVES;
    }

    /** Leaves of plane z on the 3 × 3 tiles around (x, y); −1 outside the leaf window. */
    @LuaMethod(name = "FallingLeaves_leavesAround", global = true)
    public static double leavesAround(double x, double y, double z) {
        try {
            return Gameplay.leavesAround((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        } catch (Throwable t) {
            FallingLeaves.fail("sacks", t);
            return -1;
        }
    }

    /** Colours a sack filled at (x, y, z) would hold, "kind:count;...|wet" (stored in the sack's modData). */
    @LuaMethod(name = "FallingLeaves_sackColours", global = true)
    public static String sackColours(double x, double y, double z) {
        try {
            return Gameplay.sackColours((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        } catch (Throwable t) {
            FallingLeaves.fail("sacks", t);
            return "";
        }
    }

    /** Takes up to n leaves from around (x, y, z), thickest first. Returns leaves taken. */
    @LuaMethod(name = "FallingLeaves_takeLeaves", global = true)
    public static double takeLeaves(double x, double y, double z, double n) {
        try {
            return Gameplay.takeLeaves((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), (int) n);
        } catch (Throwable t) {
            FallingLeaves.fail("sacks", t);
            return 0;
        }
    }

    /** Lays n leaves of the given colours as a pile on (x, y, z). Returns leaves laid. */
    @LuaMethod(name = "FallingLeaves_dropLeaves", global = true)
    public static double dropLeaves(double x, double y, double z, double n, String colours) {
        try {
            return Gameplay.dropLeaves((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), (int) n, colours);
        } catch (Throwable t) {
            FallingLeaves.fail("sacks", t);
            return 0;
        }
    }

    /** True where a pile can go on world tile (x, y) of plane z (rake cursor). */
    @LuaMethod(name = "FallingLeaves_canPile", global = true)
    public static boolean canPile(double x, double y, double z) {
        Region r = FallingLeaves.region();
        if (r == null || !FallingLeaves.active()) return false;
        try {
            return r.pileCentre((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)) >= 0;
        } catch (Throwable t) {
            FallingLeaves.fail("canPile", t);
            return false;
        }
    }

    /** Radius in metres of the pile n leaves make on open ground (rake cursor preview). */
    @LuaMethod(name = "FallingLeaves_pileRadius", global = true)
    public static double pileRadius(double n) {
        Region r = FallingLeaves.region();
        return r == null ? 0 : r.pileRadius((long) Math.max(0.0, n));
    }

    /** Thick layers and raked piles drawn as a mesh (default on; off = flat carpet only). */
    @LuaMethod(name = "FallingLeaves_pileMesh", global = true)
    public static String pileMesh(boolean on) {
        LeafRender.piles = on;
        return "pile mesh " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_lastRake", global = true)
    public static String lastRake() {
        Region r = FallingLeaves.region();
        if (r == null) return "no region";
        return "leaves=" + r.lastRakeLeaves + " apex=" + r.lastRakeApex + " cells=" + r.lastRakeCells;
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

    /** Mod option: how densely the lying leaves are drawn (D49). */
    @LuaMethod(name = "FallingLeaves_groundDensity", global = true)
    public static String groundDensity(double x) {
        Carpets.density = Double.isNaN(x) ? 1f : (float) Math.max(Carpets.DENSITY_MIN, Math.min(Carpets.DENSITY_MAX, x));
        LeafRender.rebakeAll = true;
        return "ground density x" + Carpets.density;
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

    @LuaMethod(name = "FallingLeaves_stress", global = true)
    public static String stress(double n) {
        Region.stress = (int) Math.max(0, Math.min(3000, n));
        return Region.stress == 0 ? "stress off" : "stress: keeping " + Region.stress + " leaves in the air";
    }

    @LuaMethod(name = "FallingLeaves_lod", global = true)
    public static String lod(boolean on) {
        Region.lodOn = on;
        return "lod " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_wake", global = true)
    public static String wake(boolean on) {
        Region.wakeOn = on;
        return "vehicle wakes " + (on ? "on" : "off");
    }

    @LuaMethod(name = "FallingLeaves_cameraFix", global = true)
    public static String cameraFix(boolean on) {
        LeafRender.cameraFix = on;
        return "camera fix " + (on ? "on" : "off") + String.format(java.util.Locale.ROOT, " %.3f %.3f px", LeafRender.fixX, LeafRender.fixY);
    }

    @LuaMethod(name = "FallingLeaves_perf", global = true)
    public static String perf() {
        return Perf.report(FallingLeaves.region());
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
                + " format=" + pzmod.fallingleaves.core.LeafCore.FORMAT_VERSION
                + " hooks=render:" + LeafRender.hookCalls + ",footsteps:" + Gameplay.footstepCalls;
    }
}
