package pzmod.fallingleaves.core.scene;

import pzmod.fallingleaves.core.collide.ObstacleGrid;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.leaf.LeafParticles;
import pzmod.fallingleaves.core.leaf.LeafSim;
import pzmod.fallingleaves.core.wind.WindSampler;

/**
 * Free fall of leaves in calm air (plan §3.6 targets): drops {@code n} leaves from 60 m in an empty 64 × 64 m
 * region and records, over 20 s (all still airborne, so indices are stable), the settling speed, the side-to-side
 * period and amplitude and how many leaves tumble (turn over at least once).
 */
public final class LeafFlight {
    private LeafFlight() {}

    /**
     * @param meanSink   mean downward speed after the first 3 s, m/s
     * @param period     mean time between sign changes of the horizontal velocity along the flutter plane × 2, s
     * @param amplitude  mean peak-to-peak horizontal excursion across one half-period, metres
     * @param tumbling   fraction of leaves whose pitch passed ±90° at least once
     */
    public record Result(float meanSink, float period, float amplitude, float tumbling) {}

    public static Result measure(LeafParams params, float wet, int n, int seed) {
        return measure(params, wet, n, seed, null);
    }

    public static Result measure(LeafParams params, float wet, int n, int seed, WindSampler wind) {
        ObstacleGrid g = new ObstacleGrid(512, 512, 0.125f);
        LeafSim sim = new LeafSim(g, params, n, seed);
        sim.setWind(wind);
        sim.setWetness(wet);
        java.util.SplittableRandom r = new java.util.SplittableRandom(seed);
        for (int k = 0; k < n; k++) sim.emit(32f + (float) r.nextGaussian(), 32f + (float) r.nextGaussian(), 60f, 0f, 0f, 0f, 0, wet);
        LeafParticles L = sim.leaves;
        int count = L.count();
        float dt = params.dt;
        int warm = Math.round(3f / dt), total = Math.round(20f / dt);
        float[] z0 = new float[count];
        float[] lastV = new float[count];
        float[] lastPos = new float[count];
        int[] crossings = new int[count];
        double ampSum = 0;
        int ampN = 0;
        boolean[] tumbled = new boolean[count];
        for (int s = 0; s < total; s++) {
            sim.step();
            if (L.count() != count) throw new IllegalStateException("a leaf landed or left during the flight test");
            for (int i = 0; i < count; i++) {
                float th = Math.abs(L.theta(i));
                if (th > Math.PI / 2) tumbled[i] = true;
                // horizontal velocity relative to the mean drift, along x (flutter planes are random, x is unbiased)
                float v = L.vx(i);
                if (s == warm) {
                    z0[i] = L.z(i);
                    lastV[i] = v;
                    lastPos[i] = L.x(i);
                } else if (s > warm) {
                    if ((v > 0) != (lastV[i] > 0) && Math.abs(v - lastV[i]) > 0f) {
                        crossings[i]++;
                        ampSum += Math.abs(L.x(i) - lastPos[i]);
                        ampN++;
                        lastPos[i] = L.x(i);
                    }
                    lastV[i] = v;
                }
            }
        }
        double sink = 0, per = 0;
        int perN = 0, tum = 0;
        float seconds = (total - warm) * dt;
        for (int i = 0; i < count; i++) {
            sink += (z0[i] - L.z(i)) / seconds;
            if (crossings[i] > 0) {
                per += 2.0 * seconds / crossings[i];
                perN++;
            }
            if (tumbled[i]) tum++;
        }
        return new Result((float) (sink / count), perN == 0 ? Float.NaN : (float) (per / perN),
                ampN == 0 ? 0f : (float) (ampSum / ampN), tum / (float) count);
    }
}
