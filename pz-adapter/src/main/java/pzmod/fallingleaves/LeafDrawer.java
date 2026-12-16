package pzmod.fallingleaves;

import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import zombie.core.Core;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.opengl.VBORenderer;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.core.textures.TextureID;

/**
 * All leaves of one frame for one player (DECISIONS D9, D28, D29): filled on the main thread by {@link LeafRender},
 * drawn on the render thread in three steps.
 * <ol>
 * <li><b>Bake</b> (if any): the frame's carpet bakes into the atlas FBO, as {@code DeadBodyAtlas.toBodyAtlas}
 *     (DeadBodyAtlas.java:466): viewport pushed, own y-up orthographic projection over the atlas, scissor and clear per
 *     slot, then {@code endDrawing} rebinds the frame buffer that was bound. Premultiplied alpha
 *     ({@code glBlendFuncSeparate(SRC_ALPHA, 1−SRC_ALPHA, ONE, 1−SRC_ALPHA)}): the slot holds leaves over nothing.</li>
 * <li><b>Carpet</b>: one quad per square of each baked tile, vertex light per corner, premultiplied blending, depth
 *     test without depth writes (the carpet is a floor decal; leaves drawn after it must not lose to its edges).</li>
 * <li><b>Piles</b> (D34): thick layers as a heightfield, one quad per subcell, textured with the same carpet atlas
 *     (top-down), shaded by slope; depth test and depth writes — a pile is a solid that hides what is behind it.</li>
 * <li><b>Leaves</b>: live lying and moving leaves, one quad each, depth test {@code GL_LEQUAL} with depth writes, like
 *     the trees ({@code FBORenderTrees.renderTree}), so the translucent pass drawn after us occludes correctly.</li>
 * </ol>
 * Steps 2–3 use an orthographic projection over the world pixels of the player's view — the world pass's own
 * ({@code Core.DoStartFrameStuffInternal}, Core.java:2045: {@code setOrtho2D(0, w·zoom, h·zoom, 0)}) with near −1 /
 * far +1, so vertex z carries the game depth ({@link LeafQuad#vertexZ}). Pooled: {@link #postRender} hands it back.
 */
final class LeafDrawer extends TextureDraw.GenericDrawer {
    /** GL_QUADS, as FBORenderTrees.renderTexture. */
    private static final int MODE_QUADS = 7;
    private static final int GL_LINEAR = 9729;
    static final int MAX_JOBS = 8;

    final int capacity;
    /** per quad: 4 × (x, y, z) screen + vertex z. */
    final float[] pos;
    /** per quad: u0, v0, u1, v1 of the atlas cell (top-left, bottom-right). */
    final float[] uv;
    /** per quad: r, g, b, a. */
    final float[] rgba;
    int count;
    TextureID texture;
    float width;
    float height;

    // carpet tiles: one quad per square
    final int tileCapacity;
    /** per quad: 4 × (x, y, vertex z). */
    final float[] tilePos;
    /** per quad: 4 × (u, v). */
    final float[] tileUv;
    /** per quad: 4 × (r, g, b). */
    final float[] tileRgb;
    int tileCount;
    TextureID atlasTexture;

    // pile meshes: one quad per subcell, same layout as the carpet quads
    final int meshCapacity;
    final float[] meshPos;
    final float[] meshUv;
    final float[] meshRgb;
    int meshCount;

    // bake jobs: quads in atlas pixels, one scissored slot per job
    final int bakeCapacity;
    /** per quad: 4 × (x, y). */
    final float[] bakePos;
    /** per quad: u0, v0, u1, v1. */
    final float[] bakeUv;
    int bakeCount;
    final int[] jobX = new int[MAX_JOBS], jobY = new int[MAX_JOBS], jobSize = new int[MAX_JOBS];
    final int[] jobStart = new int[MAX_JOBS], jobEnd = new int[MAX_JOBS];
    int jobs;
    boolean clearAtlas;
    TextureFBO fbo;

    LeafDrawer(int capacity, int tileCapacity, int bakeCapacity, int meshCapacity) {
        this.capacity = capacity;
        pos = new float[capacity * 12];
        uv = new float[capacity * 4];
        rgba = new float[capacity * 4];
        this.tileCapacity = tileCapacity;
        tilePos = new float[tileCapacity * 12];
        tileUv = new float[tileCapacity * 8];
        tileRgb = new float[tileCapacity * 12];
        this.meshCapacity = meshCapacity;
        meshPos = new float[meshCapacity * 12];
        meshUv = new float[meshCapacity * 8];
        meshRgb = new float[meshCapacity * 12];
        this.bakeCapacity = bakeCapacity;
        bakePos = new float[bakeCapacity * 8];
        bakeUv = new float[bakeCapacity * 4];
    }

    void reset() {
        count = tileCount = meshCount = bakeCount = jobs = 0;
        clearAtlas = false;
        fbo = null;
    }

