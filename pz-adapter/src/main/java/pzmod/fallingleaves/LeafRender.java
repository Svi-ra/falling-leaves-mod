package pzmod.fallingleaves;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import zombie.SandboxOptions;
import zombie.ZomboidFileSystem;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureFBO;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoDepthHelper;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;
import zombie.iso.PlayerCamera;
import zombie.iso.fboRenderChunk.FBORenderSnow;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.leaf.LeafParticles;
import pzmod.fallingleaves.core.leaf.LeafSim;

/**
 * Leaf renderer (plan §3.9, DECISIONS D9, D10, D28, D29): fills a {@link LeafDrawer} on the main thread from the
 * {@code FBORenderObjectHighlight.render(int)} exit hook — once per player per frame, after the opaque world and the
 * items, before the translucent pass with the trees — and queues it with {@code SpriteRenderer.drawGeneric}.
 * <ul>
 * <li>Moving leaves: one quad each, the plate turned by the simulation's pitch and azimuth ({@link LeafQuad}).</li>
 * <li>Lying leaves: the baked carpet ({@link Carpets}) — per visible 4 m tile and floor plane one quad per square from
 *     the carpet atlas, a few tiles (re)baked per frame — plus the live layer: leaves no visible tile has baked yet,
 *     one flat quad each at exactly the place the bake will put them.</li>
 * </ul>
 * Colour: the atlas stage from the leaf's colour byte, light from the square's vertex lights
 * ({@code IsoGridSquare.getVertLight}, corner 0 = (x, y), 1 = (x+1, y), 2 = (x+1, y+1), 3 = (x, y+1), RECON §2),
 * darker edge-on and when wet.
 */
final class LeafRender {
    static final String TEXTURE = "media/fallingleaves/leaves.png";
    static final String MANIFEST = "media/fallingleaves/leaves.json";
    static final int MAX_QUADS = 8000;
    /** Live lying-leaf quads at most per frame (before the bakes catch up). */
    static final int MAX_LYING = 4000;
    /** Carpet quads (squares) per frame: 256 tiles of the region × 16 squares. */
    static final int MAX_TILE_QUADS = 4096;
    /** Leaves baked per frame at most. */
    static final int MAX_BAKE_QUADS = 6000;
    static final int BAKES_PER_FRAME = 3;
    /** Pile-mesh quads (subcells) per frame at most (D34). */
    static final int MAX_MESH_QUADS = 6000;
    /** A layer is drawn as a mesh where it stands at least this high, metres (visual, with LeafParams.pileBulk). */
    static final float MESH_MIN_M = 0.04f;
    /**
     * Light direction for pile shading (world x, y, z): from the viewer's left (+y, a little −x), 55° up. The camera
     * looks from +x+y, so the slopes it sees are lit and the far ones (hidden anyway) are in shade; light from
     * behind (−x−y, tried first) made the seen side of every pile near black (in game 2026-12-16).
     */
    private static final float SUN_X = -0.1502f, SUN_Y = 0.5507f, SUN_Z = 0.8211f;
    /** Rebake a tile when this many of its leaves are live, or any after {@link #FRESH_S} seconds. */
    static final int LIVE_MAX = 40;
    static final float FRESH_S = 1.5f;
    /** Shortest time between two bakes of the same tile, seconds. */
    static final float MIN_REBAKE_S = 0.25f;
    /** Shade of a flat leaf: 0.72 + 0.28 × facing, facing = 0.5 seen from 30° above. */
    static final float FLAT_SHADE = 0.86f;
    /** Light cache: squares around the camera; an entry is read again from the game after {@link #LIGHT_FRAMES}. */
    private static final int LIGHT_N = 128;
    private static final int LIGHT_FRAMES = 6;

    /** Lua toggles and tuning (FallingLeaves_render, _leafSize, _depthBias, _lyingLeaves, _carpets). */
    static volatile boolean enabled = true;
    static volatile boolean lying = true;
    /** Follow the ground's sub-pixel camera correction (D41); off only to compare. */
    static volatile boolean cameraFix = true;
    /** The correction of the last frame, screen pixels. */
    static volatile float fixX, fixY;
    /** Lying leaves on flat roofs (mod option); off = they are simulated but not drawn. */
    static volatile boolean roofs = true;
    /** Thick layers and raked piles as a mesh (D34; Lua FallingLeaves_pileMesh). */
    static volatile boolean piles = true;
    static volatile int lastMesh;
    static volatile float msMesh;
    static volatile boolean carpetsOn = true;
    /** Set from Lua when the look changes (leaf size, carpets toggled): every tile is baked again. */
    static volatile boolean rebakeAll;
    /** Side of the atlas cell in metres; the maple leaf fills ~90 % of it (0.25: readable at zoom 1, PHASE5_TEST). */
    static volatile float leafSize = 0.25f;
    /** Pulled towards the camera so a leaf on the floor wins the depth tie with the floor (≈ 0.1 m of x + y). */
    static volatile float depthBias = 1.5e-4f;

