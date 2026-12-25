package pzmod.fallingleaves;

/**
 * Geometry of one leaf quad (plan §3.9, DECISIONS D5, D9, D28). Pure, no game classes, unit-tested.
 * <p>
 * The leaf is a flat square plate of side {@code 2·half} metres. The simulation gives its pitch {@code theta} about the
 * horizontal axis across the flutter plane and the azimuth {@code phi} of that plane ({@code LeafParticles}); the
 * renderer adds a fixed in-plane turn {@code psi} per leaf. Its corners are projected with the game's isometric
 * projection ({@code IsoUtils.XToScreen/YToScreen}: x → (x − y)·64, y → (x + y)·32 − level·192 world pixels, a level
 * being {@link #LEVEL_M} m). That foreshortening <em>is</em> the tumbling: a static sprite on a turning plate.
 * <p>
 * Depth (RECON §1): the game's depth is linear in x + y and in the level ({@code IsoDepthHelper.calculateDepth}:
 * −{@link #DEPTH_PER_M} per metre of x or y, −{@link #DEPTH_PER_LEVEL} per level; smaller = nearer). The caller passes
 * the game depth of the leaf's centre; each corner gets that plus the gradient times its offset, so a tilted leaf is
 * deeper on its far edge. The gradient points exactly along the view direction (1, 1, 0.8165)/1.633, which is also
 * the direction used for {@link #facing}.
 */
final class LeafQuad {
    /** One level, metres (FF {@code Projection.java:10}). */
    static final float LEVEL_M = 2.4494897f;
    /** {@code IsoDepthHelper.CHUNK_DEPTH / 16} — depth per metre of x (or of y), IsoDepthHelper.java:13-50. */
    static final float DEPTH_PER_M = 0.023093667f / 16f;
    /** {@code IsoDepthHelper.LEVEL_DEPTH} — depth per level. */
    static final float DEPTH_PER_LEVEL = 0.0028867084f;
    /** Unit vector from the scene towards the camera, metres: x, y and z of 30° elevation over the (1, 1) diagonal. */
    static final float VX = 0.61237244f, VY = 0.61237244f, VZ = 0.5f;

    /** Floats per quad in {@link #project}'s output: 4 corners × (screen x, screen y, depth). */
    static final int STRIDE = 12;

    /** Sine table for the plate angles: 4096 steps per turn, error ≤ 0.0016 — invisible on a leaf, 4× cheaper than Math. */
    private static final int SIN_N = 4096;
    private static final float[] SIN = new float[SIN_N];
    private static final float SIN_SCALE = SIN_N / 6.2831855f;

    static {
        for (int i = 0; i < SIN_N; i++) SIN[i] = (float) Math.sin(i * (Math.PI * 2 / SIN_N));
    }

    /** Table sine for any angle (also large ones: the azimuth keeps growing while a leaf spins). */
    static float sin(float a) {
        return SIN[(int) (a * SIN_SCALE + (a < 0f ? -0.5f : 0.5f)) & (SIN_N - 1)];
    }

    static float cos(float a) {
        return SIN[(int) (a * SIN_SCALE + (a < 0f ? -0.5f : 0.5f)) + SIN_N / 4 & (SIN_N - 1)];
    }

    private LeafQuad() {}

    /**
     * Projects the plate centred at world {@code (x, y, z)} (z in metres above level 0) into {@code dst[o .. o+12)}:
     * corners in the order petiole-left, petiole-right, tip-right, tip-left (= atlas cell top-left, top-right,
     * bottom-right, bottom-left), each as screen x, screen y (world pixels minus the camera offset) and game depth.
     *
     * @return how squarely the plate faces the camera, 0 (edge-on) .. 1
     */
    static float project(float x, float y, float z, float theta, float phi, float psi, float half,
                         float offX, float offY, float depthCentre, float[] dst, int o) {
        return project(x, y, z, theta, phi, (float) Math.cos(psi), (float) Math.sin(psi), half, offX, offY, depthCentre, dst, o);
    }

