package pzmod.fallingleaves.core.leaf;

import org.junit.jupiter.api.Test;

/** The warm-up only has to run through on the window size the game uses (and small ones) without an error (D45). */
class LeafWarmUpTest {
    @Test
    void runsThrough() {
        LeafWarmUp.run(512, 4);
        LeafWarmUp.run(256, 4);
    }
}
