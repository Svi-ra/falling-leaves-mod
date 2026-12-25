package pzmod.fallingleaves;

import java.util.Locale;

/**
 * Main-thread cost per frame over the last {@link #N} frames (plan §4, Stage 9): the simulation frame (Lua tick) and
 * the leaf drawing (render hook), with averages and maxima, plus the wind thread's step and the longest obstacle
 * refresh since the last report. Read by {@code FallingLeaves_perf()} and the overlay. Main thread only.
 */
final class Perf {
    static final int N = 60;
    private static final float[] sim = new float[N];
    private static final float[] fill = new float[N];
    private static int simAt;
    private static int fillAt;
    private static long frames;

    /** Parts of the simulation frame timed by {@link #mark}; the longest frame since the last report is kept (D45). */
    enum Part { SAVE, SCROLL, SCAN, REFRESH, SEASON, CACHE, WIND, EMIT, STEP, AGE }

    private static final Part[] PARTS = Part.values();
    private static final long[] part = new long[PARTS.length];
    private static final long[] worst = new long[PARTS.length];
    private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();
    private static long worstNs;
    /** Processor time of the main thread in the longest frame (steps of 15.6 ms on Windows): far less = it waited. */
    private static long worstCpuNs;
    private static long frameStart;
    private static long cpuStart;
    private static long last;

    private Perf() {}

    static void begin() {
        java.util.Arrays.fill(part, 0L);
        cpuStart = THREADS.getCurrentThreadCpuTime();
        frameStart = last = System.nanoTime();
    }

    /** The time since the last mark goes to {@code p}. */
    static void mark(Part p) {
        long now = System.nanoTime();
        part[p.ordinal()] += now - last;
        last = now;
    }

    static void end() {
        long ns = last - frameStart;
        if (ns <= worstNs) return;
        worstNs = ns;
        worstCpuNs = THREADS.getCurrentThreadCpuTime() - cpuStart;
        System.arraycopy(part, 0, worst, 0, part.length);
    }

    private static String worstFrame() {
        StringBuilder b = new StringBuilder(String.format(Locale.ROOT, " longest=%.1f(cpu %.1f", worstNs / 1e6, worstCpuNs / 1e6));
        for (Part p : PARTS)
            if (worst[p.ordinal()] >= 100_000L) b.append(String.format(Locale.ROOT, " %s %.1f", p.name().toLowerCase(Locale.ROOT), worst[p.ordinal()] / 1e6));
        worstNs = 0L;
        return b.append(')').toString();
    }

    static void sim(float ms) {
        sim[simAt] = ms;
        simAt = (simAt + 1) % N;
        frames++;
    }

    static void fill(float ms) {
        fill[fillAt] = ms;
        fillAt = (fillAt + 1) % N;
    }

    static float avg(float[] a) {
        float s = 0f;
        for (float v : a) s += v;
        return s / a.length;
    }

    static float max(float[] a) {
        float m = 0f;
        for (float v : a) m = Math.max(m, v);
        return m;
    }

    static float simAvg() { return avg(sim); }
    static float simMax() { return max(sim); }
    static float fillAvg() { return avg(fill); }
    static float fillMax() { return max(fill); }

    static long frames() {
        return frames;
    }

    /** One line for tests and the budget table of plan §4; resets the refresh and laying maxima. */
    static String report(Region r) {
        float refreshMax = r == null ? 0f : r.maxRefreshMs;
        float applyMax = r == null ? 0f : r.maxApplyMs;
        if (r != null) r.maxRefreshMs = r.maxApplyMs = 0f;
        return String.format(Locale.ROOT,
                "simAvg=%.3f simMax=%.3f fillAvg=%.3f fillMax=%.3f mainAvg=%.3f windStepMs=%.2f refreshMaxMs=%.2f applyMaxMs=%.2f wakes=%d"
                        + " moving=%d lying=%d quads=%d tileQuads=%d meshQuads=%d lodRadius=%.1f lodCap=%d laidDirect=%d frames=%d",
                simAvg(), simMax(), fillAvg(), fillMax(), simAvg() + fillAvg(), r == null ? 0f : r.worker.stepMs,
                refreshMax, applyMax, r == null ? 0 : r.wakes, r == null ? 0 : r.sim.leaves.count(), r == null ? 0 : r.sim.deposit.total(),
                LeafRender.lastQuads, LeafRender.lastTiles, LeafRender.lastMesh, r == null ? 0f : Math.min(999f, r.lodRadius),
                r == null ? 0 : r.lodCap, r == null ? 0 : r.laidDirect, frames) + worstFrame();
    }
}