    // statistics for the overlay and FallingLeaves_stats
    static volatile int lastQuads;
    static volatile int lastLying;
    static volatile int lastTiles;
    static volatile int lastBakes;
    static volatile int lastBakeQuads;
    static volatile long totalBakes;
    static volatile int visibleTiles;
    static volatile long hookCalls;
    static volatile float fillMs;
    /** Phases of the lying layer, ms: scan, bake, carpet quads, live layer. */
    static volatile float msScan, msBake, msCarpet, msLive;

    private static final ConcurrentLinkedQueue<LeafDrawer> pool = new ConcurrentLinkedQueue<>();
    private static AtlasManifest manifest;
    private static Texture texture;
    private static boolean loadFailed;

    // carpet atlas
    private static final Carpets carpets = new Carpets();
    private static Texture atlasTexture;
    private static TextureFBO atlasFbo;
    private static boolean atlasClearPending;
    private static volatile boolean carpetFailed;
    private static volatile boolean carpetWarned;
    private static Region lastRegion;
    private static boolean fineLod = true;
    private static float now;
    private static final long T0 = System.nanoTime();
    private static final Carpets.Entry[] visible = new Carpets.Entry[Carpets.TABLE * Carpets.TABLE * Carpets.LEVELS];
    private static final Carpets.Leaf leaf = new Carpets.Leaf();
    private static final Sink sink = new Sink();

    private static final float[] light = new float[3];
    private static final float[] corners = new float[12];
    private static final float[] quad = new float[LeafQuad.STRIDE];
    private static final float[] lightCorners = new float[LIGHT_N * LIGHT_N * 12];
    private static final int[] lightStamp = new int[LIGHT_N * LIGHT_N];
    private static int frameStamp;
    private static final boolean[] lightSnow = new boolean[LIGHT_N * LIGHT_N];
    /** Snow on the ground this frame at all (sandbox option and the cell's snow target), and on the last square read. */
    private static boolean snowOn, lastSnow;
    static volatile int lastSnowHidden;
    private static final int[] lightKeyX = new int[LIGHT_N * LIGHT_N], lightKeyY = new int[LIGHT_N * LIGHT_N];
    private static float depthBase;

    private LeafRender() {}

    /** Hook body (Patch_HighlightRender). Never throws. */
    static void onHighlightRender(int playerIndex) {
        hookCalls++;
        if (!enabled || !FallingLeaves.active()) return;
        try {
            Region r = FallingLeaves.region();
            if (r == null || !load()) return;
            long t0 = System.nanoTime();
            LeafDrawer d = pool.poll();
            if (d == null) d = new LeafDrawer(MAX_QUADS, MAX_TILE_QUADS, MAX_BAKE_QUADS, MAX_MESH_QUADS);
            d.reset();
            fill(r, playerIndex, d);
            fillMs = (System.nanoTime() - t0) / 1e6f;
            Perf.fill(fillMs);
            if (d.count == 0 && d.tileCount == 0 && d.meshCount == 0 && d.jobs == 0) {
                release(d);
                return;
            }
            SpriteRenderer.instance.drawGeneric(d);
        } catch (Throwable t) {
            FallingLeaves.fail("leaf render", t);
        }
    }

    static void release(LeafDrawer d) {
        d.reset();
        if (pool.size() < 8) pool.add(d);
    }

    /** The carpet failed (any thread): from the next frame lying leaves are all drawn live. Logged once. */
    static void carpetFailed(String where, Throwable t) {
        carpetFailed = true;
        if (!carpetWarned) {
            carpetWarned = true;
            FallingLeaves.warn(where + " failed, lying leaves are drawn one by one: " + t);
        }
    }

    /** Lazily loads the atlas and its manifest; false until the texture is ready, and for good after a failure. */
    private static boolean load() {
        if (loadFailed) return false;
        if (manifest == null) {
            try {
                String path = ZomboidFileSystem.instance.getString(MANIFEST);
                File f = path == null ? null : new File(path);
                if (f == null || !f.isFile()) throw new IllegalStateException(MANIFEST + " not found");
                manifest = AtlasManifest.parse(Files.readString(f.toPath(), StandardCharsets.UTF_8));
                texture = Texture.getSharedTexture(TEXTURE);
                if (texture == null) throw new IllegalStateException(TEXTURE + " not found");
                FallingLeaves.debug("atlas " + manifest.size + "px, " + manifest.names.length + " species, cell " + manifest.cell);
            } catch (Throwable t) {
                loadFailed = true;
                FallingLeaves.warn("leaf atlas unavailable, leaves are not drawn: " + t);
                return false;
            }
        }
        return texture.isReady() && texture.getTextureId() != null;
    }

    /**
     * The carpet atlas: a {@link CarpetAtlas#SIZE}² render target, created on the main thread as
     * {@code DeadBodyAtlas.Atlas} does (DeadBodyAtlas.java:617: {@code new Texture(w, h, 16)}, then a
     * {@code TextureFBO}, whose constructor runs on the render context). False while unusable.
     */
    private static boolean carpetReady() {
        if (carpetFailed || !carpetsOn) return false;
        if (atlasFbo == null) {
            try {
                atlasTexture = new Texture(CarpetAtlas.SIZE, CarpetAtlas.SIZE, 16);
                atlasFbo = new TextureFBO(atlasTexture, false);
                atlasClearPending = true;
                carpets.reset();
                FallingLeaves.debug("carpet atlas " + CarpetAtlas.SIZE + "px");
            } catch (Throwable t) {
                carpetFailed("carpet atlas", t);
                return false;
            }
        }
        return atlasTexture.getTextureId() != null;
    }

