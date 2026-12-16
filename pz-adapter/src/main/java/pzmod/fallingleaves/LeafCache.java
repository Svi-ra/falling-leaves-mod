package pzmod.fallingleaves;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Client cache of lying leaves on disk (plan §3.10, DECISIONS D15, D32): one file per chunk,
 * {@code ~/Zomboid/FallingLeaves/<GameMode>/<gameSaveWorld>/0/<cx>_<cy>.bin}, outside the save, so removing the mod
 * leaves the save untouched. Reads and writes run on one daemon thread in the order they were asked for — a chunk
 * saved and then loaded again reads what was just written. Results come back through {@link #poll}.
 * The caller encodes ({@code DepositCodec}); a save's encoding runs on the cache thread. Writes go to a temporary file first and are moved into place.
 */
final class LeafCache {
    /** A finished read: {@code data} null when there is no file (or it could not be read). */
    static final class Loaded {
        final File dir;
        final int cx;
        final int cy;
        final byte[] data;

        Loaded(File dir, int cx, int cy, byte[] data) {
            this.dir = dir;
            this.cx = cx;
            this.cy = cy;
            this.data = data;
        }
    }

    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FallingLeaves-cache");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private final ConcurrentLinkedQueue<Loaded> done = new ConcurrentLinkedQueue<>();
    private final AtomicInteger pending = new AtomicInteger();
    /** Errors are reported once per session (WARN), the rest go to debug. */
    private static volatile boolean warned;

    volatile long reads;
    volatile long writes;
    volatile long bytesWritten;

    /** Folder of a world's ground level; names from the game are reduced to safe characters. */
    static File worldDir(String cacheRoot, String gameMode, String saveWorld) {
        return new File(new File(new File(new File(cacheRoot, "FallingLeaves"), safe(gameMode)), safe(saveWorld)), "0");
    }

    static String safe(String s) {
        if (s == null || s.isEmpty()) return "_";
        StringBuilder b = new StringBuilder(s.length());
        for (int k = 0; k < s.length(); k++) {
            char c = s.charAt(k);
            b.append(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '.' ? c : '_');
        }
        String r = b.toString();
        return r.equals(".") || r.equals("..") ? "_" : r;
    }

    static File file(File dir, int cx, int cy) {
        return new File(dir, cx + "_" + cy + ".bin");
    }

    void load(File dir, int cx, int cy) {
        pending.incrementAndGet();
        io.execute(() -> {
            byte[] data = null;
            try {
                data = Files.readAllBytes(file(dir, cx, cy).toPath());
                reads++;
            } catch (NoSuchFileException e) {
                // never saved: warm start
            } catch (Throwable t) {
                problem("read " + file(dir, cx, cy) + ": " + t);
            } finally {
                done.add(new Loaded(dir, cx, cy, data));
                pending.decrementAndGet();
            }
        });
    }

    /** Queues a write; {@code encode} runs on the cache thread (Deflate off the main thread). */
    void save(File dir, int cx, int cy, Supplier<byte[]> encode) {
        pending.incrementAndGet();
        io.execute(() -> {
            try {
                write(dir, cx, cy, encode.get());
            } catch (Throwable t) {
                problem("write " + file(dir, cx, cy) + ": " + t);
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    /** Deletes the world's files (Lua FallingLeaves_clearCache), after the queued work. */
    void clear(File dir) {
        pending.incrementAndGet();
        io.execute(() -> {
            try {
                File[] files = dir.listFiles((d, name) -> name.endsWith(".bin") || name.endsWith(".tmp"));
                if (files != null) for (File f : files) Files.deleteIfExists(f.toPath());
            } catch (Throwable t) {
                problem("clear " + dir + ": " + t);
            } finally {
                pending.decrementAndGet();
            }
        });
    }

    private void write(File dir, int cx, int cy, byte[] data) throws IOException {
        Files.createDirectories(dir.toPath());
        File target = file(dir, cx, cy), tmp = new File(dir, cx + "_" + cy + ".tmp");
        Files.write(tmp.toPath(), data);
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        writes++;
        bytesWritten += data.length;
    }

    /** The next finished read, or null. Main thread. */
    Loaded poll() {
        return done.poll();
    }

    int pending() {
        return pending.get();
    }

    /** Waits until the queued work is done (on save / exit), at most {@code ms}. Returns false on timeout. */
    boolean flush(long ms) {
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
        while (pending.get() > 0) {
            if (System.nanoTime() > end) return false;
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return true;
    }

    private static void problem(String msg) {
        if (!warned) {
            warned = true;
            FallingLeaves.warn("leaf cache: " + msg + " (further cache problems only with verbose on)");
        } else {
            FallingLeaves.debug("leaf cache: " + msg);
        }
    }
}
