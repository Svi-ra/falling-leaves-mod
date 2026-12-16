package pzmod.fallingleaves.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** leaf-core stays pure Java: no game, Kahlua or ZombieBuddy classes, imported or written fully qualified (plan §3.2). */
class NoPzImportsTest {
    private static final Path SRC = Path.of("src/main/java");
    private static final Pattern IMPORT = Pattern.compile("^\\s*import\\s+(static\\s+)?(zombie|se\\.krka|me\\.zed_0xff)\\..*");
    private static final Pattern QUALIFIED = Pattern.compile("\\b(zombie|se\\.krka|me\\.zed_0xff)\\.[a-z]\\w*\\.");

    @Test
    void noPzClassesInLeafCore() throws IOException {
        assertTrue(Files.isDirectory(SRC), "run from the leaf-core project dir: " + SRC.toAbsolutePath());
        List<String> bad = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SRC)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                int n = 0;
                for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    n++;
                    String code = line.replaceAll("//.*", "");
                    if (IMPORT.matcher(code).matches() || QUALIFIED.matcher(code).find())
                        bad.add(f.getFileName() + ":" + n + ": " + line.trim());
                }
            }
        }
        assertEquals(List.of(), bad, "leaf-core must not use PZ/ZombieBuddy classes");
    }
}
