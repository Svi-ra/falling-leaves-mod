package pzmod.fallingleaves;

import java.util.Locale;
import zombie.debug.LineDrawer;
import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.deposit.DepositGrid;
import pzmod.fallingleaves.core.leaf.LeafParticles;
import pzmod.fallingleaves.core.leaf.LeafSim;
import pzmod.fallingleaves.core.wind.WindSnapshot;

/**
 * Stage 4 drawing, all through vanilla's debug {@link LineDrawer} (DECISIONS D23): lines queued in the game update are
 * drawn by {@code IsoWorld.renderInternal} in the same frame ({@code IsoWorld.java:2978}, unconditional) and cleared
 * by {@code GameWindow.logic} before the next update ({@code GameWindow.java:333}). No depth test: a debug view; the
 * leaves themselves are drawn by {@link LeafRender}. Main thread only.
 * <ul>
 * <li>{@link #POINTS}: moving leaves as small crosses coloured by their autumn colour, lying leaves as diamonds per
 *     0.5 m sized by the count — off by default since Stage 5 draws the leaves themselves ({@link LeafRender}).</li>
 * <li>{@link #WIND}: arrows of the wind 0.5 m above the ground every 2 m (blue slower than the background, red faster).</li>
 * <li>{@link #OBSTACLES}: walls red, fences orange, curbs yellow, vehicles cyan, trunks/hedges green, buildings blue.</li>
 * <li>{@link #TEXT}: counters and CPU, drawn by Lua ({@code FallingLeaves_overlayText}).</li>
 * </ul>
 */
final class Overlay {
    static final int TEXT = 1, WIND = 2, OBSTACLES = 4, POINTS = 8;
    static final float LEVEL_M = TileObstacles.LEVEL_M;

    /** Bitmask of the views; all off by default (Stage 5 draws the leaves). */
    static volatile int mode = 0;
    static final float POINT_RADIUS = 32f;
    static final float DEPOSIT_RADIUS = 22f;
    static final float WIND_RADIUS = 20f;
    static final float OBSTACLE_RADIUS = 14f;

    private static final float[] w = new float[2];
    private static String text = "";
    private static long lastText;

    // CPU of the simulation frame and of the drawing, ms
    private static final float[] simMs = new float[60];
    private static final float[] drawMs = new float[60];
    private static int sample;

    private Overlay() {}

    static void noteTimes(float sim, float draw) {
        simMs[sample] = sim;
        drawMs[sample] = draw;
        sample = (sample + 1) % simMs.length;
    }

    static void draw(Region r) {
        int m = mode;
        if ((m & POINTS) != 0) {
            leaves(r);
            deposit(r);
        }
        if ((m & WIND) != 0) wind(r);
        if ((m & OBSTACLES) != 0) obstacles(r);
        if ((m & TEXT) != 0) buildText(r);
    }

    static String text() {
        return (mode & TEXT) != 0 ? text : "";
    }

    // ---------------------------------------------------------------- views

    private static void leaves(Region r) {
        LeafParticles L = r.sim.leaves;
        float px = r.playerX, py = r.playerY, rr = POINT_RADIUS * POINT_RADIUS;
        for (int i = 0, n = L.count(); i < n; i++) {
            float x = L.x(i), y = L.y(i);
            float dx = x - px, dy = y - py;
            if (dx * dx + dy * dy > rr) continue;
            float z = L.z(i) / LEVEL_M;
            int k = L.kind(i);
            float cr = red(k), cg = green(k), cb = 0.1f;
            if (L.state(i) == LeafParticles.SLIDING) {
                cr *= 0.75f;
                cg *= 0.75f;
            }
            float s = 0.07f;
            LineDrawer.addLine(x - s, y, z, x + s, y, z, cr, cg, cb, 1f);
            LineDrawer.addLine(x, y - s, z, x, y + s, z, cr, cg, cb, 1f);
        }
    }

