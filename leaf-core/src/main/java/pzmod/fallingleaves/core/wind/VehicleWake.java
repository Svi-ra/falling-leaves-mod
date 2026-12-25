package pzmod.fallingleaves.core.wind;

/**
 * Air dragged along by moving vehicles (plan §3.6, DECISIONS D39), added on top of another {@link WindSampler}: each
 * body pushes air ahead and to its sides and pulls a trail behind it that gets longer with speed, so the leaves on
 * the road lift and chase the car. An analytic shape per body, not part of the {@link WindField}: a car crosses a
 * wind cell in a fraction of the field's step, and stamping it as an obstacle would leave ghosts of it behind.
 *
 * <p>Main thread: {@link #begin}, {@link #add} per body, then sample. No allocation.
 */
public final class VehicleWake implements WindSampler {
    public static final int MAX = 16;
    /** Slower bodies make no wake, m/s. */
    public static final float MIN_SPEED = 1f;
    private static final float MAX_SPEED = 25f;
    /** Share of the body's speed the air next to it takes on, along the motion and outwards. */
    private static final float CARRY = 0.7f, PUSH = 0.6f;
    /** Reach of the bow push ahead of the body and beside it, metres. */
    private static final float AHEAD = 1.5f, BESIDE = 1.1f;
    /** The trail widens by this per metre behind the body. */
    private static final float SPREAD = 0.12f;
    /** Full strength up to here, none from {@link #TOP}, metres above the floor. */
    private static final float FULL = 1.4f, TOP = 3f;
    /** Upward flow in the tail as a share of the body's speed: the air closing in behind the body rolls up (D42). */
    private static final float RISE = 0.45f;

    private final float[] cx = new float[MAX], cy = new float[MAX], dx = new float[MAX], dy = new float[MAX];
    private final float[] speed = new float[MAX], halfL = new float[MAX], halfW = new float[MAX], trail = new float[MAX];
    private WindSampler base;
    private int count;
    // box around every wake: nearly all samples end here
    private float minX, minY, maxX, maxY;

    /** Starts a frame without bodies over {@code wind}. */
    public void begin(WindSampler wind) {
        base = wind;
        count = 0;
        minX = minY = Float.POSITIVE_INFINITY;
        maxX = maxY = Float.NEGATIVE_INFINITY;
    }

    /**
     * A body centred at world metres {@code (x, y)} moving at {@code (vx, vy)} m/s; false when it is too slow or
     * {@link #MAX} bodies are in already.
     */
    public boolean add(float x, float y, float vx, float vy, float halfLength, float halfWidth) {
        float v = (float) Math.sqrt(vx * vx + vy * vy);
        if (count == MAX || !(v >= MIN_SPEED) || Float.isInfinite(v)) return false;
        int k = count++;
        cx[k] = x;
        cy[k] = y;
        dx[k] = vx / v;
        dy[k] = vy / v;
        speed[k] = v = Math.min(v, MAX_SPEED);
        halfL[k] = halfLength;
        halfW[k] = halfWidth;
        trail[k] = 3f + 0.6f * v;
        float r = halfLength + trail[k] + halfWidth + BESIDE + SPREAD * trail[k];
        minX = Math.min(minX, x - r);
        maxX = Math.max(maxX, x + r);
        minY = Math.min(minY, y - r);
        maxY = Math.max(maxY, y + r);
        return true;
    }

    /**
     * The rising air of the tails: strongest just behind the body, gone at the end of the trail and at its sides, in
     * uneven billows, so the leaves come up in clouds and not as a sheet.
     */
    @Override
    public float lift(float x, float y, float z) {
        if (z >= TOP || x < minX || x > maxX || y < minY || y > maxY) return 0f;
        float up = 0f;
        for (int k = 0; k < count; k++) {
            float rx = x - cx[k], ry = y - cy[k];
            float along = rx * dx[k] + ry * dy[k], behind = -halfL[k] - along;
            if (behind <= -halfL[k] || behind >= trail[k]) continue; // from the middle of the body to the trail's end
            float n = (ry * dx[k] - rx * dy[k]) / (halfW[k] + BESIDE + SPREAD * Math.max(0f, behind));
            if (n <= -1f || n >= 1f) continue;
            float a = behind < 0f ? 1f + behind / halfL[k] : 1f - behind / trail[k];
            up = Math.max(up, RISE * speed[k] * a * (1f - n * n));
        }
        if (up <= 0f) return 0f;
        float billow = 0.75f + 0.25f * (float) (Math.sin(1.9 * x + 0.7 * y) + Math.sin(2.3 * y - 1.1 * x)) * 0.5f;
        return up * billow * (z <= FULL ? 1f : (TOP - z) / (TOP - FULL));
    }

    @Override
    public boolean lifts() {
        return count > 0;
    }

    public int count() {
        return count;
    }

    @Override
    public void sample(float x, float y, float z, float[] out) {
        base.sample(x, y, z, out);
        if (z >= TOP || x < minX || x > maxX || y < minY || y > maxY) return;
        float fade = z <= FULL ? 1f : (TOP - z) / (TOP - FULL);
        for (int k = 0; k < count; k++) {
            float rx = x - cx[k], ry = y - cy[k];
            float along = rx * dx[k] + ry * dy[k], side = ry * dx[k] - rx * dy[k];
            float a, width = halfW[k] + BESIDE, push = PUSH;
            if (along > halfL[k]) {
                a = 1f - (along - halfL[k]) / AHEAD;
            } else if (along >= -halfL[k]) {
                a = 1f;
            } else {
                float behind = -halfL[k] - along;
                a = 1f - behind / trail[k];
                width += SPREAD * behind;
                push = PUSH * a; // the trail closes in: hardly any push sideways
            }
            float n = side / width;
            if (a <= 0f || n <= -1f || n >= 1f) continue;
            float s = speed[k] * a * (1f - n * n) * fade;
            float f = CARRY * s, o = push * n * s;
            out[0] += f * dx[k] - o * dy[k];
            out[1] += f * dy[k] + o * dx[k];
        }
    }
}