    private static void fill(Region r, int playerIndex, LeafDrawer d) {
        IsoCamera.FrameState fs = IsoCamera.frameState;
        Core core = Core.getInstance();
        int w = core.getScreenWidth(), h = core.getScreenHeight();
        if (IsoPlayer.numPlayers > 1) w /= 2;
        if (IsoPlayer.numPlayers > 2) h /= 2;
        float zoom = core.getZoom(playerIndex);
        d.width = w * zoom;
        d.height = h * zoom;
        d.texture = texture.getTextureId();
        if (++frameStamp == 0) {
            java.util.Arrays.fill(lightStamp, 0);
            frameStamp = 1;
        }
        now = (System.nanoTime() - T0) / 1e9f;

        // the camera offset is whole pixels; the ground's chunk textures get this sub-pixel correction on top, in
        // screen pixels (FBORenderChunk.java:207), and so must whatever lies on them, or it shakes (D41)
        PlayerCamera camera = IsoCamera.cameras[playerIndex];
        fixX = LeafQuad.groundShift(camera.fixJigglyModelsX, zoom);
        fixY = LeafQuad.groundShift(camera.fixJigglyModelsY, zoom);
        float offX = fs.offX, offY = fs.offY;
        if (cameraFix) {
            offX -= fixX * zoom;
            offY -= fixY * zoom;
        }
        int camX = (int) Math.floor(fs.camCharacterX), camY = (int) Math.floor(fs.camCharacterY);
        // one helper call per frame; the rest is linear (LeafQuad.depthAt)
        depthBase = IsoDepthHelper.getSquareDepthData(camX, camY, camX, camY, 0f).depthStart
                + LeafQuad.DEPTH_PER_M * (camX + camY);
        float margin = 96f;
        float x0 = -margin, x1 = d.width + margin, y0 = -margin, y1 = d.height + margin;
        IsoCell cell = IsoWorld.instance.currentCell;
        boolean snow = cell != null && SandboxOptions.instance.enableSnowOnGround.getValue() && cell.getSnowTarget() > 0;
        if (snow != snowOn) {
            snowOn = snow;
            java.util.Arrays.fill(lightStamp, 0); // snow flags in the cache are stale
        }
        lastSnowHidden = 0;
        AtlasManifest m = manifest;
        float size = leafSize, bias = depthBias;

        LeafSim sim = r.sim;
        LeafParticles L = sim.leaves;
        for (int i = 0, n = L.count(); i < n && d.count < d.capacity; i++) {
            float x = L.x(i), y = L.y(i), z = L.z(i);
            float sx = LeafQuad.screenX(x, y, offX), sy = LeafQuad.screenY(x, y, z, offY);
            if (sx < x0 || sx > x1 || sy < y0 || sy > y1) continue;
            int v = L.variant(i);
            float half = 0.5f * size * (0.8f + 0.4f * ((v * 97) & 255) / 255f);
            cornerLight(cell, x, y, 0, playerIndex);
            light[0] = 0.25f * (corners[0] + corners[3] + corners[6] + corners[9]);
            light[1] = 0.25f * (corners[1] + corners[4] + corners[7] + corners[10]);
            light[2] = 0.25f * (corners[2] + corners[5] + corners[8] + corners[11]);
            emit(d, m, x, y, z, L.theta(i), L.phi(i), Carpets.TURN_COS[v], Carpets.TURN_SIN[v], half, L.species(i), L.kind(i), v,
                    L.wetness(i), offX, offY, bias);
        }
        int moving = d.count;
        lastTiles = lastBakes = lastBakeQuads = lastMesh = 0;
        if (lying) lyingLeaves(d, r, cell, m, playerIndex, fs.camCharacterX, fs.camCharacterY, offX, offY,
                x0, x1, y0, y1, size, bias, zoom);
        lastLying = d.count - moving;
        lastQuads = d.count;
    }