    private static void deposit(Region r) {
        LeafSim sim = r.sim;
        DepositGrid d = sim.deposit;
        float ox = sim.originX(), oy = sim.originY(), c = d.cell;
        int pi = (int) ((r.playerX - ox) / c), pj = (int) ((r.playerY - oy) / c);
        int rad = (int) (DEPOSIT_RADIUS / c);
        int b = 4; // 0.5 m blocks; loops start on tile boundaries so an empty tile is skipped whole
        int T = DepositGrid.TILE;
        int i0 = Math.max(0, (pi - rad) / T * T), i1 = Math.min(d.width, pi + rad);
        int j0 = Math.max(0, (pj - rad) / T * T), j1 = Math.min(d.height, pj + rad);
        for (int j = j0; j < j1; j += b)
            for (int i = i0; i < i1; i += b) {
                if (d.tileCount(i / DepositGrid.TILE, j / DepositGrid.TILE) == 0) {
                    i += DepositGrid.TILE - b; // skip the empty tile
                    continue;
                }
                int sum = 0, best = 0, colour = 0;
                float top = 0f;
                for (int jj = j; jj < Math.min(j + b, d.height); jj++)
                    for (int ii = i; ii < Math.min(i + b, d.width); ii++) {
                        int n = d.count(ii, jj);
                        if (n == 0) continue;
                        sum += n;
                        if (n > best) {
                            best = n;
                            colour = d.colour(ii, jj);
                            top = d.surface(ii, jj);
                        }
                    }
                if (sum == 0) continue;
                float f = Math.min(1f, sum / 40f);
                float size = 0.12f + 0.3f * f;
                float cx = ox + (i + b * 0.5f) * c, cy = oy + (j + b * 0.5f) * c;
                float z = Math.max(0f, top) / LEVEL_M;
                float cr = red(colour) * (0.5f + 0.5f * f), cg = green(colour) * (0.5f + 0.5f * f);
                // diamond on the ground (z of a rect is an int level, so draw lines for roofs/piles)
                LineDrawer.addLine(cx - size, cy, z, cx, cy - size, z, cr, cg, 0.05f, 1f);
                LineDrawer.addLine(cx, cy - size, z, cx + size, cy, z, cr, cg, 0.05f, 1f);
                LineDrawer.addLine(cx + size, cy, z, cx, cy + size, z, cr, cg, 0.05f, 1f);
                LineDrawer.addLine(cx, cy + size, z, cx - size, cy, z, cr, cg, 0.05f, 1f);
            }
    }

    private static void wind(Region r) {
        WindSnapshot s = r.snapshot();
        float bg = Math.max(0.3f, r.windSpeed);
        float x0 = (float) Math.floor((r.playerX - WIND_RADIUS) / 2f) * 2f + 1f;
        float y0 = (float) Math.floor((r.playerY - WIND_RADIUS) / 2f) * 2f + 1f;
        for (float y = y0; y < r.playerY + WIND_RADIUS; y += 2f)
            for (float x = x0; x < r.playerX + WIND_RADIUS; x += 2f) {
                if (s != null) s.sample(x, y, 0.5f, w);
                else {
                    w[0] = r.windX;
                    w[1] = r.windY;
                }
                float sp = (float) Math.sqrt(w[0] * w[0] + w[1] * w[1]);
                float q = sp / bg; // 1 = background speed
                float cr = Math.min(1f, q), cb = Math.min(1f, 2f - q), cg = Math.min(cr, cb);
                float k = 0.35f; // metres per m/s
                float ex = x + w[0] * k, ey = y + w[1] * k;
                LineDrawer.addLine(x, y, 0f, ex, ey, 0f, cr, cg, cb, 1f);
                if (sp > 0.05f) {
                    float ux = w[0] / sp, uy = w[1] / sp, hl = Math.min(0.3f, sp * k * 0.4f);
                    LineDrawer.addLine(ex, ey, 0f, ex - hl * (ux + 0.5f * uy), ey - hl * (uy - 0.5f * ux), 0f, cr, cg, cb, 1f);
                    LineDrawer.addLine(ex, ey, 0f, ex - hl * (ux - 0.5f * uy), ey - hl * (uy + 0.5f * ux), 0f, cr, cg, cb, 1f);
                }
            }
    }

