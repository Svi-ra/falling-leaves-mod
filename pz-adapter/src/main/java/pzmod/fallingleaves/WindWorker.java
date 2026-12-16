package pzmod.fallingleaves;

import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.wind.SnapshotExchange;
import pzmod.fallingleaves.core.wind.WindField;
import pzmod.fallingleaves.core.wind.WindParams;

/**
 * The wind field on its own thread at 20 Hz (plan §3.3–3.4, DECISIONS D7). Owns the {@link WindField}; the main thread
 * only posts inputs ({@link #setBackground}, {@link #postObstacles}) and reads published snapshots from
 * {@link #exchange}. Pure Java (no game calls on this thread), so a game update cannot break it from inside.
 * <p>
 * Obstacles arrive as a copy of the leaf region's grid with its corner; the field lies centred in that region. A new
 * corner scrolls the field by whole cells when the move is small, otherwise the field restarts from the background.
 * The thread idles when the main thread stops calling {@link #heartbeat} (menu, loading, mod off).
 */
final class WindWorker implements Runnable {
    static final float DT = 0.05f;
    private static final long PERIOD_NS = 50_000_000L;
    private static final long IDLE_NS = 1_000_000_000L;

    final WindField field;
    final SnapshotExchange exchange;
    /** Offset of the field's corner from the region's corner, metres. */
    private final float insetX;
    private final float insetY;

    private final Object lock = new Object();
    private final ObstacleGrid pending;
    private final ObstacleGrid own;
    private boolean pendingFresh;
    private float pendingX;
    private float pendingY;
    private float bgX;
    private float bgY;
    private volatile long lastBeat;
    private volatile boolean stop;
    private boolean placed;

    /** Average step time over the last second, ms (overlay). */
    volatile float stepMs;
    volatile long steps;

    WindWorker(int nx, int ny, float cell, ObstacleGrid regionShape, int seed) {
        field = new WindField(nx, ny, cell, new WindParams(), seed);
        exchange = new SnapshotExchange(nx, ny, cell);
        pending = new ObstacleGrid(regionShape.width, regionShape.height, regionShape.cell);
        own = new ObstacleGrid(regionShape.width, regionShape.height, regionShape.cell);
        insetX = 0.5f * (regionShape.width * regionShape.cell - nx * cell);
        insetY = 0.5f * (regionShape.height * regionShape.cell - ny * cell);
    }

    void start() {
        Thread t = new Thread(this, "FallingLeaves-wind");
        t.setDaemon(true);
        t.setPriority(Math.max(Thread.MIN_PRIORITY, Thread.NORM_PRIORITY - 1));
        t.start();
    }

    void shutdown() {
        stop = true;
    }

    /** Main thread, every frame while the simulation runs. */
    void heartbeat() {
        lastBeat = System.nanoTime();
    }

    void setBackground(float wx, float wy) {
        synchronized (lock) {
            bgX = wx;
            bgY = wy;
        }
    }

    /** Main thread: the region's obstacles changed (copied here; the caller keeps its grid). */
    void postObstacles(ObstacleGrid region, float regionX, float regionY) {
        synchronized (lock) {
            pending.copyFrom(region);
            pendingX = regionX;
            pendingY = regionY;
            pendingFresh = true;
        }
    }

    @Override
    public void run() {
        long next = System.nanoTime();
        long acc = 0;
        int n = 0;
        long window = System.nanoTime();
        while (!stop) {
            try {
                long now = System.nanoTime();
                if (now - lastBeat > IDLE_NS || FallingLeaves.failed) {
                    Thread.sleep(200);
                    next = System.nanoTime();
                    continue;
                }
                if (now < next) {
                    long ms = (next - now) / 1_000_000L;
                    if (ms > 0) Thread.sleep(ms);
                    else Thread.onSpinWait();
                    continue;
                }
                next += PERIOD_NS;
                if (now - next > 4 * PERIOD_NS) next = now + PERIOD_NS; // fell behind (debugger, hitch): do not catch up
                long t0 = System.nanoTime();
                step();
                acc += System.nanoTime() - t0;
                n++;
                if (t0 - window > 1_000_000_000L) {
                    stepMs = n == 0 ? 0f : acc / 1e6f / n;
                    acc = 0;
                    n = 0;
                    window = t0;
                }
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                FallingLeaves.fail("wind worker", t);
                return;
            }
        }
    }

    private void step() {
        boolean fresh;
        float rx, ry, wx, wy;
        synchronized (lock) {
            fresh = pendingFresh;
            if (fresh) own.copyFrom(pending);
            pendingFresh = false;
            rx = pendingX;
            ry = pendingY;
            wx = bgX;
            wy = bgY;
        }
        field.setBackground(wx, wy);
        if (fresh) {
            float fx = rx + insetX, fy = ry + insetY;
            float c = field.cell;
            int di = Math.round((fx - field.originX()) / c), dj = Math.round((fy - field.originY()) / c);
            if (!placed || Math.abs(di) >= field.nx / 2 || Math.abs(dj) >= field.ny / 2) {
                field.setOrigin(fx, fy);
                field.clearObstacles();
                field.addObstacles(own, rx, ry);
                field.finishObstacles();
                field.resetToBackground();
                placed = true;
            } else {
                field.scrollCells(di, dj);
                field.clearObstacles();
                field.addObstacles(own, rx, ry);
                field.finishObstacles();
            }
        }
        if (!placed) return;
        field.step(DT);
        exchange.back().copyFrom(field);
        exchange.publish();
        steps++;
    }
}
