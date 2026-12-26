package pzmod.fallingleaves;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;

/** Stage 6 pure parts: carpet atlas slots, leaf layout, scan / bake / live layer (DECISIONS D29). */
class CarpetsTest {
    private static final float CELL = 0.125f, LAYER = 0.0006f, SIZE = 0.25f;
    private static final AtlasManifest M = AtlasManifest.parse(
            "{\"cell\":64,\"cols\":8,\"rows\":1,\"size\":512,\"species\":[{\"name\":\"T\",\"stages\":[[0,1],[2,3],[4]]}]}");

    /** 64 m region at world origin (0, 0): tiles 0..15. */
    private static DepositGrid grid() {
        DepositGrid d = new DepositGrid(512, 512, CELL, LAYER, 7);
        d.setBase(new ObstacleGrid(512, 512, CELL));
        return d;
    }

    private static final class Sink implements Carpets.BakeSink {
        int quads;
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;

        @Override
        public boolean room(int n) {
            return true;
        }

        @Override
        public void quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int cell) {
            quads++;
            minX = Math.min(minX, Math.min(Math.min(x0, x1), Math.min(x2, x3)));
            maxX = Math.max(maxX, Math.max(Math.max(x0, x1), Math.max(x2, x3)));
            minY = Math.min(minY, Math.min(Math.min(y0, y1), Math.min(y2, y3)));
            maxY = Math.max(maxY, Math.max(Math.max(y0, y1), Math.max(y2, y3)));
        }
    }

    @Test
    void atlasPacksFineAndCoarseSlots() {
        CarpetAtlas a = new CarpetAtlas();
        int c0 = a.alloc(false), c1 = a.alloc(false);
        assertEquals(0, c0 >> 2, "coarse slots share a page");
        assertEquals(0, c1 >> 2);
        int f = a.alloc(true);
        assertEquals(1, f >> 2, "a fine slot takes a free page");
        assertEquals(CarpetAtlas.PAGE, CarpetAtlas.x(f, true));
        assertEquals(CarpetAtlas.PAGE / 2, CarpetAtlas.x(c1, false));
        for (int i = 2; i < CarpetAtlas.PAGES; i++) assertTrue(a.alloc(true) >= 0);
        assertEquals(-1, a.alloc(true), "full");
        assertTrue(a.alloc(false) >= 0, "two quarters left on the first page");
        a.free(f);
        assertEquals(f, a.alloc(true), "freed page reused");
        a.free(c0);
        a.free(c1);
        a.clear();
        assertEquals(0, a.used());
    }

    @Test
    void leafLayoutIsStableAndAppendOnly() {
        Carpets.Leaf a = new Carpets.Leaf(), b = new Carpets.Leaf();
        Carpets.leaf(4000, 4100, 2, 0f, 100, LAYER, SIZE, null, a);
        Carpets.leaf(4000, 4100, 2, 0f, 100, LAYER, SIZE, null, b);
        assertEquals(a.x, b.x);
        assertEquals(a.kind, b.kind);
        assertTrue(a.x >= 4000 * 0.25f && a.x < 4001 * 0.25f, "inside its block");
        assertTrue(a.y >= 4100 * 0.25f && a.y < 4101 * 0.25f);
        assertEquals(3 * LAYER * 0.25f, a.z, 1e-7f, "height depends on k only, not on the count");
        Carpets.leaf(4000, 4100, 3, 0f, 100, LAYER, SIZE, null, b);
        assertNotEquals(a.x, b.x, "leaves of a block differ");
    }

    @Test
    void levelsSplitGroundRoofsAndLoose() {
        assertEquals(0, Carpets.levelOf(0f));
        assertEquals(0, Carpets.levelOf(0.15f), "curb top");
        assertEquals(1, Carpets.levelOf(LeafQuad.LEVEL_M + 0.1f));
        assertEquals(1, Carpets.levelOf(LeafQuad.LEVEL_M + TileObstacles.ROOF_LIFT), "a building block of one level");
        assertEquals(2, Carpets.levelOf(2 * LeafQuad.LEVEL_M + TileObstacles.ROOF_LIFT));
        assertEquals(LeafQuad.LEVEL_M, Carpets.visualBase(LeafQuad.LEVEL_M + TileObstacles.ROOF_LIFT, 1), 1e-6f);
        assertEquals(0.15f, Carpets.visualBase(0.15f, 0), 1e-6f);
        assertEquals(Carpets.LOOSE, Carpets.levelOf(1.4f), "car roof");
        assertEquals(-1, Carpets.levelOf(DepositGrid.NO_FLOOR));
    }

    @Test
    void bakeAbsorbsLeavesAndTheLiveLayerTakesNewOnes() {
        DepositGrid g = grid();
        Carpets c = new Carpets();
        // tile (2, 3): metres 8..12, 12..16; subcells 64.., 96..
        for (int k = 0; k < 4; k++) assertTrue(g.add(64 + 16, 96 + 16, 120, 0f));
        Carpets.Entry e = c.entry(2, 3, 0);
        c.frame = 1;
        e.seenFrame = 1;
        assertTrue(Carpets.scan(g, 0f, 0f, e));
        assertFalse(Carpets.scan(g, 0f, 0f, e), "unchanged deposit: no rescan");
        assertEquals(4, e.shown);
        int gbx = 2 * 16 + 8, gby = 3 * 16 + 8; // the block of subcell (80, 112)
        assertEquals(0, c.liveFrom(e, gbx, gby), "not baked: everything live");

        e.slot = c.atlas.alloc(true);
        e.fine = true;
        Sink s = new Sink();
        assertEquals(4, c.bake(e, g, SIZE, null, s, M, 0f));
        assertTrue(s.minX >= CarpetAtlas.x(e.slot, true) - 1 && s.maxX <= CarpetAtlas.x(e.slot, true) + CarpetAtlas.PAGE + 1);
        // block (8, 8) of the tile is metres 2..2.25: square (2, 2) of the tile
        assertTrue((e.mask & (1 << (2 + 4 * 2))) != 0, "mask has the square under the leaves");
        assertEquals(4, c.liveFrom(e, gbx, gby), "baked: none live");

        assertTrue(g.add(64 + 16, 96 + 16, 120, 0f));
        assertTrue(Carpets.scan(g, 0f, 0f, e));
        assertEquals(1, e.fresh);
        assertFalse(e.deficit);
        assertEquals(4, c.liveFrom(e, gbx, gby), "leaf 4 is live, 0..3 baked");

        assertEquals(3, g.remove(64 + 16, 96 + 16, 3));
        Carpets.scan(g, 0f, 0f, e);
        assertTrue(e.deficit, "blown away: the bake shows ghosts");
    }

    @Test
    void leafNearTheBorderStaysLiveUntilBothTilesBakedIt() {
        DepositGrid g = grid();
        Carpets c = new Carpets();
        // subcell (127, 100): x = 15.875 m, last block of tile 3 next to tile 4
        for (int k = 0; k < 2; k++) assertTrue(g.add(127, 100, 60, 0f));
        Carpets.Entry t = c.entry(3, 3, 0), u = c.entry(4, 3, 0);
        c.frame = 5;
        t.seenFrame = u.seenFrame = 5;
        Carpets.scan(g, 0f, 0f, t);
        Carpets.scan(g, 0f, 0f, u);
        assertEquals(2, u.shown, "the margin of the next tile sees the leaves");
        assertEquals(0, u.own);
        int gbx = 63, gby = 50;
        t.slot = c.atlas.alloc(false);
        c.bake(t, g, SIZE, null, new Sink(), M, 0f);
        assertEquals(0, c.liveFrom(t, gbx, gby), "the neighbour shows part of it and has no bake");
        u.slot = c.atlas.alloc(false);
        c.bake(u, g, SIZE, null, new Sink(), M, 0f);
        assertEquals(2, c.liveFrom(t, gbx, gby), "both baked");
        u.seenFrame = 4;
        assertEquals(2, c.liveFrom(t, gbx, gby), "a neighbour off screen is not asked");
    }

    @Test
    void scrolledRegionRescansAndStaleTilesAreReleased() {
        DepositGrid g = grid();
        Carpets c = new Carpets();
        Carpets.Entry e = c.entry(1, 1, 0);
        Carpets.scan(g, 0f, 0f, e);
        assertFalse(Carpets.scan(g, 0f, 0f, e));
        assertTrue(Carpets.scan(g, 8f, 0f, e), "same stamps, another origin: scan again");
        e.slot = c.atlas.alloc(true);
        int used = c.atlas.used();
        Carpets.Entry other = c.entry(1 + Carpets.TABLE, 1, 0);
        assertSame(e, other, "toroidal table: the same cell");
        assertEquals(used - 1, c.atlas.used(), "the stale tile's slot is freed");
        assertEquals(-1, other.slot);
    }

    @Test
    void texcoordsStayHalfATexelInsideTheSlot() {
        float lo = Carpets.texcoord(8f, 8f, 256, true), hi = Carpets.texcoord(12f, 8f, 256, true);
        assertEquals((256 + 0.5f) / CarpetAtlas.SIZE, lo, 1e-7f);
        assertEquals((256 + 255.5f) / CarpetAtlas.SIZE, hi, 1e-7f);
        assertEquals((256 + 128f) / CarpetAtlas.SIZE, Carpets.texcoord(10f, 8f, 256, true), 1e-7f);
    }

    @Test
    void heightShiftKeepsTheScreenPoint() {
        // a point raised by dz and the plane point shifted by −SHIFT·dz in x and y project to the same screen y
        float x = 10.3f, y = 7.1f, dz = 0.2f;
        float raised = LeafQuad.screenY(x, y, dz, 0f);
        float shifted = LeafQuad.screenY(x - Carpets.SHIFT * dz, y - Carpets.SHIFT * dz, 0f, 0f);
        assertEquals(raised, shifted, 1e-3f);
        assertEquals(LeafQuad.screenX(x, y, 0f), LeafQuad.screenX(x - Carpets.SHIFT * dz, y - Carpets.SHIFT * dz, 0f), 1e-3f);
    }

    @Test
    void incrementalScanEqualsAFullOne() {
        DepositGrid g = grid();
        Carpets c = new Carpets();
        Carpets.Entry e = c.entry(3, 3, 0);
        java.util.Random rnd = new java.util.Random(11);
        for (int round = 0; round < 30; round++) {
            for (int k = 0; k < 40; k++) g.add(88 + rnd.nextInt(48), 88 + rnd.nextInt(48), rnd.nextInt(256), 0f);
            if (round % 3 == 0) g.remove(96 + rnd.nextInt(32), 96 + rnd.nextInt(32), 2);
            Carpets.scan(g, 0f, 0f, e);
            Carpets.Entry fresh = new Carpets().entry(3, 3, 0);
            Carpets.scan(g, 0f, 0f, fresh);
            assertArrayEquals(fresh.cur, e.cur, "round " + round);
            assertArrayEquals(fresh.colour, e.colour, "round " + round);
            assertEquals(fresh.shown, e.shown);
            assertEquals(fresh.own, e.own);
        }
    }

    @Test
    void quietTilesHaveNoLiveLeaves() {
        DepositGrid g = grid();
        Carpets c = new Carpets();
        for (int k = 0; k < 3; k++) assertTrue(g.add(127, 100, 60, 0f));
        Carpets.Entry t = c.entry(3, 3, 0), u = c.entry(4, 3, 0);
        c.frame = 2;
        t.seenFrame = u.seenFrame = 2;
        Carpets.scan(g, 0f, 0f, t);
        Carpets.scan(g, 0f, 0f, u);
        t.slot = c.atlas.alloc(false);
        c.bake(t, g, SIZE, null, new Sink(), M, 0f);
        assertFalse(c.quiet(t), "the neighbour in view has no bake");
        u.slot = c.atlas.alloc(false);
        c.bake(u, g, SIZE, null, new Sink(), M, 0f);
        assertTrue(c.quiet(t));
        assertTrue(g.add(127, 100, 60, 0f));
        Carpets.scan(g, 0f, 0f, t);
        Carpets.scan(g, 0f, 0f, u);
        assertFalse(c.quiet(t), "a new leaf is live");
        assertFalse(c.quiet(u), "also for the tile it hangs into");
    }

    /** D49: the density option thins or thickens the picture evenly, only ever appends, and leaves heaps solid. */
    @Test
    void densityChangesHowManyLeavesAreShown() {
        for (int n = 0; n < 300; n++) assertEquals(Math.min(n, Carpets.KB), Carpets.shown(n, 1f, n, 7), "normal = as before");
        for (float d : new float[] {0.1f, 0.3f, 0.5f, 1.7f, 3f}) {
            long sum = 0;
            for (int b = 0; b < 4000; b++) {
                sum += Carpets.shown(2, d, b, b * 31);
                int last = 0;
                for (int n = 0; n <= 200; n++) {
                    int k = Carpets.shown(n, d, b, 5);
                    assertTrue(k >= last && k <= Carpets.KB, "grows with n, at most KB");
                    last = k;
                }
                assertEquals(Carpets.KB, last, "a heap is solid at " + d);
            }
            assertEquals(Math.min(2 * d, Carpets.KB), sum / 4000f, 0.06f, "mean for two leaves at " + d);
        }
        DepositGrid g = grid();
        for (int j = 0; j < 64; j++) for (int i = 0; i < 64; i++) g.add(i, j, 0, 0f); // 4 leaves a block
        try {
            Carpets.density = 0.5f;
            Carpets.Entry e = new Carpets().entry(0, 0, 0);
            Carpets.scan(g, 0f, 0f, e);
            assertEquals(256 * 2, e.own, "half of the leaves of the tile");
        } finally {
            Carpets.density = 1f;
        }
    }
}
