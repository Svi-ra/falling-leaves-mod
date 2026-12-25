package pzmod.fallingleaves.core.leaf;

import pzmod.fallingleaves.core.collide.ObstacleGrid;

/**
 * Tunables of the leaf simulation (plan §3.6–3.7). Plain mutable fields like {@code WindParams}; {@link #clamp()}
 * keeps them in a safe range and is called by {@link LeafSim} before each step. Units are SI; values were tuned
 * against the scenes of {@code leaf-demo} (docs/SIM_BASELINE.md, DECISIONS D21).
 */
public final class LeafParams {
    // --- time ---
    /** Fixed simulation step, seconds. */
    public float dt = 1f / 60f;
    /** At most this many fixed steps per frame; the rest of a long frame is dropped. */
    public int maxSubsteps = 4;
    /** Rate of the deposit pass (avalanche, wind lift-off, wetness), Hz. */
    public float depositHz = 10f;

    // --- flight: a falling plate (Tanabe–Kaneko style, simplified) ---
    public float gravity = 9.81f;
    /**
     * Quadratic drag across the plate per metre (relative speed² × this = deceleration); broadside terminal speed
     * is sqrt(g / normalDrag).
     */
    public float normalDrag = 8f;
    /** Quadratic drag along the plate, 1/m: low, so a tilted leaf glides along its slope. */
    public float tangentDrag = 0.3f;
    /** A soaked leaf is this much heavier (mass × (1 + wetMass · wetness)): it falls faster and flutters less. */
    public float wetMass = 1.0f;
    /** Aerodynamic moment turning the plate broadside to the relative flow, 1/m². */
    public float pitchStiffness = 35f;
    /** Rotational damping, 1/s, plus {@link #pitchDampingFlow} × relative speed. */
    public float pitchDamping = 5f;
    public float pitchDampingFlow = 3f;
    /** Alternating vortex-shedding moment (× relative speed²), which keeps leaves fluttering and makes them tumble. */
    public float shedTorque = 20f;
    /** Range of the shedding frequency of individual leaves, Hz: the side-to-side period is 0.5–1 s. */
    public float shedFreqMin = 1.5f;
    public float shedFreqMax = 2.8f;
    /** The aerodynamic moments saturate above this relative speed, m/s (keeps the explicit pitch step stable). */
    public float torqueSpeed = 4f;
    /** Largest drift of a leaf's flutter plane, rad/s (spiralling). */
    public float spinRate = 0.6f;
    /** Small-scale turbulence felt by single leaves: fraction of the wind speed, plus a floor in m/s. */
    public float turbulence = 0.15f;
    public float turbulenceFloor = 0.1f;

    // --- contact ---
    /** Fraction of the normal velocity kept when a flying leaf bounces off a wall. */
    public float restitution = 0.1f;
    /** Fraction of the horizontal velocity kept on landing. */
    public float landingKeep = 0.5f;
    /** A sliding leaf climbs onto a surface at most this much higher, metres; a higher step stops it (curbs). */
    public float stepUp = 0.03f;
    /** A sliding leaf falls off when the surface drops more than this, metres. */
    public float cliffDrop = 0.06f;
    /** Height above the surface at which a lying or sliding leaf feels the wind, metres. */
    public float surfaceProbe = 0.05f;

    // --- lying leaves: friction and the wind threshold ---
    /**
     * Wind speed that starts a dry leaf moving on open ground (friction {@link #muReference}), m/s: 25 km/h, about
     * Beaufort 4, where loose paper starts to move (D40).
     */
    public float dryThreshold = 7f;
    /** Wet leaves stick: the threshold speed is × (1 + wetGrip · wetness). */
    public float wetGrip = 0.8f;
    /** Static friction per {@link ObstacleGrid} surface type (ground, asphalt, curb, roof, wall, fence, vehicle). */
    public final float[] muSurface = {0.6f, 0.45f, 0.5f, 0.5f, 0.6f, 0.6f, 0.35f};
    /** Static friction of a leaf on a covering layer of leaves. */
    public float muLeaves = 0.7f;
    /** Friction of the reference surface for {@link #dryThreshold} (open ground). */
    public float muReference = 0.6f;
    /** Kinetic / static friction. */
    public float kineticRatio = 0.6f;
    /** A subcell with at least this many leaves is a leaf surface for friction. */
    public int coverLeaves = 20;
    /** Below this speed a sliding leaf counts as still, m/s; still for {@link #restTime} s it lies down. */
    public float restSpeed = 0.05f;
    public float restTime = 0.25f;
    /** Sliding leaves hop up into the air above liftFactor × threshold, at liftRate × (excess ratio) per second. */
    public float liftFactor = 1.8f;
    public float liftRate = 0.5f;
    /**
     * Rising air (a vehicle's tail, D42) tears at leaves harder than its mean speed: for lifting it counts this many
     * times on top of the horizontal wind.
     */
    public float stirGust = 2.5f;
    /** Rate at which rising air takes up exposed leaves at twice their threshold speed, 1/s. */
    public float stirRate = 3f;
    /** Upward speed of a hop, m/s (× 0.5..1.5). */
    public float liftKick = 1.0f;

