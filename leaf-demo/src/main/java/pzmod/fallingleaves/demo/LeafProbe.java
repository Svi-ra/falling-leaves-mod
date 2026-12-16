package pzmod.fallingleaves.demo;

import java.util.Locale;
import pzmod.fallingleaves.core.leaf.LeafParams;
import pzmod.fallingleaves.core.scene.LeafFlight;

/** Prints the calm-air flight figures (settling speed, flutter period, tumbling) for dry and wet leaves. */
final class LeafProbe {
    private LeafProbe() {}

    static void run() {
        for (float wet : new float[] {0f, 1f}) {
            LeafFlight.Result r = LeafFlight.measure(new LeafParams(), wet, 400, 1);
            System.out.printf(Locale.ROOT, "flight wet=%.0f: sink %.2f m/s, period %.2f s, half-swing %.2f m, tumbling %.0f%%%n",
                    wet, r.meanSink(), r.period(), r.amplitude(), r.tumbling() * 100f);
        }
    }
}