    private static void lyingLeaves(LeafDrawer d, Region r, IsoCell cell, AtlasManifest m, int playerIndex,
                                    float cx, float cy, float offX, float offY, float x0, float x1, float y0,
                                    float y1, float size, float bias, float zoom) {
        LeafSim sim = r.sim;
        DepositGrid g = sim.deposit;
        float ox = sim.originX(), oy = sim.originY();
        Carpets c = carpets;
        if (r != lastRegion || rebakeAll) {
            c.reset();
            atlasClearPending = true;
            lastRegion = r;
            rebakeAll = false;
        }
        boolean bake = carpetReady();
        c.frame++;
        if (zoom < 1.35f) fineLod = true;
        else if (zoom > 1.5f) fineLod = false;
        float wet = r.ground.value();

        long p0 = System.nanoTime();
        // 1. tiles in view: scan the deposit under them (only where its stamps changed)
        int tx0 = (int) Math.floor(ox / Carpets.TILE_M), ty0 = (int) Math.floor(oy / Carpets.TILE_M);
        int nt = Math.min(Carpets.TABLE, (int) Math.ceil(g.width * g.cell / Carpets.TILE_M));
        int nv = 0;
        float lift = 2 * 192f + 64f; // ground up to level 2, plus piles and overhang
        for (int ty = ty0; ty < ty0 + nt; ty++)
            for (int tx = tx0; tx < tx0 + nt; tx++) {
                if (!tileOnScreen(tx, ty, 0f, lift, offX, offY, x0, x1, y0, y1)) continue;
                Carpets.Entry e0 = c.entry(tx, ty, 0);
                Carpets.scan(g, ox, oy, e0);
                int levels = 1 | e0.others;
                for (int lv = 0; lv < Carpets.LEVELS; lv++) {
                    if ((levels & (1 << lv)) == 0) continue;
                    if (!roofs && lv >= 1 && lv != Carpets.LOOSE) continue;
                    Carpets.Entry e = lv == 0 ? e0 : c.entry(tx, ty, lv);
                    if (lv != 0) Carpets.scan(g, ox, oy, e);
                    if (e.shown == 0) {
                        if (e.slot >= 0) c.release(e); // all blown away: nothing to keep
                        continue;
                    }
                    float pz = lv == Carpets.LOOSE ? 0f : lv * 192f;
                    float up = lv == Carpets.LOOSE ? 192f + 64f : 64f;
                    if (!tileOnScreen(tx, ty, pz, up, offX, offY, x0, x1, y0, y1)) continue;
                    e.seenFrame = c.frame;
                    visible[nv++] = e;
                }
            }
        visibleTiles = nv;
        long p1 = System.nanoTime();

        long p2 = p1;
        // 2. bakes: a few tiles per frame, the most needed first
        if (bake) {
            float ctx = cx / Carpets.TILE_M, cty = cy / Carpets.TILE_M;
            for (int b = 0; b < BAKES_PER_FRAME && d.jobs < LeafDrawer.MAX_JOBS; b++) {
                Carpets.Entry best = null;
                float bestScore = 0f;
                for (int i = 0; i < nv; i++) {
                    Carpets.Entry e = visible[i];
                    float s = bakeScore(e, ctx, cty);
                    if (s > bestScore) {
                        bestScore = s;
                        best = e;
                    }
                }
                if (best == null || d.bakeCount + best.shown > d.bakeCapacity) break;
                if (!slotFor(c, best)) {
                    best.bakedAt = now; // no room: do not ask again for a while
                    continue;
                }
                sink.d = d;
                sink.m = m;
                int start = d.bakeCount;
                int q = c.bake(best, g, size, sim.species, sink, m, now);
                if (q < 0) break;
                int j = d.jobs++;
                d.jobX[j] = CarpetAtlas.x(best.slot, best.fine);
                d.jobY[j] = CarpetAtlas.y(best.slot, best.fine);
                d.jobSize[j] = CarpetAtlas.size(best.fine);
                d.jobStart[j] = start;
                d.jobEnd[j] = d.bakeCount;
                lastBakes++;
                lastBakeQuads += q;
                totalBakes++;
            }
            if (d.jobs > 0) {
                d.fbo = atlasFbo;
                d.clearAtlas = atlasClearPending;
                atlasClearPending = false;
            }

            p2 = System.nanoTime();
            // 3. the baked carpet: one quad per touched square
            d.atlasTexture = atlasTexture.getTextureId();
            float shade = FLAT_SHADE * (1f - 0.35f * wet);
            for (int i = 0; i < nv; i++) {
                Carpets.Entry e = visible[i];
                if (!e.baked || e.mask == 0 || e.level == Carpets.LOOSE) continue;
                carpetQuads(d, e, cell, playerIndex, offX, offY, x0, x1, y0, y1, bias, shade);
            }
            long pm = System.nanoTime();
            if (piles) {
                float unit = g.layer * sim.params.pileBulk;
                for (int i = 0; i < nv && d.meshCount < d.meshCapacity; i++) {
                    Carpets.Entry e = visible[i];
                    if (!e.baked || e.slot < 0 || e.level == Carpets.LOOSE) continue;
                    pileMesh(d, g, ox, oy, unit, e, cell, playerIndex, offX, offY, x0, x1, y0, y1, bias, shade);
                }
            }
            lastMesh = d.meshCount;
            msMesh = (System.nanoTime() - pm) / 1e6f;
        }

        long p3 = System.nanoTime();
        // 4. the live layer: leaves some tile in view has not baked yet
        int limit = Math.min(d.capacity, d.count + MAX_LYING);
        Carpets.Leaf lf = leaf;
        for (int i = 0; i < nv && d.count < limit; i++) {
            Carpets.Entry e = visible[i];
            if (e.own == 0 || bake && c.quiet(e)) continue;
            int lightLevel = e.level == Carpets.LOOSE ? 0 : e.level;
            int gb0 = e.wtx * Carpets.BLOCKS, gc0 = e.wty * Carpets.BLOCKS;
            for (int by = 0; by < Carpets.BLOCKS; by++)
                for (int bx = 0; bx < Carpets.BLOCKS; bx++) {
                    int idx = (bx + Carpets.M_LO) + (by + Carpets.M_LO) * Carpets.SPAN;
                    int n = e.cur[idx];
                    if (n == 0) continue;
                    int from;
                    if (!bake) from = 0;
                    else if (bx >= Carpets.M_HI && bx < Carpets.BLOCKS - Carpets.M_LO && by >= Carpets.M_HI
                            && by < Carpets.BLOCKS - Carpets.M_LO)
                        from = e.baked && e.level != Carpets.LOOSE ? e.snap[idx] : 0; // only this tile shows it
                    else from = c.liveFrom(e, gb0 + bx, gc0 + by);
                    if (from >= n) continue;
                    for (int k = from; k < n && d.count < limit; k++) {
                        Carpets.leaf(gb0 + bx, gc0 + by, k, e.base[idx], e.colour[idx] & 0xff, g.layer, size, sim.species, lf);
                        float sx = LeafQuad.screenX(lf.x, lf.y, offX), sy = LeafQuad.screenY(lf.x, lf.y, lf.z, offY);
                        if (sx < x0 || sx > x1 || sy < y0 || sy > y1) continue;
                        bilinearLight(cell, lf.x, lf.y, lightLevel, playerIndex);
                        if (lastSnow) continue;
                        emit(d, m, lf.x, lf.y, lf.z, 0f, 0f, lf.cos, lf.sin, lf.half, lf.species, lf.kind, lf.variant, wet, offX,
                                offY, bias);
                    }
                }
        }
        long p4 = System.nanoTime();
        msScan = (p1 - p0) / 1e6f;
        msBake = (p2 - p1) / 1e6f;
        msCarpet = (p3 - p2) / 1e6f;
        msLive = (p4 - p3) / 1e6f;
    }