    // --- tumbling along the ground (D48) ---
    /** Half the side of the leaf plate, metres: a leaf standing on its edge has its centre this high. */
    public float leafHalf = 0.1f;
    /** A leaf moving along the ground faster than this turns over its leading edge, m/s; slower it falls flat. */
    public float rollStart = 0.25f;
    /** Fastest turning over on the ground, rad/s (rolling without slip: π turns per plate length would blur). */
    public float rollMax = 20f;
    /** Ground leaves faster than hopStart m/s bounce, hopRate times per second and m/s above it (at most 1.5 m/s counts; wet: hardly). */
    public float hopStart = 0.8f;
    public float hopRate = 1.5f;
    /** Upward speed of such a bounce, m/s (× 0.5..1.5). */
    public float hopKick = 0.9f;
    /** Fall of a bouncing leaf, m/s²: the air carries it, so less than {@link #gravity}. */
    public float hopGravity = 5f;

    // --- deposit ---
    /** Thickness one leaf adds to its subcell, metres (0.003 m² leaf, ~3 mm loose, over 0.0156 m²). */
    public float leafLayer = 0.0006f;
    /** Angle of repose of a leaf pile, degrees. */
    public float reposeDeg = 40f;
    /** Floor drops above this (roof edges) spill leaves as falling particles instead of moving them, metres. */
    public float cliffHeight = 0.4f;
    /** Lift-off rate from a deposit: leaves per second per exposed leaf at twice the threshold speed. */
    public float remobilizeRate = 0.5f;
    /** Only the top of a pile is exposed to the wind: at most this many leaves per subcell count. */
    public int exposedLeaves = 40;
    /** At most this many leaves leave one subcell per deposit pass. */
    public int maxReleasePerCell = 4;

    // --- edges and layers (D31) ---
    /** How far a wall, fence or curb shelters the ground in front of it ({@code ShelterMap}), metres. */
    public float shelterRadius = 1.5f;
    /**
     * Lying and sliding leaves grip harder in shelter: the wind threshold is × (1 + shelterGrip · shelter), so a pile
     * at the foot of a wall stays while open ground is swept.
     */
    public float shelterGrip = 2f;
    /**
     * Layer growth: a sliding leaf catches on a bank edge more than this many leaves (one covering layer) high and
     * stops in front of it; a leaf coming to rest on such a step slides down off it. Banks grow outwards in layers.
     */
    public int settleLeaves = 3;
    /** At most this many times a leaf slides on down the layers before it lies where it stopped. */
    public int settleHops = 3;
    /**
     * Creep below the lift-off threshold: gusts set lying leaves sliding a short way downwind at this rate (per
     * exposed leaf and second at the threshold speed), from {@link #creepStart} × threshold up; open ground is swept.
     */
    public float creepRate = 0.05f;
    public float creepStart = 0.75f;
    /**
     * Eddies at walls: lying leaves within {@link #attractRadius} of a wall, fence, curb or car slide towards it at
     * up to this rate per exposed leaf and second (full in the nearer half of the radius) — also inside a wind
     * shadow, where the mean wind leaves them scattered. Only in a wind worth it: nothing below {@link #eddyStart} ×
     * the threshold speed of the leaf (wet leaves: higher), growing quadratically to the full rate at the threshold.
     */
    public float eddyRate = 0.05f;
    public float eddyStart = 0.75f;
    /** A creeping leaf slides this far (uniform), metres. */
    public float creepDistMin = 0.15f;
    public float creepDistMax = 0.5f;
    /** Reach of the eddy pull towards obstacles, metres. */
    public float attractRadius = 4f;

    // --- raked piles (D34) ---
    /**
     * A raked pile is loose: a leaf in it takes this many times the room of a leaf lying flat ({@link #leafLayer}).
     * The pile is shaped and drawn with it (visual thickness = count · leafLayer · pileBulk); the deposit keeps plain
     * counts, so its slope in leaf layers is pileBulk times shallower and {@code relax} leaves the pile alone.
     */
    public float pileBulk = 4f;
    /** Side slope of a raked pile, degrees (loose dry leaves). */
    public float pileSlopeDeg = 35f;

    /**
     * Time constants, seconds, for a leaf to take on the wetness given to {@link LeafSim#setWetness} from below and
     * from above. That value itself changes over game hours ({@link GroundWetness}); this only blends in leaves that
     * come with another one (a sack, a saved chunk).
     */
    public float wettingTime = 60f;
    public float dryingTime = 60f;
    /** Rot (plan §3.7): half-life of a dry lying leaf in game days; wet leaves rot {@code wetRot} times faster. */
    public float rotHalfLifeDays = 21f;
    public float wetRot = 3f;
    /** Game days for a lying leaf's colour to go from green to brown (the whole atlas range). */
    public float browningDays = 5f;

