package pzmod.fallingleaves.core.leaf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** D47: lying leaves take the species of the trees around them. */
class SpeciesMapTest {
    private static int share(SpeciesMap m, float x, float y, int sp) {
        int n = 0;
        for (int h = 0; h < SpeciesMap.SLOTS; h++) if (m.at(x, y, h) == sp) n++;
        return n;
    }

    @Test
    void leavesUnderATreeAreItsOwn() {
        SpeciesMap m = new SpeciesMap(64, 8);
        m.begin(1000, 2000);
        m.tree(1010.5f, 2010.5f, 4, 3);
        m.tree(1030.5f, 2010.5f, 4, 5);
        m.end();
        assertEquals(8, share(m, 1010.2f, 2010.7f, 3));
        assertEquals(8, share(m, 1030.9f, 2010.1f, 5));
        assertEquals(4, share(m, 1020.5f, 2010.5f, 3), "half way: half and half");
        assertEquals(4, share(m, 1020.5f, 2010.5f, 5));
    }

    @Test
    void farFromTreesTheWindowMixIsUsed() {
        SpeciesMap m = new SpeciesMap(64, 8);
        m.begin(-64, -64);
        m.tree(-60.5f, -60.5f, 6, 1);
        m.tree(-58.5f, -60.5f, 2, 7);
        m.end();
        assertEquals(6, share(m, -5f, -5f, 1));
        assertEquals(2, share(m, -5f, -5f, 7));
        assertEquals(6, share(m, 500f, 500f, 1), "outside: the edge");
        m.begin(0, 0);
        m.end();
        assertEquals(8, share(m, 3f, 3f, 0), "no trees at all");
    }

    @Test
    void particlesKeepTheirSpecies() {
        SpeciesMap m = new SpeciesMap(64, 8);
        LeafParticles p = new LeafParticles(2);
        p.add();
        p.add();
        p.species[1] = 6;
        p.remove(0);
        assertEquals(6, p.species(0));
        assertTrue(p.count() == 1);
    }
}