    /** As above with the in-plane turn given as its cosine and sine (precomputed per shape variant). */
    static float project(float x, float y, float z, float theta, float phi, float cs, float ss, float half,
                         float offX, float offY, float depthCentre, float[] dst, int o) {
        float ct = cos(theta), st = sin(theta);
        float cp = cos(phi), sp = sin(phi);
        // plate axes: a along the flutter plane (pitched by theta), b horizontal across it
        float ax = ct * cp, ay = ct * sp, az = st;
        float bx = -sp, by = cp; // bz = 0
        // in-plane turn: u = sprite "up" (towards the petiole), r = sprite "right"
        float ux = cs * ax + ss * bx, uy = cs * ay + ss * by, uz = cs * az;
        float rx = -ss * ax + cs * bx, ry = -ss * ay + cs * by, rz = -ss * az;
        ux *= half; uy *= half; uz *= half;
        rx *= half; ry *= half; rz *= half;
        corner(x, y, z, -rx + ux, -ry + uy, -rz + uz, offX, offY, depthCentre, dst, o);
        corner(x, y, z, rx + ux, ry + uy, rz + uz, offX, offY, depthCentre, dst, o + 3);
        corner(x, y, z, rx - ux, ry - uy, rz - uz, offX, offY, depthCentre, dst, o + 6);
        corner(x, y, z, -rx - ux, -ry - uy, -rz - uz, offX, offY, depthCentre, dst, o + 9);
        // normal n = a × b = (−az·by, az·bx, ax·by − ay·bx)
        float nx = -az * by, ny = az * bx, nz = ax * by - ay * bx;
        float f = nx * VX + ny * VY + nz * VZ;
        return f < 0f ? -f : f;
    }

    private static void corner(float x, float y, float z, float dx, float dy, float dz,
                               float offX, float offY, float depthCentre, float[] dst, int o) {
        float wx = x + dx, wy = y + dy, lv = (z + dz) / LEVEL_M;
        dst[o] = (wx - wy) * 64f - offX;
        dst[o + 1] = (wx + wy) * 32f - lv * 192f - offY;
        dst[o + 2] = depthCentre - DEPTH_PER_M * (dx + dy) - DEPTH_PER_LEVEL * (dz / LEVEL_M);
    }

    /**
     * Game depth of a world point (z metres) from {@code base}, the depth the game gives the origin (0, 0, level 0)
     * this frame. {@code IsoDepthHelper.getSquareDepthData} is linear everywhere: inside a chunk
     * {@code ((8 − x mod 8) + (8 − y mod 8))/16·CHUNK_DEPTH}, and the chunk term steps by exactly 8·CHUNK_DEPTH/16 per
     * chunk (0.46187335/40, IsoDepthHelper.java:13-50), so the two together are continuous; the level term
     * {@code (2 − (z − minLevel))·LEVEL_DEPTH} and the chunk's {@code −minLevel·LEVEL_DEPTH} cancel their minLevel.
     * One helper call per frame gives {@code base}; every leaf then costs a multiply-add (DECISIONS D28).
     */
    static float depthAt(float base, float x, float y, float z) {
        return base - DEPTH_PER_M * (x + y) - DEPTH_PER_LEVEL * (z / LEVEL_M);
    }

    /**
     * Where the ground really lands for the game's sub-pixel camera correction {@code fix} (screen pixels) at
     * {@code zoom}: zoomed in, chunk textures are drawn magnified a whole number of times with the nearest texel
     * (FBORenderChunk.java:215), so on screen they move by whole pixels; otherwise they are filtered and follow the
     * fraction (D41).
     */
    static float groundShift(float fix, float zoom) {
        float scale = 1f / zoom;
        boolean whole = zoom <= 1f && Math.abs(scale - Math.round(scale)) < 1e-3f;
        return whole ? (float) Math.floor(fix + 0.5f) : fix;
    }

    /** Screen x of a world point (z metres), world pixels minus the camera offset. */
    static float screenX(float x, float y, float offX) {
        return (x - y) * 64f - offX;
    }

    static float screenY(float x, float y, float z, float offY) {
        return (x + y) * 32f - z / LEVEL_M * 192f - offY;
    }

    /**
     * Vertex z for an orthographic projection with near −1 / far +1 ({@code Matrix4f.setOrtho(.., -1, 1)}: z_ndc = −z),
     * so that the VBORenderer shader ({@code clip = (z_ndc + 1)/2 + userDepth}, userDepth 0) writes exactly {@code depth}.
     */
    static float vertexZ(float depth) {
        return 1f - 2f * depth;
    }

    /** Average of four packed ABGR vertex light colours ({@code IsoGridSquare.getVertLight}) into {@code rgb}. */
    static void averageLight(int c0, int c1, int c2, int c3, float[] rgb) {
        rgb[0] = ((c0 & 0xff) + (c1 & 0xff) + (c2 & 0xff) + (c3 & 0xff)) / (4f * 255f);
        rgb[1] = (((c0 >>> 8) & 0xff) + ((c1 >>> 8) & 0xff) + ((c2 >>> 8) & 0xff) + ((c3 >>> 8) & 0xff)) / (4f * 255f);
        rgb[2] = (((c0 >>> 16) & 0xff) + ((c1 >>> 16) & 0xff) + ((c2 >>> 16) & 0xff) + ((c3 >>> 16) & 0xff)) / (4f * 255f);
    }
}
