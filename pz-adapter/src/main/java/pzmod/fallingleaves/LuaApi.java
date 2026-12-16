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
 *   FallingLeaves_overlay(bool)            -> all debug views on / back to leaves only
 *   FallingLeaves_overlayMode(n)           -> bitmask: 1 text, 2 wind arrows, 4 obstacles, 8 leaves (default 8)
 *   FallingLeaves_overlayText()            -> the overlay's text lines ("" when the text view is off)
 *   FallingLeaves_stats()                  -> one line of counters (for tests)
 *   FallingLeaves_edgeRatio()              -> lying leaves near walls/fences/curbs vs open ground
 *   FallingLeaves_forceSeason(season, p)   -> pretend ErosionSeason season (4 = autumn) at progress p (0..1)
 *   FallingLeaves_forceSeasonOff()
 *   FallingLeaves_forceWind(kph, deg)      -> pretend the climate wind (same angle convention as ClimateManager)
 *   FallingLeaves_forceWindOff()
 *   FallingLeaves_density(x)               -> leaf fall multiplier (0..20)
 *   FallingLeaves_clear()                  -> remove every leaf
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
        Overlay.mode = on ? Overlay.TEXT | Overlay.WIND | Overlay.OBSTACLES | Overlay.POINTS : Overlay.POINTS;
        return "overlay mode " + Overlay.mode;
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
