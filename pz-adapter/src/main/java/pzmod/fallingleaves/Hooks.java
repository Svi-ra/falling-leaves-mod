package pzmod.fallingleaves;

/**
 * Entry points of the ZombieBuddy advice. The advice body is inlined into the game class it patches, so everything it
 * calls must be public: a call into a package-private class fails with {@code IllegalAccessError} at run time, even
 * though both sit in the unnamed module of the app loader (seen in game 2026-12-16, DECISIONS D28). Keep this class
 * thin: each method forwards to the package-private implementation.
 */
public final class Hooks {
    private Hooks() {}

    /** Exit of {@code FBORenderObjectHighlight.render(int)} (Patch_HighlightRender). Never throws. */
    public static void onHighlightRender(int playerIndex) {
        LeafRender.onHighlightRender(playerIndex);
    }
}
