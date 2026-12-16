package pzmod.fallingleaves.core.scene;

import pzmod.fallingleaves.core.wind.WindSampler;

/** The same wind everywhere and at every height (tests). Mutable so a test can ramp it. */
public final class UniformWind implements WindSampler {
    public float wx;
    public float wy;

    public UniformWind(float wx, float wy) {
        this.wx = wx;
        this.wy = wy;
    }

    @Override
    public void sample(float x, float y, float z, float[] out) {
        out[0] = wx;
        out[1] = wy;
    }
}