    /** How badly a tile in view needs a bake (0: not at all). */
    private static float bakeScore(Carpets.Entry e, float ctx, float cty) {
        if (e.level == Carpets.LOOSE || e.shown == 0) return 0f;
        float dx = e.wtx + 0.5f - ctx, dy = e.wty + 0.5f - cty;
        float near = 100f - Math.min(99f, (float) Math.sqrt(dx * dx + dy * dy));
        if (now - e.bakedAt < MIN_REBAKE_S && now >= e.bakedAt) return 0f;
        if (!e.baked) return 4000f + near;
        if (e.deficit) return 3000f + near;
        if (e.fresh > LIVE_MAX) return 2000f + Math.min(999f, e.fresh);
        if (e.fresh > 0 && now - e.bakedAt > FRESH_S) return 1000f + Math.min(999f, e.fresh);
        if (e.fine != fineLod) return near;
        return 0f;
    }

    /** Gives the tile a slot of the wanted size; evicts tiles out of view, then falls back to coarse or the old slot. */
    private static boolean slotFor(Carpets c, Carpets.Entry e) {
        boolean want = fineLod;
        if (e.slot >= 0 && e.fine == want) return true;
        int s = c.atlas.alloc(want);
        while (s < 0 && c.evictOldest(e)) s = c.atlas.alloc(want);
        if (s < 0 && want) {
            want = false;
            s = c.atlas.alloc(false);
        }
        if (s < 0) return e.slot >= 0; // rebake in place
        if (e.slot >= 0) c.atlas.free(e.slot);
        e.slot = s;
        e.fine = want;
        e.baked = false;
        return true;
    }

    /** One quad per square the tile's bake touches, at the plane, light per corner. */
    private static void carpetQuads(LeafDrawer d, Carpets.Entry e, IsoCell cell, int playerIndex, float offX,
                                    float offY, float x0, float x1, float y0, float y1, float bias, float shade) {
        float tx = e.wtx * Carpets.TILE_M, ty = e.wty * Carpets.TILE_M, z = Carpets.planeZ(e.level);
        int px = CarpetAtlas.x(e.slot, e.fine), py = CarpetAtlas.y(e.slot, e.fine);
        for (int s = 0; s < 16; s++) {
            if ((e.mask & (1 << s)) == 0) continue;
            if (d.tileCount >= d.tileCapacity) return;
            float qx = tx + (s & 3), qy = ty + (s >> 2);
            // diamond: top (qx, qy), right (qx+1, qy), bottom (qx+1, qy+1), left (qx, qy+1)
            float left = LeafQuad.screenX(qx, qy + 1, offX), right = LeafQuad.screenX(qx + 1, qy, offX);
            float top = LeafQuad.screenY(qx, qy, z, offY), bottom = LeafQuad.screenY(qx + 1, qy + 1, z, offY);
            if (right < x0 || left > x1 || bottom < y0 || top - 64f > y1) continue;
            cornerLight(cell, qx, qy, e.level, playerIndex);
            if (lastSnow) {
                lastSnowHidden++;
                continue; // under snow (plan §3.7)
            }
            int q = d.tileCount++;
            for (int k = 0; k < 4; k++) {
                float wx = qx + (k == 1 || k == 2 ? 1 : 0), wy = qy + (k >= 2 ? 1 : 0);
                int o = q * 12 + k * 3, u = q * 8 + k * 2;
                d.tilePos[o] = LeafQuad.screenX(wx, wy, offX);
                d.tilePos[o + 1] = LeafQuad.screenY(wx, wy, z, offY);
                d.tilePos[o + 2] = LeafQuad.vertexZ(LeafQuad.depthAt(depthBase, wx, wy, z) - bias);
                d.tileUv[u] = Carpets.texcoord(wx, tx, px, e.fine);
                d.tileUv[u + 1] = Carpets.texcoord(wy, ty, py, e.fine);
                d.tileRgb[o] = corners[k * 3] * shade;
                d.tileRgb[o + 1] = corners[k * 3 + 1] * shade;
                d.tileRgb[o + 2] = corners[k * 3 + 2] * shade;
            }
            lastTiles++;
        }
    }

