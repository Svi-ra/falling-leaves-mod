package pzmod.fallingleaves;

import se.krka.kahlua.integration.annotations.LuaMethod;

/**
 * Dev/debug Lua globals (in-game Lua console). ZombieBuddy discovers the class because it has static
 * {@code @LuaMethod(global = true)} methods in our package, and instantiates it through the no-arg constructor.
 * <pre>
 *   FallingLeaves_status()          -> one-line state for bug reports (also printed once per world by Lua)
 *   FallingLeaves_verbose(bool)     -> diagnostic lines in console.txt (off by default: clean console)
 *   FallingLeaves_setEnabled(bool)  -> turn the mod off/on for this session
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

    /** The status line, not printed: setters return it to the Lua caller. */
    static String statusLine() {
        return "FallingLeaves " + FallingLeaves.VERSION + " enabled=" + FallingLeaves.enabled + " failed=" + FallingLeaves.failed
                + (FallingLeaves.failed ? "@" + FallingLeaves.failedWhere : "") + " verbose=" + FallingLeaves.verbose
                + " format=" + pzmod.fallingleaves.core.LeafCore.FORMAT_VERSION;
    }
}
