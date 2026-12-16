package pzmod.fallingleaves.demo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.scene.LeafScenes;
import pzmod.fallingleaves.core.scene.LeafScenes.Scene;
import pzmod.fallingleaves.core.scene.WindScenes.Region;

/**
 * Stage 3 scenes: PNG sequences {@code leaves_<scene>_<t>s.png}, {@code leaf_metrics.csv}, and the leaf-step
 * benchmark (plan §4: 3000 moving leaves within the 1.5 ms main-thread budget).
 */
final class LeafScenesDemo {
    private static final float[] FRAMES = {5f, 10f, 20f, 30f, 45f, 60f};

    private LeafScenesDemo() {}

    static void scenes(Path out) throws IOException {
        StringBuilder csv = new StringBuilder("scene,metric,value\n");
        for (Scene s : LeafScenes.all()) {
            long t0 = System.nanoTime();
            LeafScenes.Run run = new LeafScenes.Run(s, new LeafParams(), 1);
            for (float f : FRAMES) {
                if (f > s.totalSeconds()) break;
                run.runUntil(f);
                LeafRender.write(s, run.sim.deposit, run.sim.leaves, f, out.resolve(String.format(Locale.ROOT, "leaves_%s_%02.0fs.png", s.name(), f)));
            }
            run.runUntil(s.totalSeconds());
            var sim = run.sim;
            float emittedDensity = sim.emitted() / (64f * 64f);
            System.out.printf(Locale.ROOT, "%-7s emitted %d, lying %d, moving %d, exited %d, lifted %d  (%.1f s)%n", s.name(),
                    sim.emitted(), sim.deposit.total(), sim.leaves.count(), sim.exited(), sim.released(), (System.nanoTime() - t0) / 1e9);
            row(csv, s, "emitted", sim.emitted());
            row(csv, s, "lying", sim.deposit.total());
            row(csv, s, "exited", sim.exited());
            for (Region r : s.regions()) {
                float dens = LeafScenes.density(sim.deposit, r);
                long n = LeafScenes.countIn(sim.deposit, r);
                System.out.printf(Locale.ROOT, "        %-12s %6d leaves, %7.2f /m², %.2f × emitted density, %.1f%% of lying%n",
                        r.name(), n, dens, dens / emittedDensity, 100.0 * n / Math.max(1, sim.deposit.total()));
                row(csv, s, r.name() + " density_ratio", dens / emittedDensity);
                row(csv, s, r.name() + " share_of_lying", n / (double) Math.max(1, sim.deposit.total()));
            }
            if (s.compare() == null) {
                float[] v = LeafScenes.blockVariation(sim.deposit, s.target(), 4f);
                System.out.printf(Locale.ROOT, "        4 m blocks: cv %.3f (Poisson %.3f), mean %.1f%n", v[0], v[1], v[2]);
                row(csv, s, "block_cv", v[0]);
                row(csv, s, "block_cv_poisson", v[1]);
            } else {
                float ratio = LeafScenes.density(sim.deposit, s.target()) / Math.max(1e-3f, LeafScenes.density(sim.deposit, s.compare()));
                System.out.printf(Locale.ROOT, "        target / compare density %.1f%n", ratio);
                row(csv, s, "target_over_compare", ratio);
            }
        }
        Files.writeString(out.resolve("leaf_metrics.csv"), csv, StandardCharsets.UTF_8);
    }

    static void bench() {
        Scene s = LeafScenes.lHouse();
        LeafScenes.Run run = new LeafScenes.Run(s, new LeafParams(), 1);
        java.util.SplittableRandom r = new java.util.SplittableRandom(7);
        var sim = run.sim;
        int target = 3000;
        long nanos = 0;
        int steps = 0;
        for (int k = 0; k < 1500; k++) {
            while (sim.leaves.count() < target)
                sim.emit(2 + 60 * (float) r.nextDouble(), 2 + 60 * (float) r.nextDouble(), 1 + 9 * (float) r.nextDouble(), 0, 0, 0, 0, 0);
            if (k % LeafScenes.LEAF_STEPS_PER_WIND == 0) {
                run.wind.step(sim.params.dt * LeafScenes.LEAF_STEPS_PER_WIND);
                run.snapshot.copyFrom(run.wind);
            }
            long t0 = System.nanoTime();
            sim.step();
            if (k >= 500) {
                nanos += System.nanoTime() - t0;
                steps++;
            }
        }
        System.out.printf(Locale.ROOT, "bench: %d moving leaves + %d lying: %.3f ms per leaf step (budget 1.5 ms/frame)%n",
                target, sim.deposit.total(), nanos / 1e6 / steps);
    }

    private static void row(StringBuilder csv, Scene s, String metric, double v) {
        csv.append(String.format(Locale.ROOT, "%s,%s,%.4f%n", s.name(), metric, v));
    }
}
