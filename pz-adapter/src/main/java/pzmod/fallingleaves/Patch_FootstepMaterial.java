package pzmod.fallingleaves;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.audio.parameters.ParameterFootstepMaterial2;

/**
 * {@code public float ParameterFootstepMaterial2.calculateCurrentValue()} — ParameterFootstepMaterial2.java:20 (42.23),
 * no overloads. Returns {@code getMaterial().label}: 0 None … 5 Leaves (:56-62). {@code getMaterial()} is private and
 * returns a package-private enum, so the public float method is the hook (RECON §6, DECISIONS D14). No other Java mod
 * in the Workshop patches this class (RECON §8). Exit hook: vanilla decides first, we only replace a 0.
 */
@Patch(className = "zombie.audio.parameters.ParameterFootstepMaterial2", methodName = "calculateCurrentValue")
public final class Patch_FootstepMaterial {
    private Patch_FootstepMaterial() {}

    @Patch.OnExit
    public static void exit(@Patch.This ParameterFootstepMaterial2 self, @Patch.Return(readOnly = false) float value) {
        value = Hooks.onFootstepMaterial(self, value);
    }
}
