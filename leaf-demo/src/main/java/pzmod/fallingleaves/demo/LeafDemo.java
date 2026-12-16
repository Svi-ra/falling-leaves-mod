package pzmod.fallingleaves.demo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import pzmod.fallingleaves.core.LeafCore;
import pzmod.fallingleaves.core.scene.WindScenes;
import pzmod.fallingleaves.core.scene.WindScenes.Region;
import pzmod.fallingleaves.core.scene.WindScenes.Scene;
import pzmod.fallingleaves.core.wind.WindField;
import pzmod.fallingleaves.core.wind.WindParams;

/**
 * Headless dev harness ({@code gradlew :leaf-demo:run}, optional arg {@code wind | bench | flight | leaves |
 * leafbench}). Writes to {@code demo-out/} (git-ignored): {@code wind_<scene>.png} (speed + arrows | vorticity),
 * {@code wind_metrics.csv}, {@code leaves_<scene>_<t>s.png} and {@code leaf_metrics.csv}; prints the wind-step and
 * leaf-step benchmarks (plan §4: ≤ 3 ms per 128 × 128 wind step, ≤ 1.5 ms per frame for 3000 leaves) and the
 * calm-air flight figures.
 */
public final class LeafDemo {
    private LeafDemo() {}

    public static void main(String[] args) throws IOException {
        String what = args.length > 0 ? args[0] : "all";
        Path out = Path.of("demo-out");
        Files.createDirectories(out);
        System.out.println("leaf-demo (format " + LeafCore.FORMAT_VERSION + ") -> " + out.toAbsolutePath());
        if (what.equals("all") || what.equals("wind")) windScenes(out);
        if (what.equals("all") || what.equals("bench")) windBench();
        if (what.equals("all") || what.equals("flight")) LeafProbe.run();
        if (what.equals("all") || what.equals("leaves")) LeafScenesDemo.scenes(out);
        if (what.equals("all") || what.equals("bench") || what.equals("leafbench")) LeafScenesDemo.bench();
    }

    private static void windScenes(Path out) throws IOException {
        StringBuilder csv = new StringBuilder("scene,region,metric,value\n");
        for (Scene s : WindScenes.all()) {
            WindField f = WindScenes.run(s, new WindParams(), WindScenes.SPIN_UP_STEPS, 1);
            WindRender.write(f, s, out.resolve("wind_" + s.name() + ".png"));
            float bg = (float) Math.hypot(s.windX(), s.windY());
            System.out.printf(Locale.ROOT, "%-7s max|div| %.2e 1/s%n", s.name(), f.maxDivergence());
            for (Region r : s.regions()) {
                float ratio = WindScenes.meanSpeed(f, r) / bg;
                float vort = WindScenes.maxVorticity(f, r);
                System.out.printf(Locale.ROOT, "        %-22s speed/U %.2f  max|curl| %.2f 1/s%n", r.name(), ratio, vort);
                csv.append(String.format(Locale.ROOT, "%s,%s,speed_ratio,%.4f%n", s.name(), r.name(), ratio));
                csv.append(String.format(Locale.ROOT, "%s,%s,max_vorticity,%.4f%n", s.name(), r.name(), vort));
            }
        }
        Files.writeString(out.resolve("wind_metrics.csv"), csv, StandardCharsets.UTF_8);
    }

    private static void windBench() {
        WindParams p = new WindParams();
        double full = benchStep(p);
        System.out.printf(Locale.ROOT, "bench: wind %dx%d, %d pressure iterations: %.3f ms/step (budget 3 ms)%n",
                WindScenes.CELLS, WindScenes.CELLS, p.pressureIterations, full);
        // rough breakdown: what each stage costs, by switching it off
        WindParams noPressure = new WindParams();
        noPressure.pressureIterations = 1;
        WindParams noVort = new WindParams();
        noVort.vorticity = 0f;
        WindParams noGust = new WindParams();
        noGust.gustAmplitude = 0f;
        System.out.printf(Locale.ROOT, "       pressure %.3f, vorticity %.3f, gusts %.3f ms%n",
                full - benchStep(noPressure), full - benchStep(noVort), full - benchStep(noGust));
    }

    private static double benchStep(WindParams p) {
        WindField f = WindScenes.run(WindScenes.lHouse(), p, 300, 1); // warm-up / JIT
        int steps = 400;
        long t0 = System.nanoTime();
        for (int k = 0; k < steps; k++) f.step(WindScenes.DT);
        return (System.nanoTime() - t0) / 1e6 / steps;
    }
}