    private static final float[] meshH = new float[4];

    /**
     * Pile mesh of one baked carpet tile (D34): every subcell of the tile's plane whose 3 × 3 neighbourhood holds a
     * layer at least {@link #MESH_MIN_M} high (visual, {@code count · layer · pileBulk}) becomes a quad; its corners
     * stand at the mean surface of the subcells around them on the same plane (walls and other planes left out), so
     * the mesh is continuous and runs down to the carpet at its rim, leans on walls and steps with curbs. Texture:
     * the tile's own top-down bake; shade: the square light at each corner × slope towards {@link #SUN_X}.
     */
    private static void pileMesh(LeafDrawer d, DepositGrid g, float ox, float oy, float unit, Carpets.Entry e,
                                 IsoCell cell, int playerIndex, float offX, float offY, float x0, float x1, float y0,
                                 float y1, float bias, float shade) {
        if (e.meshNoneAt == e.scanStamp) return;
        int thick = 0;
        try {
            thick = pileMeshTile(d, g, ox, oy, unit, e, cell, playerIndex, offX, offY, x0, x1, y0, y1, bias, shade);
        } finally {
            e.meshNoneAt = thick == 0 ? e.scanStamp : -1;
        }
    }

    /** Returns the subcells thick enough for the mesh, on screen or not (0: the tile has no pile). */
    private static int pileMeshTile(LeafDrawer d, DepositGrid g, float ox, float oy, float unit, Carpets.Entry e,
                                    IsoCell cell, int playerIndex, float offX, float offY, float x0, float x1, float y0,
                                    float y1, float bias, float shade) {
        int thick = 0;
        float c = g.cell;
        float tx = e.wtx * Carpets.TILE_M, ty = e.wty * Carpets.TILE_M, plane = Carpets.planeZ(e.level);
        int gi0 = Math.round((tx - ox) / c), gj0 = Math.round((ty - oy) / c);
        int n = Math.round(Carpets.TILE_M / c), per = DepositGrid.TILE;
        int minCount = (int) Math.ceil(MESH_MIN_M / unit);
        int px = CarpetAtlas.x(e.slot, e.fine), py = CarpetAtlas.y(e.slot, e.fine);
        for (int bj = 0; bj < n / per; bj++)
            for (int bi = 0; bi < n / per; bi++) {
                // 1 m deposit tiles: skip unless it or a neighbour holds enough leaves for one thick subcell
                int dti = (gi0 + bi * per) / per, dtj = (gj0 + bj * per) / per;
                if (gi0 + bi * per < 0 || gj0 + bj * per < 0) continue;
                boolean any = false;
                for (int nj = -1; nj <= 1 && !any; nj++)
                    for (int ni = -1; ni <= 1 && !any; ni++) {
                        int a = dti + ni, b = dtj + nj;
                        if (a >= 0 && b >= 0 && a < g.tilesX && b < g.tilesY && g.tileCount(a, b) >= minCount) any = true;
                    }
                if (!any) continue;
                for (int jj = 0; jj < per; jj++)
                    for (int ii = 0; ii < per; ii++) {
                        int i = gi0 + bi * per + ii, j = gj0 + bj * per + jj;
                        if (!g.inside(i, j) || !onPlane(g, i, j, e.level)) continue;
                        int peak = 0;
                        for (int nj = -1; nj <= 1; nj++)
                            for (int ni = -1; ni <= 1; ni++)
                                if (g.inside(i + ni, j + nj) && onPlane(g, i + ni, j + nj, e.level))
                                    peak = Math.max(peak, g.count(i + ni, j + nj));
                        if (peak < minCount) continue;
                        thick++;
                        if (d.meshCount >= d.meshCapacity) return thick;
                        float wx0 = ox + i * c, wy0 = oy + j * c;
                        // corners: top (i, j), right (i+1, j), bottom (i+1, j+1), left (i, j+1)
                        for (int k = 0; k < 4; k++) {
                            int vi = i + (k == 1 || k == 2 ? 1 : 0), vj = j + (k >= 2 ? 1 : 0);
                            meshH[k] = cornerHeight(g, vi, vj, e.level, unit);
                        }
                        float sxl = LeafQuad.screenX(wx0, wy0 + c, offX), sxr = LeafQuad.screenX(wx0 + c, wy0, offX);
                        float top = LeafQuad.screenY(wx0, wy0, plane + Math.max(meshH[0], Math.max(meshH[1], Math.max(meshH[2], meshH[3]))), offY);
                        float bottom = LeafQuad.screenY(wx0 + c, wy0 + c, plane, offY);
                        if (sxr < x0 || sxl > x1 || bottom < y0 || top > y1) continue;
                        float dzdx = ((meshH[1] - meshH[0]) + (meshH[2] - meshH[3])) / (2f * c);
                        float dzdy = ((meshH[3] - meshH[0]) + (meshH[2] - meshH[1])) / (2f * c);
                        float inv = 1f / (float) Math.sqrt(dzdx * dzdx + dzdy * dzdy + 1f);
                        float lambert = Math.max(0f, (-dzdx * SUN_X - dzdy * SUN_Y + SUN_Z) * inv);
                        float k0 = Math.min(1.25f, 0.45f + 0.55f * lambert / SUN_Z) * shade;
                        int q = d.meshCount;
                        boolean hidden = false;
                        for (int k = 0; k < 4 && !hidden; k++) {
                            float wx = wx0 + (k == 1 || k == 2 ? c : 0f), wy = wy0 + (k >= 2 ? c : 0f), z = plane + meshH[k];
                            bilinearLight(cell, wx, wy, e.level, playerIndex);
                            if (lastSnow) {
                                hidden = true;
                                break;
                            }
                            int o = q * 12 + k * 3, u = q * 8 + k * 2;
                            d.meshPos[o] = LeafQuad.screenX(wx, wy, offX);
                            d.meshPos[o + 1] = LeafQuad.screenY(wx, wy, z, offY);
                            d.meshPos[o + 2] = LeafQuad.vertexZ(LeafQuad.depthAt(depthBase, wx, wy, z) - bias);
                            d.meshUv[u] = Carpets.texcoord(wx, tx, px, e.fine);
                            d.meshUv[u + 1] = Carpets.texcoord(wy, ty, py, e.fine);
                            d.meshRgb[o] = light[0] * k0;
                            d.meshRgb[o + 1] = light[1] * k0;
                            d.meshRgb[o + 2] = light[2] * k0;
                        }
                        if (!hidden) d.meshCount++;
                    }
            }
        return thick;
    }