    @Override
    public void render() {
        if (FallingLeaves.failed) return;
        if (jobs > 0 && fbo != null && texture != null) {
            try {
                bake();
            } catch (Throwable e) {
                LeafRender.carpetFailed("carpet bake", e);
            } finally {
                GLStateRenderThread.restore();
            }
        }
        if (count == 0 && tileCount == 0 && meshCount == 0) return;
        Core core = Core.getInstance();
        boolean pushed = false;
        try {
            Matrix4f prj = core.projectionMatrixStack.alloc();
            prj.setOrtho(0f, width, height, 0f, -1f, 1f);
            core.projectionMatrixStack.push(prj);
            Matrix4f mv = core.modelViewMatrixStack.alloc();
            mv.identity();
            core.modelViewMatrixStack.push(mv);
            pushed = true;
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glEnable(GL11.GL_BLEND);
            VBORenderer vb = VBORenderer.getInstance();

            if (tileCount > 0 && atlasTexture != null) {
                GL11.glDepthMask(false);
                GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                vb.startRun(vb.formatPositionColorUv);
                vb.setMode(MODE_QUADS);
                vb.setTextureID(atlasTexture);
                vb.setMinMagFilters(GL_LINEAR, GL_LINEAR);
                vb.setDepthTest(true);
                vb.setUserDepth(0f);
                float[] p = tilePos, t = tileUv, c = tileRgb;
                for (int q = 0; q < tileCount; q++) {
                    vb.reserve(4);
                    for (int k = 0; k < 4; k++) {
                        int o = q * 12 + k * 3, u = q * 8 + k * 2;
                        vb.addElement(p[o], p[o + 1], p[o + 2], t[u], t[u + 1], c[o], c[o + 1], c[o + 2], 1f);
                    }
                }
                vb.endRun();
                vb.flush();
            }

            if (meshCount > 0 && atlasTexture != null) {
                GL11.glDepthMask(true);
                GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
                vb.startRun(vb.formatPositionColorUv);
                vb.setMode(MODE_QUADS);
                vb.setTextureID(atlasTexture);
                vb.setMinMagFilters(GL_LINEAR, GL_LINEAR);
                vb.setDepthTest(true);
                vb.setUserDepth(0f);
                float[] p = meshPos, t = meshUv, c = meshRgb;
                for (int q = 0; q < meshCount; q++) {
                    vb.reserve(4);
                    for (int k = 0; k < 4; k++) {
                        int o = q * 12 + k * 3, u = q * 8 + k * 2;
                        vb.addElement(p[o], p[o + 1], p[o + 2], t[u], t[u + 1], c[o], c[o + 1], c[o + 2], 1f);
                    }
                }
                vb.endRun();
                vb.flush();
            }

            if (count > 0 && texture != null) {
                GL11.glDepthMask(true);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                vb.startRun(vb.formatPositionColorUv);
                vb.setMode(MODE_QUADS);
                vb.setTextureID(texture);
                vb.setMinMagFilters(GL_LINEAR, GL_LINEAR);
                vb.setDepthTest(true);
                vb.setUserDepth(0f);
                float[] p = pos, t = uv, c = rgba;
                for (int q = 0; q < count; q++) {
                    int o = q * 12, k = q * 4;
                    float u0 = t[k], v0 = t[k + 1], u1 = t[k + 2], v1 = t[k + 3];
                    vb.addQuad(p[o], p[o + 1], p[o + 2], u0, v0,
                            p[o + 3], p[o + 4], p[o + 5], u1, v0,
                            p[o + 6], p[o + 7], p[o + 8], u1, v1,
                            p[o + 9], p[o + 10], p[o + 11], u0, v1,
                            c[k], c[k + 1], c[k + 2], c[k + 3]);
                }
                vb.endRun();
                vb.flush();
            }
        } catch (Throwable e) {
            FallingLeaves.fail("leaf drawer", e);
        } finally {
            if (pushed) {
                core.modelViewMatrixStack.pop();
                core.projectionMatrixStack.pop();
            }
            GLStateRenderThread.restore();
        }
    }

    /** Step 1: the bakes of this frame into the carpet atlas. */
    private void bake() {
        Core core = Core.getInstance();
        int size = CarpetAtlas.SIZE;
        GL11.glPushAttrib(GL11.GL_VIEWPORT_BIT | GL11.GL_SCISSOR_BIT);
        fbo.startDrawing();
        boolean pushed = false;
        try {
            GL11.glViewport(0, 0, size, size);
            Matrix4f prj = core.projectionMatrixStack.alloc();
            prj.setOrtho(0f, size, 0f, size, -1f, 1f);
            core.projectionMatrixStack.push(prj);
            Matrix4f mv = core.modelViewMatrixStack.alloc();
            mv.identity();
            core.modelViewMatrixStack.push(mv);
            pushed = true;
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glClearColor(0f, 0f, 0f, 0f);
            if (clearAtlas) {
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            }
            GL11.glEnable(GL11.GL_SCISSOR_TEST);
            VBORenderer vb = VBORenderer.getInstance();
            float[] p = bakePos, t = bakeUv;
            for (int j = 0; j < jobs; j++) {
                GL11.glScissor(jobX[j], jobY[j], jobSize[j], jobSize[j]);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                if (jobEnd[j] <= jobStart[j]) continue;
                vb.startRun(vb.formatPositionColorUv);
                vb.setMode(MODE_QUADS);
                vb.setTextureID(texture);
                vb.setMinMagFilters(GL_LINEAR, GL_LINEAR);
                vb.setDepthTest(false);
                vb.setUserDepth(0f);
                for (int q = jobStart[j]; q < jobEnd[j]; q++) {
                    int o = q * 8, k = q * 4;
                    float u0 = t[k], v0 = t[k + 1], u1 = t[k + 2], v1 = t[k + 3];
                    vb.addQuad(p[o], p[o + 1], 0f, u0, v0,
                            p[o + 2], p[o + 3], 0f, u1, v0,
                            p[o + 4], p[o + 5], 0f, u1, v1,
                            p[o + 6], p[o + 7], 0f, u0, v1,
                            1f, 1f, 1f, 1f);
                }
                vb.endRun();
                vb.flush();
            }
        } finally {
            GL11.glClearColor(0f, 0f, 0f, 1f);
            if (pushed) {
                core.modelViewMatrixStack.pop();
                core.projectionMatrixStack.pop();
            }
            fbo.endDrawing();
            GL11.glPopAttrib();
        }
    }

    @Override
    public void postRender() {
        reset();
        LeafRender.release(this);
    }
}
