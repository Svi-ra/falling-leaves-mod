package pzmod.fallingleaves;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Advice bodies are inlined into game classes, so they may only call public code (DECISIONS D28): every
 * {@code Patch_*} class calls into {@link Hooks} and nothing else of ours, and every Hooks method is public static.
 */
class PatchAccessTest {
    private static final Path JAVA = Path.of("src/main/java/pzmod/fallingleaves");
    private static final Pattern CALL = Pattern.compile("\\b([A-Z]\\w*)\\.\\w+\\(");

    @Test
    void patchesCallOnlyPublicHooks() throws Exception {
        List<String> bad = new ArrayList<>();
        int patches = 0;
        try (Stream<Path> files = Files.list(JAVA)) {
            for (Path f : files.filter(p -> p.getFileName().toString().startsWith("Patch_")).toList()) {
                patches++;
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String code = line.replaceAll("//.*", "").replaceAll("@[\\w.]+\\([^)]*\\)", "");
                    if (code.trim().startsWith("*") || code.trim().startsWith("/*") || code.trim().startsWith("@")) continue;
                    Matcher m = CALL.matcher(code);
                    while (m.find())
                        if (!m.group(1).equals("Hooks")) bad.add(f.getFileName() + ": " + code.trim());
                }
            }
        }
        assertTrue(patches > 0);
        assertEquals(List.of(), bad);
        assertTrue(Modifier.isPublic(Hooks.class.getModifiers()));
        for (Method m : Hooks.class.getDeclaredMethods())
            if (!m.isSynthetic()) assertTrue(Modifier.isPublic(m.getModifiers()) && Modifier.isStatic(m.getModifiers()), m.toString());
    }
}
