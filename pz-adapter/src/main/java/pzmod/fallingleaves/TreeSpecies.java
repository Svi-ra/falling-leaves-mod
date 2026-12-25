package pzmod.fallingleaves;

/**
 * The deciduous trees of the game (zombie.erosion.categories.NatureTrees:34-41, 42.23) in the order of the leaf atlas
 * ({@code leaves.json}, written by {@code tools/leafatlas.py}; DECISIONS D47). Pure, unit-tested against the manifest.
 */
final class TreeSpecies {
    static final String[] NAMES = {"Redmaple", "Riverbirch", "CockspurHawthorn", "Dogwood", "CarolinaSilverbell",
            "Yellowwood", "EasternRedbud", "AmericanLinden"};
    private static final String[] TILESETS = {"e_redmaple", "e_riverbirch", "e_cockspurhawthorn", "e_dogwood",
            "e_carolinasilverbell", "e_yellowwood", "e_easternredbud", "e_americanlinden"};

    private TreeSpecies() {}

    /** Species of a tree by its sprite name; 0 (maple) for any other tree, as before D47. */
    static int of(String sprite) {
        if (sprite != null)
            for (int k = 0; k < TILESETS.length; k++) if (sprite.startsWith(TILESETS[k])) return k;
        return 0;
    }
}
