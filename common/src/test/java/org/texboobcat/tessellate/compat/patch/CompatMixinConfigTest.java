package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.annotation;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.value;

/**
 * The compat mixin config as a whole, and the rules every mixin in it follows. What each mod's
 * anchor mixin must list is checked by {@link CompatModuleContractTest}.
 */
class CompatMixinConfigTest {

    // A bad range would throw from shouldApplyMixin, during a class load.
    @Test
    void everyCompatMixinIsWellFormed() throws IOException {
        JsonObject config = CompatModuleContract.readConfig();
        assertEquals(0, config.getAsJsonObject("injectors").get("defaultRequire").getAsInt());
        String pkg = config.get("package").getAsString();
        Set<String> ids = new HashSet<>();
        for (JsonElement name : config.getAsJsonArray("mixins")) {
            ClassNode mixin = CompatModuleContract.readClass(pkg + "." + name.getAsString());
            AnnotationNode marker = annotation(mixin, CompatModuleContract.COMPAT_MIXIN);
            assertNotNull(marker, name + " needs @CompatMixin");
            String versions = String.valueOf(value(marker, "versions") == null ? "*"
                : value(marker, "versions"));
            assertDoesNotThrow(() -> VersionRange.parse(versions),
                name + " has a bad version range");
            String simple = mixin.name.substring(mixin.name.lastIndexOf('/') + 1);
            assertTrue(ids.add(value(marker, "mod") + "." + simple), name + " repeats an id");

            AnnotationNode target = annotation(mixin, CompatModuleContract.MIXIN);
            if (value(target, "targets") != null) {
                assertNotNull(annotation(mixin, CompatModuleContract.PSEUDO),
                    name + " targets another mod's class by name, so it needs @Pseudo");
                assertEquals(Boolean.FALSE, value(target, "remap"),
                    name + " targets another mod's class, so it needs remap = false");
            }
        }
    }

    @Test
    void theConfigRunsThePluginAndIsNotRequired() throws IOException {
        JsonObject config = CompatModuleContract.readConfig();
        assertEquals(CompatPatchPlugin.class.getName(), config.get("plugin").getAsString());
        assertEquals("org.texboobcat.tessellate.compat.mixin", config.get("package").getAsString());
        // Not required: Mixin then drops a compat mixin it cannot apply, such as one whose @Shadow
        // is missing from some release, with a warning (CompatPatchPlugin records it as failed)
        // instead of throwing MixinApplyError, which would crash the game over another mod.
        assertFalse(config.get("required").getAsBoolean(), "required");
    }

    @Test
    void bothLoadersLoadTheCompatMixinConfig() throws IOException {
        Path root = repositoryRoot();
        String fabric = Files.readString(root.resolve("fabric/src/main/templates/fabric.mod.json"));
        String neoforge = Files.readString(
            root.resolve("neoforge/src/main/templates/META-INF/neoforge.mods.toml"));

        assertTrue(fabric.contains("\"tessellate.compat.mixins.json\""), "fabric.mod.json");
        assertTrue(neoforge.contains("config = \"${mod_id}.compat.mixins.json\""),
            "neoforge.mods.toml");
    }

    private static Path repositoryRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "repository root not found from " + Path.of("").toAbsolutePath());
        return dir;
    }
}
