package pzmod.fallingleaves.core.wind;

/**
 * Triple buffer of {@link WindSnapshot}s between the wind worker and the main thread (plan §3.4 "Поток"): the worker
 * fills {@link #back()} and {@link #publish()}es it; the main thread takes the newest published one with
 * {@link #acquire()} and may read it until its next {@code acquire}. Neither side ever sees a snapshot the other is
 * writing, and neither waits for the other beyond a pointer swap. No allocation after construction.
 */
public final class SnapshotExchange {
    private WindSnapshot back;
    private WindSnapshot middle;
    private WindSnapshot front;
    private boolean fresh;
    private long published;

    public SnapshotExchange(int nx, int ny, float cell) {
        back = new WindSnapshot(nx, ny, cell);
        middle = new WindSnapshot(nx, ny, cell);
        front = new WindSnapshot(nx, ny, cell);
    }

    /** The worker's snapshot to fill; only the worker thread may touch it. */
    public synchronized WindSnapshot back() {
        return back;
    }

    /** Worker: hands the filled {@link #back()} over; the worker gets a free snapshot as its new back. */
    public synchronized void publish() {
        WindSnapshot t = middle;
        middle = back;
        back = t;
        fresh = true;
        published++;
    }

    /**
     * Reader: the newest published snapshot, or the previous one when nothing new came; {@code null} before the first
     * {@link #publish()}.
     */
    public synchronized WindSnapshot acquire() {
        if (fresh) {
            WindSnapshot t = front;
            front = middle;
            middle = t;
            fresh = false;
        }
        return published == 0 ? null : front;
    }

    /** Number of snapshots published so far (worker rate on the overlay). */
    public synchronized long published() {
        return published;
    }
}