    public void clamp() {
        dt = clamp(dt, 1f / 240f, 0.1f);
        maxSubsteps = clamp(maxSubsteps, 1, 16);
        depositHz = clamp(depositHz, 1f, 60f);
        gravity = clamp(gravity, 0f, 50f);
        normalDrag = clamp(normalDrag, 0.5f, 100f);
        tangentDrag = clamp(tangentDrag, 0f, normalDrag);
        wetMass = clamp(wetMass, 0f, 5f);
        pitchStiffness = clamp(pitchStiffness, 0f, 200f);
        pitchDamping = clamp(pitchDamping, 0f, 50f);
        pitchDampingFlow = clamp(pitchDampingFlow, 0f, 20f);
        shedTorque = clamp(shedTorque, 0f, 100f);
        shedFreqMin = clamp(shedFreqMin, 0.05f, 10f);
        shedFreqMax = clamp(shedFreqMax, shedFreqMin, 10f);
        torqueSpeed = clamp(torqueSpeed, 0.5f, 20f);
        spinRate = clamp(spinRate, 0f, 10f);
        turbulence = clamp(turbulence, 0f, 1f);
        turbulenceFloor = clamp(turbulenceFloor, 0f, 2f);
        restitution = clamp(restitution, 0f, 1f);
        landingKeep = clamp(landingKeep, 0f, 1f);
        stepUp = clamp(stepUp, 0f, 0.5f);
        cliffDrop = clamp(cliffDrop, stepUp, 1f);
        surfaceProbe = clamp(surfaceProbe, 0f, 1f);
        dryThreshold = clamp(dryThreshold, 0.1f, 50f);
        wetGrip = clamp(wetGrip, 0f, 5f);
        for (int k = 0; k < muSurface.length; k++) muSurface[k] = clamp(muSurface[k], 0.01f, 2f);
        muLeaves = clamp(muLeaves, 0.01f, 2f);
        muReference = clamp(muReference, 0.01f, 2f);
        kineticRatio = clamp(kineticRatio, 0f, 1f);
        coverLeaves = clamp(coverLeaves, 1, 1000);
        restSpeed = clamp(restSpeed, 0.001f, 1f);
        restTime = clamp(restTime, 0f, 5f);
        liftFactor = clamp(liftFactor, 1f, 10f);
        liftRate = clamp(liftRate, 0f, 20f);
        liftKick = clamp(liftKick, 0f, 10f);
        stirGust = clamp(stirGust, 0f, 10f);
        stirRate = clamp(stirRate, 0f, 20f);
        leafHalf = clamp(leafHalf, 0.005f, 1f);
        rollStart = clamp(rollStart, 0.01f, 10f);
        rollMax = clamp(rollMax, 0f, 60f);
        hopStart = clamp(hopStart, 0f, 50f);
        hopRate = clamp(hopRate, 0f, 20f);
        hopKick = clamp(hopKick, 0f, 10f);
        hopGravity = clamp(hopGravity, 0.5f, 50f);
        leafLayer = clamp(leafLayer, 1e-5f, 0.05f);
        reposeDeg = clamp(reposeDeg, 5f, 80f);
        cliffHeight = clamp(cliffHeight, 0.05f, 10f);
        remobilizeRate = clamp(remobilizeRate, 0f, 20f);
        exposedLeaves = clamp(exposedLeaves, 1, 10000);
        maxReleasePerCell = clamp(maxReleasePerCell, 0, 1000);
        shelterRadius = clamp(shelterRadius, 0.25f, 4f);
        shelterGrip = clamp(shelterGrip, 0f, 10f);
        settleLeaves = clamp(settleLeaves, 1, 1000);
        settleHops = clamp(settleHops, 0, 32);
        creepRate = clamp(creepRate, 0f, 10f);
        creepStart = clamp(creepStart, 0f, 0.99f);
        eddyRate = clamp(eddyRate, 0f, 50f);
        eddyStart = clamp(eddyStart, 0f, 0.99f);
        attractRadius = clamp(attractRadius, 0.25f, 10f);
        creepDistMin = clamp(creepDistMin, 0.01f, 3f);
        creepDistMax = clamp(creepDistMax, creepDistMin, 3f);
        pileBulk = clamp(pileBulk, 1f, 50f);
        pileSlopeDeg = clamp(pileSlopeDeg, 5f, 70f);
        wettingTime = clamp(wettingTime, 1f, 1e6f);
        dryingTime = clamp(dryingTime, 1f, 1e7f);
        rotHalfLifeDays = clamp(rotHalfLifeDays, 0.1f, 10000f);
        wetRot = clamp(wetRot, 1f, 100f);
        browningDays = clamp(browningDays, 0.1f, 10000f);
    }

    private static float clamp(float v, float lo, float hi) {
        return Float.isNaN(v) ? lo : Math.max(lo, Math.min(hi, v));
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
