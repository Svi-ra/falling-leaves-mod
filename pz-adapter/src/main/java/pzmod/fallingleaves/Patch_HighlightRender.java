package pzmod.fallingleaves;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * {@code public void FBORenderObjectHighlight.render(int playerIndex)} — FBORenderObjectHighlight.java:109 (42.23), the
 * only {@code render} of the class; {@code @Argument(0) int} pins it. Called once per player per frame from
 * {@code FBORenderCell.performRenderTiles} (FBORenderCell.java:1066): after the opaque world and the items, before the
 * per-level translucent pass where the trees are drawn (RECON §1, DECISIONS D10). No other Java mod in the Workshop
 * patches this class (RECON §8). Exit hook: our leaves go in after vanilla's highlights.
 */
@Patch(className = "zombie.iso.fboRenderChunk.FBORenderObjectHighlight", methodName = "render")
public final class Patch_HighlightRender {
    private Patch_HighlightRender() {}

    @Patch.OnExit
    public static void exit(@Patch.Argument(0) int playerIndex) {
        Hooks.onHighlightRender(playerIndex);
    }
}
