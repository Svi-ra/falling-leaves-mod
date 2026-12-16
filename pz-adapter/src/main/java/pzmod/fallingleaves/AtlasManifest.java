package pzmod.fallingleaves;

import java.util.ArrayList;
import java.util.List;

/**
 * The leaf atlas manifest {@code media/fallingleaves/leaves.json}, written by {@code tools/leafatlas.py}
 * (docs/ATLAS_SPEC.md, DECISIONS D27): a square atlas of {@code cell}-pixel cells in {@code cols} columns, and per
 * species the cells of each colour stage (0 green, 1 yellow, 2 brown/dry). Pure, unit-tested.
 * <pre>
 *   {"cell":64,"cols":8,"rows":6,"size":512,"species":[{"name":"Maple","stages":[[0,1,..],[18,..],[33,..]]}]}
 * </pre>
 * Leaf colour in the simulation is one byte ({@code kind}, 0 = green .. 255 = brown, {@code LeafFall.colour}); it is cut
 * into as many equal bands as the species has stages. The leaf's own {@code variant} picks the cell within the stage.
 */
final class AtlasManifest {
    final int cell;
    final int cols;
    final int size;
    /** species → stage → atlas cells; every stage has at least one cell. */
    final int[][][] species;
    final String[] names;

    private AtlasManifest(int cell, int cols, int size, int[][][] species, String[] names) {
        this.cell = cell;
        this.cols = cols;
        this.size = size;
        this.species = species;
        this.names = names;
    }

    /** Parses and checks the manifest; throws IllegalArgumentException with the reason on bad data. */
    static AtlasManifest parse(String json) {
        Object root = new Json(json).value();
        if (!(root instanceof java.util.Map<?, ?> m)) throw new IllegalArgumentException("manifest is not an object");
        int cell = intOf(m.get("cell"), "cell");
        int cols = intOf(m.get("cols"), "cols");
        int size = intOf(m.get("size"), "size");
        if (cell <= 0 || cols <= 0 || size != cell * cols || Integer.bitCount(size) != 1)
            throw new IllegalArgumentException("bad geometry cell=" + cell + " cols=" + cols + " size=" + size);
        if (!(m.get("species") instanceof List<?> sp) || sp.isEmpty()) throw new IllegalArgumentException("no species");
        int[][][] species = new int[sp.size()][][];
        String[] names = new String[sp.size()];
        for (int s = 0; s < sp.size(); s++) {
            if (!(sp.get(s) instanceof java.util.Map<?, ?> o)) throw new IllegalArgumentException("species " + s + " is not an object");
            names[s] = String.valueOf(o.get("name"));
            if (!(o.get("stages") instanceof List<?> st) || st.isEmpty())
                throw new IllegalArgumentException(names[s] + ": no stages");
            species[s] = new int[st.size()][];
            for (int k = 0; k < st.size(); k++) {
                if (!(st.get(k) instanceof List<?> cells) || cells.isEmpty())
                    throw new IllegalArgumentException(names[s] + " stage " + k + ": no cells");
                int[] c = new int[cells.size()];
                for (int i = 0; i < c.length; i++) {
                    c[i] = intOf(cells.get(i), "cell index");
                    if (c[i] < 0 || c[i] >= cols * cols) throw new IllegalArgumentException(names[s] + ": cell " + c[i] + " outside the atlas");
                }
                species[s][k] = c;
            }
        }
        return new AtlasManifest(cell, cols, size, species, names);
    }

    /** Atlas cell of a leaf of {@code species} with colour {@code kind} (0..255) and shape {@code variant} (0..255). */
    int cellOf(int species, int kind, int variant) {
        int[][] st = this.species[Math.floorMod(species, this.species.length)];
        int stage = Math.min(st.length - 1, (kind & 0xff) * st.length / 256);
        int[] cells = st[stage];
        return cells[(variant & 0xff) % cells.length];
    }

    /** Left texture coordinate of {@code cell} in [0, 1] (the atlas is a power of two: no padding in the texture). */
    float u0(int cell) {
        return (float) (cell % cols) / cols;
    }

    float v0(int cell) {
        return (float) (cell / cols) / cols;
    }

    /** Width (and height) of one cell in texture coordinates. */
    float step() {
        return 1f / cols;
    }

    private static int intOf(Object o, String what) {
        if (!(o instanceof Double d) || d != Math.rint(d)) throw new IllegalArgumentException(what + " is not an integer: " + o);
        return d.intValue();
    }

    /** Minimal JSON reader: objects (LinkedHashMap), arrays (ArrayList), numbers (Double), strings, true/false/null. */
    private static final class Json {
        private final String s;
        private int p;

        Json(String s) {
            this.s = s;
        }

        Object value() {
            Object v = any();
            ws();
            if (p != s.length()) throw err("trailing data");
            return v;
        }

        private Object any() {
            ws();
            if (p >= s.length()) throw err("unexpected end");
            char c = s.charAt(p);
            switch (c) {
                case '{' -> {
                    p++;
                    var m = new java.util.LinkedHashMap<String, Object>();
                    ws();
                    if (peek('}')) return m;
                    do {
                        ws();
                        if (!(any() instanceof String k)) throw err("object key is not a string");
                        ws();
                        expect(':');
                        m.put(k, any());
                        ws();
                    } while (accept(','));
                    expect('}');
                    return m;
                }
                case '[' -> {
                    p++;
                    List<Object> a = new ArrayList<>();
                    ws();
                    if (peek(']')) return a;
                    do {
                        a.add(any());
                        ws();
                    } while (accept(','));
                    expect(']');
                    return a;
                }
                case '"' -> {
                    StringBuilder b = new StringBuilder();
                    p++;
                    while (p < s.length() && s.charAt(p) != '"') {
                        char ch = s.charAt(p++);
                        if (ch == '\\' && p < s.length()) {
                            char e = s.charAt(p++);
                            b.append(switch (e) {
                                case 'n' -> '\n';
                                case 't' -> '\t';
                                case 'u' -> {
                                    if (p + 4 > s.length()) throw err("bad \\u escape");
                                    char u = (char) Integer.parseInt(s.substring(p, p + 4), 16);
                                    p += 4;
                                    yield u;
                                }
                                default -> e;
                            });
                        } else b.append(ch);
                    }
                    expect('"');
                    return b.toString();
                }
                default -> {
                    if (s.startsWith("true", p)) { p += 4; return Boolean.TRUE; }
                    if (s.startsWith("false", p)) { p += 5; return Boolean.FALSE; }
                    if (s.startsWith("null", p)) { p += 4; return null; }
                    int q = p;
                    while (p < s.length() && "+-0123456789.eE".indexOf(s.charAt(p)) >= 0) p++;
                    if (q == p) throw err("unexpected '" + c + "'");
                    try {
                        return Double.parseDouble(s.substring(q, p));
                    } catch (NumberFormatException e) {
                        throw err("bad number");
                    }
                }
            }
        }

        private void ws() {
            while (p < s.length() && Character.isWhitespace(s.charAt(p))) p++;
        }

        private boolean peek(char c) {
            if (p < s.length() && s.charAt(p) == c) {
                p++;
                return true;
            }
            return false;
        }

        private boolean accept(char c) {
            return peek(c);
        }

        private void expect(char c) {
            if (!peek(c)) throw err("expected '" + c + "'");
        }

        private IllegalArgumentException err(String what) {
            return new IllegalArgumentException("manifest JSON: " + what + " at " + p);
        }
    }
}
