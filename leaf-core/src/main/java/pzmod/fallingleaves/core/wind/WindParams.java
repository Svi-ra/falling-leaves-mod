package pzmod.fallingleaves.core.wind;

/**
 * Tunables of the {@link WindField} (plan §3.4). Plain mutable fields so the adapter's quality settings and the demo
 * can change them; {@link #clamp()} keeps every value in a safe range and is called by the field before each step.
 */
public final class WindParams {
    /** Width in cells of the band along the window edge that is pulled to the background wind (open boundary). */
    public int borderBandCells = 6;
    /** Relaxation rate to the background in the border band, 1/s. */
    public float borderRelax = 4f;
    /**
     * Weak relaxation to the background everywhere else, 1/s: the dissipation of deviations from the background
     * (stands in for mixing with the air above), keeps the flow driven without filling wind shadows. Dissipating the
     * velocity itself would slow the whole window down (DECISIONS D20).
     */
    public float interiorRelax = 0.1f;
    /** Vorticity confinement strength (dimensionless, scaled by the cell size). */
    public float vorticity = 0.3f;
    /** Brinkman drag of porous cells at permeability 0, 1/s (scaled by 1 − permeability). */
    public float porousDrag = 12f;
    /** Pressure iterations per step (red-black SOR, warm-started from the previous step; see DECISIONS D20). */
    public int pressureIterations = 30;
    /** Over-relaxation factor of the pressure solve, 1 = Gauss-Seidel. */
    public float sor = 1.8f;
    /** Gust strength: the background speed varies by ± this fraction. */
    public float gustAmplitude = 0.35f;
    /** Typical gust length along the wind, metres. */
    public float gustLength = 18f;
    /**
     * Obstacles at least this tall (metres) block the wind field; lower ones (curbs, low walls) only add drag.
     * The field is the air layer near the ground (plan §3.4 "Высота").
     */
    public float minBlockHeight = 0.6f;
    /** Radius in cells over which the local obstacle height for the vertical blend is taken (shelter height). */
    public int shelterRadiusCells = 16;

    public void clamp() {
        borderBandCells = clamp(borderBandCells, 1, 32);
        borderRelax = clamp(borderRelax, 0f, 50f);
        interiorRelax = clamp(interiorRelax, 0f, 5f);
        vorticity = clamp(vorticity, 0f, 5f);
        porousDrag = clamp(porousDrag, 0f, 200f);
        pressureIterations = clamp(pressureIterations, 1, 400);
        sor = clamp(sor, 1f, 1.95f);
        gustAmplitude = clamp(gustAmplitude, 0f, 0.9f);
        gustLength = clamp(gustLength, 2f, 200f);
        minBlockHeight = clamp(minBlockHeight, 0.05f, 10f);
        shelterRadiusCells = clamp(shelterRadiusCells, 0, 32);
    }

    private static float clamp(float v, float lo, float hi) {
        return Float.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
