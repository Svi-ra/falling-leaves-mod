package pzmod.fallingleaves;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Stage 5 pure parts: the atlas manifest and the geometry/depth of a leaf quad (DECISIONS D27, D28). */
class LeafRenderMathTest {
    private static final Path MEDIA = Path.of(System.getProperty("fallingleaves.modDir", "../mod"), "42", "media", "fallingleaves");

    @Test
    void shippedManifestMatchesTheAtlas() throws Exception {
        AtlasManifest m = AtlasManifest.parse(Files.readString(MEDIA.resolve("leaves.json"), StandardCharsets.UTF_8));
        assertEquals(m.cell * m.cols, m.size);
        assertArrayEquals(TreeSpecies.NAMES, m.names, "tools/leafatlas.py SPECIES");
        assertEquals(3, TreeSpecies.of("e_dogwood_1_4"));
        assertEquals(7, TreeSpecies.of("e_americanlindenJUMBO_1_2"));
        assertEquals(0, TreeSpecies.of(null));
        for (int[][] st : m.species) assertEquals(3, st.length, "green, yellow, brown");
        byte[] png = Files.readAllBytes(MEDIA.resolve("leaves.png"));
        // PNG IHDR: width and height big-endian at bytes 16 and 20, colour type 6 (RGBA) at 25, bit depth 8 at 24
        int w = ((png[16] & 0xff) << 24) | ((png[17] & 0xff) << 16) | ((png[18] & 0xff) << 8) | (png[19] & 0xff);
        int h = ((png[20] & 0xff) << 24) | ((png[21] & 0xff) << 16) | ((png[22] & 0xff) << 8) | (png[23] & 0xff);
        assertEquals(m.size, w);
        assertEquals(m.size, h);
        assertEquals(8, png[24]);
        assertEquals(6, png[25]);
    }

    @Test
    void colourByteSelectsTheStage() {
        AtlasManifest m = AtlasManifest.parse(
                "{\"cell\":64,\"cols\":4,\"rows\":2,\"size\":256,\"species\":[{\"name\":\"T\",\"stages\":[[0,1],[2],[5,6,7]]}]}");
        assertEquals(0, m.cellOf(0, 0, 0));
        assertEquals(1, m.cellOf(0, 0, 1));
        assertEquals(0, m.cellOf(0, 84, 2), "variant wraps within the stage");
        assertEquals(2, m.cellOf(0, 86, 9));
        assertEquals(2, m.cellOf(0, 170, 0));
        assertEquals(5, m.cellOf(0, 171, 0));
        assertEquals(7, m.cellOf(0, 255, 2));
        assertEquals(0.25f, m.step());
        assertEquals(0.25f, m.u0(5));
        assertEquals(0.25f, m.v0(5));
    }

