package org.texboobcat.tessellate;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MixinRulesTest {

    private static final Pattern EXCLUSIVE = Pattern.compile("(?m)^\\s*@(Redirect|Overwrite)\\b");

    // Only one mod can redirect a call: the game crashes at startup, or one of the two mods
    // silently loses its change. MixinExtras' injectors stack.
    @Test
    void noMixinRedirectsOrOverwrites() throws IOException {
        List<String> found = new ArrayList<>();
        int mixins = 0;
        for (String module : List.of("common", "fabric", "neoforge")) {
            Path sources = repositoryRoot().resolve(module).resolve("src/main/java");
            List<Path> files;
            try (Stream<Path> walk = Files.walk(sources)) {
                files = walk.filter(file -> file.toString().endsWith("Mixin.java")).toList();
            }
            for (Path file : files) {
                mixins++;
                if (EXCLUSIVE.matcher(Files.readString(file)).find()) {
                    found.add(module + ": " + file.getFileName());
                }
            }
        }
        assertTrue(mixins > 0, "no mixins found");
        assertEquals(List.of(), found, "use @WrapOperation, @WrapWithCondition or "
            + "@ModifyExpressionValue instead");
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.exists(directory.resolve("settings.gradle"))) {
            directory = directory.getParent();
        }
        return directory;
    }
}
