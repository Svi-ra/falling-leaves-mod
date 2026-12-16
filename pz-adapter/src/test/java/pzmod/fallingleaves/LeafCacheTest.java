package pzmod.fallingleaves;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Stage 7: the client cache's paths, its ordered disk I/O and the warm-start model of how many leaves lie. */
class LeafCacheTest {
    @Test
    void folderNamesAreSafe() {
        File d = LeafCache.worldDir("C:/Users/x/Zomboid", "Multiplayer", "1.2.3.4_16261_a/b\\c:d");
        assertEquals("0", d.getName());
        assertEquals("1.2.3.4_16261_a_b_c_d", d.getParentFile().getName());
        assertEquals("Multiplayer", d.getParentFile().getParentFile().getName());
        assertEquals("FallingLeaves", d.getParentFile().getParentFile().getParentFile().getName());
        assertEquals("_", LeafCache.safe(".."));
        assertEquals("_", LeafCache.safe(""));
        assertEquals("_", LeafCache.safe(null));
    }

    @Test
    void savedThenLoadedReadsWhatWasWritten(@TempDir Path tmp) {
        LeafCache c = new LeafCache();
        File dir = LeafCache.worldDir(tmp.toString(), "Apocalypse", "2026-12-16_11-03-29");
        c.load(dir, 5, -3); // nothing yet
        c.save(dir, 5, -3, () -> new byte[] {1, 2, 3});
        c.load(dir, 5, -3); // queued after the write
        assertTrue(c.flush(5000));
        LeafCache.Loaded first = c.poll(), second = c.poll();
        assertNull(first.data);
        assertArrayEquals(new byte[] {1, 2, 3}, second.data);
        assertEquals(5, second.cx);
        assertEquals(-3, second.cy);
        assertTrue(new File(dir, "5_-3.bin").isFile());
        assertFalse(new File(dir, "5_-3.tmp").exists());
        c.clear(dir);
        assertTrue(c.flush(5000));
        assertFalse(new File(dir, "5_-3.bin").exists());
    }

    @Test
    void lyingLeavesFollowTheSeason() {
        float half = 21f, days = 90f;
        assertEquals(0f, LeafFall.lying(2, 0.5f, 0.5f, days, half), "summer");
        assertEquals(0f, LeafFall.lying(LeafFall.AUTUMN, 0f, 0.5f, days, half), "autumn just began");
        float prev = 0f;
        for (int k = 1; k <= 10; k++) {
            float p = k * 0.06f; // until the tree (magic 0.5) is at its peak
            float v = LeafFall.lying(LeafFall.AUTUMN, p, 0.5f, days, half);
            assertTrue(v >= prev, "grows while the tree sheds: " + p + " -> " + v);
            prev = v;
        }
        // without rot the whole autumn sheds one season's worth
        float noRot = LeafFall.lying(LeafFall.AUTUMN, 1f, 0f, days, 1e6f);
        assertTrue(noRot > 0.97f && noRot <= 1f, "whole autumn " + noRot);
        float endOfAutumn = LeafFall.lying(LeafFall.AUTUMN, 1f, 0.5f, days, half);
        assertTrue(endOfAutumn > 0.2f && endOfAutumn < 1f, "rot takes its share: " + endOfAutumn);
        float lateWinter = LeafFall.lying(LeafFall.WINTER, 0.8f, 0.5f, days, half);
        assertTrue(lateWinter < 0.2f * endOfAutumn, "rotting under the snow: " + lateWinter);
        // a late tree still has more of its leaves ahead
        assertTrue(LeafFall.lying(LeafFall.AUTUMN, 0.4f, 0.9f, days, half) < LeafFall.lying(LeafFall.AUTUMN, 0.4f, 0.1f, days, half));
    }
}
