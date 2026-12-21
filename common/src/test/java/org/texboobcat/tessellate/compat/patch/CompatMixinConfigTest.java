package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.annotation;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.value;

/**
 * Every {@link ClassPatch} target must be listed by an anchor mixin for the same mod and
 * versions, or the patch silently never runs.
 */
class CompatMixinConfigTest {

    @Test
    void everyPatchTargetHasAnAnchor() throws IOException {
        JsonObject config = CompatModuleContract.readConfig();
        assertEquals(CompatPatchPlugin.class.getName(), config.get("plugin").getAsString());
        String pkg = config.get("package").getAsString();

        // target class -> "mod versions" of the compat mixins that list it
        Map<String, List<String>> anchors = new HashMap<>();
        for (JsonElement name : config.getAsJsonArray("mixins")) {
            ClassNode mixin = CompatModuleContract.readClass(pkg + "." + name.getAsString());
            AnnotationNode marker = annotation(mixin, CompatModuleContract.COMPAT_MIXIN);
            assertNotNull(marker, name + " needs @CompatMixin");
            String owner = value(marker, "mod") + " " + value(marker, "versions");
            AnnotationNode target = annotation(mixin, CompatModuleContract.MIXIN);
            Object targets = value(target, "targets");
            if (targets instanceof List<?> list) {
                for (Object className : list) {
                    anchors.computeIfAbsent(String.valueOf(className), key -> new ArrayList<>())
                        .add(owner);
                }
            }
        }

        for (ClassPatch patch : PatchRegistry.all()) {
            List<String> owners = anchors.getOrDefault(patch.target(), List.of());
            assertTrue(owners.contains(patch.modId() + " " + patch.versions()),
                patch.id() + " targets " + patch.target() + ", which no compat mixin for "
                    + patch.modId() + " " + patch.versions() + " lists (found " + owners + ")");
        }
    }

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
    void injectorCheckFindsHandlersTheTargetNeverCalls() {
        ClassNode target = new ClassNode();
        target.name = "test/Target";
        MethodNode caller = new MethodNode(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        caller.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "test/Target",
            "handler$zza000$tessellate$applied", "()V", false));
        caller.instructions.add(new InsnNode(Opcodes.RETURN));
        target.methods.add(caller);
        // Mixin marks the handler it copies into the target with the mixin it came from.
        MethodNode merged = new MethodNode(Opcodes.ACC_PRIVATE,
            "handler$zza000$tessellate$applied", "()V", null, null);
        AnnotationNode mergedFrom = new AnnotationNode(
            "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;");
        mergedFrom.values = new ArrayList<>(List.of("mixin", "test.TestMixin"));
        merged.visibleAnnotations = new ArrayList<>(List.of(mergedFrom));
        target.methods.add(merged);

        ClassNode mixin = new ClassNode();
        mixin.name = "test/TestMixin";
        mixin.methods.add(injector("tessellate$applied"));
        mixin.methods.add(injector("tessellate$missed"));
        MethodNode shadow = new MethodNode(Opcodes.ACC_PUBLIC, "shadowed", "()V", null, null);
        shadow.visibleAnnotations = new ArrayList<>(List.of(
            new AnnotationNode("Lorg/spongepowered/asm/mixin/Shadow;")));
        mixin.methods.add(shadow);

        assertTrue(InjectorCheck.hasInjectors(mixin));
        assertEquals(List.of("tessellate$missed"), InjectorCheck.missing(target, mixin));
    }

    @Test
    void ledgerSummarizesPerMod() {
        PatchLedger.clear();
        try {
            PatchLedger.modVersion("sable", "2.0.6");
            PatchLedger.record(new PatchRecord("sable.a.b", "sable", "x", PatchRecord.Status.APPLIED,
                "", List.of()));
            PatchLedger.record(new PatchRecord("sable.c.d", "sable", "y", PatchRecord.Status.FAILED,
                "gone", List.of()));
            PatchLedger.record(new PatchRecord("sable.e.f", "sable", "z", PatchRecord.Status.PENDING,
                "", List.of()));
            assertEquals(List.of("sable 2.0.6: 1/3 applied, 1 not loaded yet (sable.c.d failed)"),
                PatchLedger.summary());
        } finally {
            PatchLedger.clear();
        }
    }

    private static MethodNode injector(String name) {
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        method.visibleAnnotations = new ArrayList<>(List.of(
            new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;")));
        return method;
    }
}