    @Test
    void badManifestsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> AtlasManifest.parse("[]"));
        assertThrows(IllegalArgumentException.class, () -> AtlasManifest.parse(
                "{\"cell\":64,\"cols\":3,\"size\":192,\"species\":[{\"name\":\"T\",\"stages\":[[0]]}]}"), "not a power of two");
        assertThrows(IllegalArgumentException.class, () -> AtlasManifest.parse(
                "{\"cell\":64,\"cols\":2,\"size\":128,\"species\":[{\"name\":\"T\",\"stages\":[[]]}]}"), "empty stage");
        assertThrows(IllegalArgumentException.class, () -> AtlasManifest.parse(
                "{\"cell\":64,\"cols\":2,\"size\":128,\"species\":[{\"name\":\"T\",\"stages\":[[4]]}]}"), "cell outside");
        assertThrows(IllegalArgumentException.class, () -> AtlasManifest.parse("{\"cell\":64,"), "truncated");
    }

    @Test
    void flatLeafLiesOnTheIsoDiamond() {
        float[] q = new float[LeafQuad.STRIDE];
        // flat (theta 0), plate axis along +x (phi 0), sprite up along +x (psi 0)
        float facing = LeafQuad.project(10f, 20f, 0f, 0f, 0f, 0f, 0.5f, 0f, 0f, 0.5f, q, 0);
        assertEquals(LeafQuad.VZ, facing, 1e-5f, "flat plate: normal is vertical");
        // corner 0 = centre - r + u = (10.5, 19.5) → x screen (10.5-19.5)·64, y (30)·32
        assertEquals((10.5f - 19.5f) * 64f, q[0], 1e-3f);
        assertEquals(30f * 32f, q[1], 1e-3f);
        // the corner towards the camera (larger x + y) is nearer: smaller depth
        float d0 = q[2], d1 = q[5], d2 = q[8], d3 = q[11];
        // corners: 0 (10.5,19.5) 1 (10.5,20.5) 2 (9.5,20.5) 3 (9.5,19.5): x+y = 30, 31, 30, 29
        assertEquals(0.5f, d0, 1e-7f);
        assertTrue(d1 < d0 && d3 > d0);
        assertEquals(d0, d2, 1e-7f);
        assertEquals(LeafQuad.DEPTH_PER_M, d0 - d1, 1e-7f);
    }

    @Test
    void edgeOnLeafFacesAway() {
        float[] q = new float[LeafQuad.STRIDE];
        // plate pitched 90° (a vertical), b = (−sin φ, cos φ, 0) along the view diagonal (1, 1): n ⟂ view → edge-on
        float phi = (float) (-Math.PI / 4);
        float f = LeafQuad.project(0f, 0f, 1f, (float) (Math.PI / 2), phi, 0f, 0.1f, 0f, 0f, 0.3f, q, 0);
        assertTrue(f < 1e-5f, "edge-on facing " + f);
        // the sprite's up axis is vertical: its left and right edges are vertical lines on screen
        assertEquals(q[0], q[9], 1e-3f);
        assertEquals(q[3], q[6], 1e-3f);
        // turned to face the diagonal it shows cos 30° (the camera looks down at 30°)
        assertEquals((float) Math.cos(Math.PI / 6), LeafQuad.project(0f, 0f, 1f, (float) (Math.PI / 2), (float) (Math.PI / 4), 0f, 0.1f, 0f, 0f,
                0.3f, q, 0), 1e-5f);
    }

    @Test
    void depthGradientFollowsTheView() {
        // moving towards the camera along the view vector must lower the depth; moving across it must not change it
        float[] a = new float[LeafQuad.STRIDE];
        float[] b = new float[LeafQuad.STRIDE];
        LeafQuad.project(5f, 5f, 1f, 0f, 0f, 0f, 0.01f, 0f, 0f, 0.4f, a, 0);
        // a vertical step of one level is worth DEPTH_PER_LEVEL
        float dz = LeafQuad.LEVEL_M;
        float x = 5f, y = 5f;
        float lv0 = LeafQuad.screenY(x, y, 1f, 0f), lv1 = LeafQuad.screenY(x, y, 1f + dz, 0f);
        assertEquals(192f, lv0 - lv1, 1e-3f);
        // a step across the view (x+1, y-1) keeps x+y: same depth from the gradient
        LeafQuad.project(6f, 4f, 1f, 0f, 0f, 0f, 0.01f, 0f, 0f, 0.4f, b, 0);
        assertEquals(a[2], b[2], 1e-7f);
        // the gradient (1, 1, 0.8165 per metre in levels) is parallel to the view vector
        double gx = LeafQuad.DEPTH_PER_M, gz = LeafQuad.DEPTH_PER_LEVEL / LeafQuad.LEVEL_M;
        assertEquals(LeafQuad.VZ / LeafQuad.VX, gz / gx, 1e-4);
    }

    @Test
    void vertexZAndLight() {
        assertEquals(1f, LeafQuad.vertexZ(0f));
        assertEquals(-1f, LeafQuad.vertexZ(1f));
        float[] rgb = new float[3];
        // ABGR: red in the low byte
        LeafQuad.averageLight(0xff0000ff, 0xff0000ff, 0xff00ff00, 0xffff0000, rgb);
        assertEquals(0.5f, rgb[0], 1e-6f);
        assertEquals(0.25f, rgb[1], 1e-6f);
        assertEquals(0.25f, rgb[2], 1e-6f);
    }

    @Test
    void linearDepthMatchesTheGame() {
        // the game's helper over chunk borders, negative coordinates and level pairs vs base + gradient (D28)
        int camX = 10599, camY = 10299;
        float base = zombie.iso.IsoDepthHelper.getSquareDepthData(camX, camY, camX, camY, 0f).depthStart
                + LeafQuad.DEPTH_PER_M * (camX + camY);
        float[][] pts = {{10599.3f, 10299.7f, 0f}, {10567.99f, 10300.01f, 0.4f}, {10568.01f, 10271.5f, 3.1f},
                {10640.5f, 10333.2f, 5.2f}, {10603.9f, 10255.0f, 7.4f}, {10590f, 10310f, 2.449f}};
        for (float[] p : pts) {
            float game = zombie.iso.IsoDepthHelper.getSquareDepthData(camX, camY, p[0], p[1], p[2] / LeafQuad.LEVEL_M).depthStart;
            assertEquals(game, LeafQuad.depthAt(base, p[0], p[1], p[2]), 2e-5f, java.util.Arrays.toString(p));
        }
    }

    @Test
    void tableSineIsCloseEnough() {
        for (float a = -40f; a < 40f; a += 0.0137f) {
            assertEquals(Math.sin(a), LeafQuad.sin(a), 0.002, "sin " + a);
            assertEquals(Math.cos(a), LeafQuad.cos(a), 0.002, "cos " + a);
        }
    }

    /** D41: corrections and ground steps measured in game at zoom 0.25, nine frames of walking. */
    @Test
    void groundMovesByWholePixelsWhenZoomedIn() {
        float[] fix = {1.495f, 0.745f, -0.005f, -0.755f, -1.505f, 1.745f, 0.995f, 0.245f, -0.505f, -1.255f};
        int[] ground = {-4, -5, -5, -5, -4, -5, -5, -5, -4};
        int[] cameraSteps = {1, 1, 1, 1, 2, 1, 1, 1, 1}; // whole-pixel camera offset, 4 screen pixels each
        for (int k = 0; k < ground.length; k++) {
            float step = LeafQuad.groundShift(fix[k + 1], 0.25f) - LeafQuad.groundShift(fix[k], 0.25f) - 4 * cameraSteps[k];
            assertEquals(ground[k], step, 1e-4f, "frame " + k);
        }
        assertEquals(0.3f, LeafQuad.groundShift(0.3f, 0.75f), "filtered zoom");
        assertEquals(0.3f, LeafQuad.groundShift(0.3f, 2f), "zoomed out");
    }
}
