package pzmod.fallingleaves.verify;

/**
 * Dev-only offline check that ZombieBuddy can apply our patches to the real game classes, without starting the game
 * (as Floppy Fabrics). Run via {@code gradlew :pz-adapter:verifyPatches}: a JVM with the ZombieBuddy agent and
 * {@code patches_jar=FallingLeaves.jar:pzmod.fallingleaves} loads each target class <em>without initialising it</em>
 * (loading triggers the transformation); the task fails on agent errors. A private config_dir keeps the user's real
 * ZombieBuddy approvals untouched.
 * <p>
 * Targets are added with each hook: D10 (Stage 5), D14 (Stage 8).
 */
public final class PatchProbe {
    private PatchProbe() {}

    public static void main(String[] args) throws Exception {
        String[] targets = {"zombie.iso.fboRenderChunk.FBORenderObjectHighlight", "zombie.audio.parameters.ParameterFootstepMaterial2"};
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        for (String t : targets) {
            Class<?> c = Class.forName(t, false, cl);
            System.out.println("[PatchProbe] loaded " + c.getName());
        }
        // our classes must be resolvable from the system loader (advice is inlined into game classes)
        Class.forName("pzmod.fallingleaves.LuaApi", false, cl);
        System.out.println("[PatchProbe] mod classes visible to system class loader");
        System.out.println("[PatchProbe] done");
    }
}
