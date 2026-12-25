package pzmod.fallingleaves.core.deposit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import pzmod.fallingleaves.core.collide.ObstacleGrid;

/** Stage 7: a chunk of lying leaves survives the trip to disk and back; damaged files are refused. */
class CacheBlockTest {
    private static final float CELL = 0.125f;
    private static final float LAYER = 0.0006f;

    private static DepositGrid filled() {
        ObstacleGrid g = new ObstacleGrid(128, 128, CELL);
        g.fillRect(6f, 0f, 6.125f, 16f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // wall at column 48
        DepositGrid d = new DepositGrid(128, 128, CELL, LAYER, 3);
        d.setBase(g);
        for (int k = 0; k < 30000; k++) d.add((k * 37) % 128, (k * 91) % 128, k & 255, (k % 5) / 4f);
        return d;
    }

    @Test
    void blockRoundTripsThroughTheFileFormat() throws IOException {
        DepositGrid d = filled();
        DepositCodec.Block b = DepositCodec.read(d, 64, 0, 64, 64);
        b.savedHours = 1234.5;
        b.season = 4;
        b.progress = 0.4f;
        byte[] file = DepositCodec.encode(b);
        assertTrue(file.length < 64 * 64 * 4, "compressed: " + file.length);
        DepositCodec.Block r = DepositCodec.decode(file, 64, 64);
        assertArrayEquals(b.counts, r.counts);
        assertArrayEquals(b.wets, r.wets);
        assertArrayEquals(b.colours, r.colours);
        assertEquals(1234.5, r.savedHours);
        assertEquals(4, r.season);
        assertEquals(0.4f, r.progress);
        assertEquals(d.blockTotal(64, 0, 64, 64), r.total());
    }

    @Test
    void addBlockRestoresTheLeavesOnTopOfNewOnes() throws IOException {
        DepositGrid d = filled();
        DepositCodec.Block b = DepositCodec.decode(DepositCodec.encode(DepositCodec.read(d, 0, 64, 64, 64)), 64, 64);
        long saved = b.total();
        DepositGrid e = new DepositGrid(128, 128, CELL, LAYER, 9);
        ObstacleGrid g = new ObstacleGrid(128, 128, CELL);
        g.fillRect(6f, 0f, 6.125f, 16f, 2f, 0f, ObstacleGrid.SURFACE_WALL);
        e.setBase(g);
        e.add(10, 70, 1, 0f);
        int before = e.blockStamp(0, 64, 64, 64);
        long refused = e.addBlock(0, 64, 64, 64, b.counts, b.wets, b.colours);
        assertEquals(0, refused);
        assertEquals(saved + 1, e.total());
        assertEquals(saved + 1, e.blockTotal(0, 64, 64, 64));
        assertTrue(e.blockStamp(0, 64, 64, 64) != before, "restored tiles are rebaked");
        for (int j = 64; j < 128; j++)
            for (int i = 0; i < 64; i++)
                if (!(i == 10 && j == 70)) assertEquals(d.count(i, j), e.count(i, j));
    }

    @Test
    void leavesOnANewWallAreRefused() {
        DepositGrid d = new DepositGrid(64, 64, CELL, LAYER, 1);
        d.setBase(new ObstacleGrid(64, 64, CELL));
        char[] c = new char[64 * 64];
        Arrays.fill(c, (char) 2);
        ObstacleGrid g = new ObstacleGrid(64, 64, CELL);
        g.fillRect(0f, 0f, 1f, 8f, 2f, 0f, ObstacleGrid.SURFACE_WALL); // 8 columns of wall
        d.setBase(g);
        long refused = d.addBlock(0, 0, 64, 64, c, new byte[64 * 64], new byte[64 * 64]);
        assertEquals(8 * 64 * 2, refused);
        assertEquals(64 * 64 * 2 - refused, d.total());
    }

    /** The game ages one chunk a frame (D45): together they lose as many leaves as the whole window at once. */
    @Test
    void agingChunkByChunkRotsAsMuchAsAtOnce() {
        DepositGrid whole = new DepositGrid(128, 128, CELL, LAYER, 3), parts = new DepositGrid(128, 128, CELL, LAYER, 9);
        for (int k = 0; k < 60_000; k++) {
            whole.add(k * 7 % 128, k * 7 / 128 % 128, 0, 0f);
            parts.add(k * 7 % 128, k * 7 / 128 % 128, 0, 0f);
        }
        long a = whole.age(0.2f, 1f, 5f), b = 0;
        for (int ty = 0; ty < 16; ty += 8)
            for (int tx = 0; tx < 16; tx += 8) b += parts.ageTiles(tx, ty, tx + 8, ty + 8, 0.2f, 1f, 5f);
        assertEquals(a, b, 0.05 * a);
        assertEquals(whole.total() + a, parts.total() + b);
    }

    @Test
    void ageTilesTouchesOnlyItsTiles() {
        DepositGrid d = filled();
        long left = d.blockTotal(0, 0, 64, 128), right = d.blockTotal(64, 0, 64, 128);
        long gone = d.ageTiles(8, 0, 16, 16, 0.7f, 1f, 50f);
        assertTrue(gone > right / 3, "about half rotted: " + gone + " of " + right);
        assertEquals(left, d.blockTotal(0, 0, 64, 128));
        assertEquals(right - gone, d.blockTotal(64, 0, 64, 128));
    }

    @Test
    void damagedOrForeignFilesAreRefused() {
        DepositGrid d = filled();
        byte[] file = DepositCodec.encode(DepositCodec.read(d, 0, 0, 64, 64));
        assertThrows(IOException.class, () -> DepositCodec.decode(file, 32, 32), "other size");
        byte[] cut = Arrays.copyOf(file, file.length / 2);
        assertThrows(IOException.class, () -> DepositCodec.decode(cut, 64, 64), "truncated");
        byte[] version = file.clone();
        version[5] = 99;
        assertThrows(IOException.class, () -> DepositCodec.decode(version, 64, 64), "other format version");
        byte[] junk = file.clone();
        for (int k = 40; k < junk.length; k++) junk[k] ^= 0x5a;
        assertThrows(IOException.class, () -> DepositCodec.decode(junk, 64, 64), "damaged payload");
        assertThrows(IOException.class, () -> DepositCodec.decode(new byte[3], 64, 64), "too short");
    }
}