    private static void obstacles(Region r) {
        ObstacleGrid g = r.grid;
        float ox = r.sim.originX(), oy = r.sim.originY(), c = g.cell;
        int pi = (int) ((r.playerX - ox) / c), pj = (int) ((r.playerY - oy) / c);
        int rad = (int) (OBSTACLE_RADIUS / c);
        int sub = TileObstacles.SUB;
        int i0 = Math.max(0, (pi - rad) / sub * sub), i1 = Math.min(g.width, pi + rad);
        int j0 = Math.max(0, (pj - rad) / sub * sub), j1 = Math.min(g.height, pj + rad);
        for (int tj = j0; tj < j1; tj += sub)
            for (int ti = i0; ti < i1; ti += sub) {
                if (g.surface(ti, tj) == ObstacleGrid.SURFACE_ROOF && g.surface(ti + sub - 1, tj + sub - 1) == ObstacleGrid.SURFACE_ROOF) {
                    LineDrawer.addRect(ox + ti * c + 0.08f, oy + tj * c + 0.08f, 0f, 1f - 0.16f, 1f - 0.16f, 0.3f, 0.45f, 1f);
                    continue;
                }
                for (int j = tj; j < Math.min(tj + sub, g.height); j++)
                    for (int i = ti; i < Math.min(ti + sub, g.width); i++) {
                        if (g.obstacleHeight(i, j) <= 0f) continue;
                        float cr, cg, cb;
                        switch (g.surface(i, j)) {
                            case ObstacleGrid.SURFACE_CURB -> { cr = 1f; cg = 1f; cb = 0f; }
                            case ObstacleGrid.SURFACE_FENCE -> {
                                boolean porous = g.permeability(i, j) > 0f;
                                cr = porous ? 0.2f : 1f; cg = porous ? 0.9f : 0.55f; cb = 0f;
                            }
                            case ObstacleGrid.SURFACE_VEHICLE -> { cr = 0f; cg = 1f; cb = 1f; }
                            case ObstacleGrid.SURFACE_ROOF -> { cr = 0.3f; cg = 0.45f; cb = 1f; }
                            default -> {
                                boolean porous = g.permeability(i, j) > 0f;
                                cr = porous ? 0.2f : 1f; cg = porous ? 0.8f : 0.1f; cb = porous ? 0.2f : 0.1f;
                            }
                        }
                        float x = ox + i * c, y = oy + j * c;
                        LineDrawer.addLine(x, y, 0f, x + c, y + c, 0f, cr, cg, cb, 1f);
                        LineDrawer.addLine(x + c, y, 0f, x, y + c, 0f, cr, cg, cb, 1f);
                    }
            }
    }

    // ---------------------------------------------------------------- text

    private static void buildText(Region r) {
        long now = System.nanoTime();
        if (now - lastText < 250_000_000L) return;
        lastText = now;
        LeafSim sim = r.sim;
        float simAvg = 0f, simMax = 0f, drawAvg = 0f;
        for (int i = 0; i < simMs.length; i++) {
            simAvg += simMs[i];
            simMax = Math.max(simMax, simMs[i]);
            drawAvg += drawMs[i];
        }
        simAvg /= simMs.length;
        drawAvg /= drawMs.length;
        text = String.format(Locale.ROOT, "FallingLeaves %s  %s  mode %d", FallingLeaves.VERSION,
                FallingLeaves.failed ? "FAILED (vanilla)" : FallingLeaves.enabled ? "on" : "off", mode)
                + "\n" + String.format(Locale.ROOT, "leaves moving %d / %d   lying %d   emitted %d   exited %d   lifted %d",
                sim.leaves.count(), sim.leaves.capacity, sim.deposit.total(), sim.emitted(), sim.exited(), sim.released())
                + "\n" + String.format(Locale.ROOT, "trees %d (shedding %d)   emit %.1f /s   density x%.2f   season %d  progress %.2f%s",
                r.treeTotal(), r.treesActive, r.emitRate, Region.density, r.season, r.progress, Region.seasonForced ? " (forced)" : "")
                + "\n" + String.format(Locale.ROOT, "wind %.1f m/s (%.0f km/h) @ %.0f deg%s   rain %.2f",
                r.windSpeed, r.windSpeed * 3.6f, r.windAngle, Region.windForced ? " (forced)" : "", r.rain)
                + "\n" + String.format(Locale.ROOT, "CPU sim avg %.3f  max %.3f ms   draw avg %.3f ms   wind step %.2f ms (%d)   refresh %.1f ms (%d)",
                simAvg, simMax, drawAvg, r.worker.stepMs, r.worker.steps, r.lastRefreshMs, r.refreshes)
                + "\n" + LeafRender.overlayLine()
                + "\n" + String.format(Locale.ROOT, "region origin %.0f,%.0f   chunks scanned %d/%d",
                sim.originX(), sim.originY(), r.slotsScanned, Region.SLOTS);
    }

    // autumn colour ramp of a leaf kind 0..255: green-yellow → yellow → orange-red → brown
    static float red(int k) {
        float t = k / 255f;
        return t < 0.3f ? 0.55f + 1.5f * t : (t < 0.8f ? 1f : 1f - 1.2f * (t - 0.8f));
    }

    static float green(int k) {
        float t = k / 255f;
        return t < 0.3f ? 0.9f : (t < 0.8f ? 0.9f - 1.4f * (t - 0.3f) : 0.2f);
    }
}
