package org.texboobcat.tessellate;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodNode;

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

    // Mixin tells initializers from the rest of a constructor by line numbers. If the last one calls
    // a method, javac gives the return a line of its own, and Mixin drops the initializers before it.
    @Test
    void mixinsKeepAllTheirFieldInitializers() throws Exception {
        Path classes = Path.of(Config.class.getProtectionDomain().getCodeSource().getLocation()
            .toURI());
        List<Path> files;
        try (Stream<Path> walk = Files.walk(classes)) {
            files = walk.filter(file -> file.toString().endsWith("Mixin.class")).toList();
        }
        List<String> found = new ArrayList<>();
        for (Path file : files) {
            ClassNode mixin = new ClassNode();
            new ClassReader(Files.readAllBytes(file)).accept(mixin, 0);
            if (mixin.methods.stream().anyMatch(MixinRulesTest::losesInitializers)) {
                found.add(mixin.name);
            }
        }
        assertTrue(files.size() > 0, "no mixins found");
        assertEquals(List.of(), found, "put a field that is set to a plain new object last");
    }

    private static boolean losesInitializers(MethodNode method) {
        int fields = 0;
        boolean ownLine = false;
        for (AbstractInsnNode instruction : method.instructions) {
            if (instruction.getOpcode() == Opcodes.PUTFIELD) {
                fields++;
                ownLine = false;
            } else if (instruction instanceof LineNumberNode) {
                ownLine = true;
            }
        }
        return method.name.equals("<init>") && fields > 1 && ownLine;
    }

    private static Path repositoryRoot() {
        Path directory = Path.of("").toAbsolutePath();
        while (!Files.exists(directory.resolve("settings.gradle"))) {
            directory = directory.getParent();
        }
        return directory;
    }
}