    private static boolean onPlane(DepositGrid g, int i, int j, int level) {
        return g.hasFloor(i, j) && Carpets.levelOf(g.base(i, j)) == level;
    }

    /**
     * Height above the plane of grid corner {@code (vi, vj)}: the mean visual surface of the up to four subcells that
     * meet there on that plane — their floor offset (a curb's top, a roof's lift) plus their leaves.
     */
    private static float cornerHeight(DepositGrid g, int vi, int vj, int level, float unit) {
        float sum = 0f, planeBase = Carpets.planeZ(level);
        int n = 0;
        for (int dj = -1; dj <= 0; dj++)
            for (int di = -1; di <= 0; di++) {
                int i = vi + di, j = vj + dj;
                if (!g.inside(i, j) || !onPlane(g, i, j, level)) continue;
                float rel = g.base(i, j) - planeBase;
                if (level >= 1 && rel >= TileObstacles.ROOF_LIFT - 0.05f) rel -= TileObstacles.ROOF_LIFT; // roof floors sit ROOF_LIFT up (D30)
                sum += Math.max(0f, rel) + g.count(i, j) * unit;
                n++;
            }
        return n == 0 ? 0f : sum / n;
    }

    /** Screen box of tile (tx, ty) on a plane {@code pz} pixels up, plus {@code up} pixels above it, meets the view. */
    private static boolean tileOnScreen(int tx, int ty, float pz, float up, float offX, float offY, float x0, float x1,
                                        float y0, float y1) {
        float X = tx * Carpets.TILE_M, Y = ty * Carpets.TILE_M, T = Carpets.TILE_M;
        float left = (X - (Y + T)) * 64f - offX, right = (X + T - Y) * 64f - offX;
        float top = (X + Y) * 32f - pz - up - offY, bottom = (X + Y + 2 * T) * 32f - pz + 32f - offY;
        return right >= x0 && left <= x1 && bottom >= y0 && top <= y1;
    }

    private static void emit(LeafDrawer d, AtlasManifest m, float x, float y, float z, float theta, float phi,
                             float psiCos, float psiSin, float half, int species, int kind, int variant, float wet, float offX,
                             float offY, float bias) {
        float depth = LeafQuad.depthAt(depthBase, x, y, z) - bias;
        float facing = LeafQuad.project(x, y, z, theta, phi, psiCos, psiSin, half, offX, offY, depth, quad, 0);
        int q = d.count++;
        int o = q * 12;
        for (int k = 0; k < 4; k++) {
            d.pos[o + k * 3] = quad[k * 3];
            d.pos[o + k * 3 + 1] = quad[k * 3 + 1];
            d.pos[o + k * 3 + 2] = LeafQuad.vertexZ(quad[k * 3 + 2]);
        }
        int cellIndex = m.cellOf(species, kind, variant);
        int t = q * 4;
        float s = m.step();
        d.uv[t] = m.u0(cellIndex);
        d.uv[t + 1] = m.v0(cellIndex);
        d.uv[t + 2] = d.uv[t] + s;
        d.uv[t + 3] = d.uv[t + 1] + s;
        float shade = (0.72f + 0.28f * facing) * (1f - 0.35f * wet);
        d.rgba[t] = light[0] * shade;
        d.rgba[t + 1] = light[1] * shade;
        d.rgba[t + 2] = light[2] * shade;
        d.rgba[t + 3] = 1f;
    }

