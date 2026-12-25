package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** D40: the ground gets wet and dries gradually. */
class GroundWetnessTest {
    private static final double FRAME_H = 24.0 / 3600 / 60; // one frame at 60 fps, a game day in a real hour

    @Test
    void noFrameChangesItVisibly() {
        GroundWetness g = new GroundWetness();
        float last = 0f, max = 0f, peak = 0f;
        java.util.Random r = new java.util.Random(1);
        for (int k = 0; k < 120_000; k++) {
            float rain = k < 60_000 ? (k / 40 % 2 == 0 ? 1f : 0.04f * r.nextFloat()) : 0f; // flickering shower, then dry
            g.advance(FRAME_H, rain);
            max = Math.max(max, Math.abs(g.value() - last));
            last = g.value();
            peak = Math.max(peak, last);
        }
        assertTrue(max < 1f / 2000f, "largest change in a frame " + max);
        assertTrue(peak > 0.95f && last < peak, "soaked, then drying: " + peak + " → " + last);
    }

    @Test
    void takesHoursAndEndsWhereItShould() {
        GroundWetness g = new GroundWetness();
        g.advance(0.5, 0.5f);
        assertTrue(g.value() > 0.1f && g.value() < 0.3f, "half an hour of medium rain " + g.value());
        g.advance(4, 0.5f);
        assertEquals(1f, g.value());
        g.advance(6, 0f);
        assertTrue(g.value() > 0.4f && g.value() < 0.6f, "six dry hours " + g.value());
        g.advance(12, 0f);
        assertEquals(0f, g.value());
        g.advance(5, Float.NaN);
        assertEquals(0f, g.value());
    }
}