    /** {@link #light} at world (x, y): the square's corner lights, interpolated as the floor's vertex colours. */
    private static void bilinearLight(IsoCell cell, float x, float y, int level, int playerIndex) {
        cornerLight(cell, x, y, level, playerIndex);
        float fx = x - (float) Math.floor(x), fy = y - (float) Math.floor(y);
        float w0 = (1 - fx) * (1 - fy), w1 = fx * (1 - fy), w2 = fx * fy, w3 = (1 - fx) * fy;
        for (int ch = 0; ch < 3; ch++)
            light[ch] = w0 * corners[ch] + w1 * corners[3 + ch] + w2 * corners[6 + ch] + w3 * corners[9 + ch];
    }

    /**
     * Vertex lights of the square under (x, y) on {@code level} into {@link #corners} (4 × rgb, corner order of
     * {@code getVertLight}); cached for {@link #LIGHT_FRAMES} frames (0.1 s: light changes slowly, reading it costs
     * ~0.4 µs a square) for the ground squares around the camera; white if unloaded. Moving
     * leaves always use the ground: outdoors there are no squares above it (a leaf 3 m up would find none and glow
     * white at night), and the window simulates the ground level only (D24).
     */
    private static void cornerLight(IsoCell cell, float x, float y, int level, int playerIndex) {
        int sx = (int) Math.floor(x), sy = (int) Math.floor(y);
        int k = -1;
        if (level == 0) {
            k = (sx & (LIGHT_N - 1)) + (sy & (LIGHT_N - 1)) * LIGHT_N; // world-keyed: survives camera moves
            int age = frameStamp - lightStamp[k];
            if (lightStamp[k] != 0 && lightKeyX[k] == sx && lightKeyY[k] == sy && age >= 0 && age < LIGHT_FRAMES) {
                System.arraycopy(lightCorners, k * 12, corners, 0, 12);
                lastSnow = lightSnow[k];
                return;
            }
        }
        IsoGridSquare sq = cell == null ? null : cell.getGridSquare(sx, sy, level);
        if (sq == null && level != 0 && cell != null) sq = cell.getGridSquare(sx, sy, 0);
        lastSnow = snowOn && FBORenderSnow.getInstance().gridSquareIsSnow(sx, sy, sq != null ? sq.getZ() : level);
        if (sq == null) {
            java.util.Arrays.fill(corners, 1f);
        } else {
            for (int c = 0; c < 4; c++) {
                int abgr = sq.getVertLight(c, playerIndex);
                corners[c * 3] = (abgr & 0xff) / 255f;
                corners[c * 3 + 1] = ((abgr >>> 8) & 0xff) / 255f;
                corners[c * 3 + 2] = ((abgr >>> 16) & 0xff) / 255f;
            }
        }
        if (k >= 0) {
            lightStamp[k] = frameStamp;
            lightKeyX[k] = sx;
            lightKeyY[k] = sy;
            lightSnow[k] = lastSnow;
            System.arraycopy(corners, 0, lightCorners, k * 12, 12);
        }
    }

    /** Writes bake quads into the drawer being filled. */
    private static final class Sink implements Carpets.BakeSink {
        LeafDrawer d;
        AtlasManifest m;

        @Override
        public boolean room(int n) {
            return d.bakeCount + n <= d.bakeCapacity;
        }

        @Override
        public void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int cell) {
            int q = d.bakeCount++;
            int o = q * 8, t = q * 4;
            float[] p = d.bakePos;
            p[o] = x0;
            p[o + 1] = y0;
            p[o + 2] = x1;
            p[o + 3] = y1;
            p[o + 4] = x2;
            p[o + 5] = y2;
            p[o + 6] = x3;
            p[o + 7] = y3;
            float s = m.step();
            d.bakeUv[t] = m.u0(cell);
            d.bakeUv[t + 1] = m.v0(cell);
            d.bakeUv[t + 2] = d.bakeUv[t] + s;
            d.bakeUv[t + 3] = d.bakeUv[t + 1] + s;
        }
    }

    static String stats() {
        return "quads=" + lastQuads + " lyingQuads=" + lastLying + " tileQuads=" + lastTiles + " bakes=" + lastBakes
                + " snowHidden=" + lastSnowHidden + " bakeQuads=" + lastBakeQuads + " slots=" + carpets.atlas.used() + " tiles=" + visibleTiles
                + " fillMs=" + fillMs + " scanMs=" + msScan + " bakeMs=" + msBake + " carpetMs=" + msCarpet
                + " liveMs=" + msLive + " meshQuads=" + lastMesh + " meshMs=" + msMesh + " hooks=" + hookCalls
                + (carpetFailed ? " carpet=failed" : !carpetsOn ? " carpet=off" : "")
                + (loadFailed ? " atlas=missing" : manifest == null ? " atlas=not-loaded" : "");
    }

    /** Overlay line. */
    static String overlayLine() {
        return String.format(Locale.ROOT,
                "render %s   quads %d (live lying %d)   carpet %d sq / %d tiles / %d slots%s   bakes %d (%d leaves, %d total)   fill %.3f ms   leaf %.2f m",
                enabled ? "on" : "off", lastQuads, lastLying, lastTiles, visibleTiles, carpets.atlas.used(),
                carpetFailed ? " FAILED" : !carpetsOn ? " off" : fineLod ? " fine" : " coarse", lastBakes,
                lastBakeQuads, totalBakes, fillMs, leafSize);
    }
}
