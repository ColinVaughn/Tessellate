package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.texboobcat.tessellate.compat.sable.SablePatches;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@link CompatPatchPlugin#onLoad} records for an installed mod's patches. Each case runs in
 * a fresh copy of Tessellate's classes (the disable switch is read once per class load) with a
 * stand-in {@link ModEnvironment} reporting Sable at a chosen version.
 */
class CompatPatchPluginTest {

    private static final String ANCHOR_SWITCH = "sable.SableAnchorMixin";

    @Test
    void withNothingDisabledEveryPatchWaitsForItsClass() throws Throwable {
        assertEquals(expect("PENDING", ""), onLoad("", "2.0.6+mc1.21.1"));
    }

    @Test
    void disablingTheAnchorDisablesEveryPatchItAnchors() throws Throwable {
        // The anchor never applies, so these patches never run: they must not wait forever.
        assertEquals(expect("DISABLED", "its anchor mixin " + ANCHOR_SWITCH + " is disabled"),
            onLoad(ANCHOR_SWITCH, "2.0.6"));
    }

    @Test
    void aDisabledPatchIsDisabledAndTheRestWait() throws Throwable {
        String memo = "sable.voxel-neighborhood.synchronized-memo";
        List<String> expected = new ArrayList<>();
        for (String id : sableIds()) {
            expected.add(id.equals(memo) ? id + "|DISABLED|" : id + "|PENDING|");
        }

        assertEquals(expected, onLoad(memo, "2.0.6"));
    }

    @Test
    void anUnauditedVersionIsUnsupportedPerPatch() throws Throwable {
        assertEquals(expect("UNSUPPORTED_VERSION", "sable 2.0.8 is outside [1.0.4,2.0.7]"),
            onLoad("", "2.0.8"));
    }

    @Test
    void theDisableSwitchWinsOverAnUnauditedVersion() throws Throwable {
        assertEquals(expect("DISABLED", "its anchor mixin " + ANCHOR_SWITCH + " is disabled"),
            onLoad(ANCHOR_SWITCH, "9.9.9"));
        assertEquals(expect("DISABLED", ""), onLoad("sable.*", "9.9.9"));
    }

    @Test
    void postApplyRunsATargetsPatchesOnceAndNeverThrows() throws Throwable {
        // No Mixin service here, so reading a compat mixin for its marker throws; the patches
        // must still run, and nothing may reach Mixin.
        PatchTestKit.withDisableSwitch("", loader -> {
            loader.add(modEnvironment("2.0.6"));
            Object plugin = loader.load(CompatPatchPlugin.class.getName())
                .getDeclaredConstructor().newInstance();
            PatchTestKit.invoke(plugin.getClass(), "onLoad", plugin,
                "org.texboobcat.tessellate.compat.mixin");
            Method postApply = plugin.getClass().getMethod("postApply", String.class,
                ClassNode.class, String.class, IMixinInfo.class);
            String target = SablePatches.LEVEL_ACCELERATOR;
            String mixin = "org.texboobcat.tessellate.compat.mixin.SomeCompatMixin";

            ClassNode first = ClassPatchTest.accelerator(true);
            postApply.invoke(plugin, target, first, mixin, null);
            ClassNode second = ClassPatchTest.accelerator(true);
            postApply.invoke(plugin, target, second, mixin, null);

            for (Object record : PatchTestKit.isolatedRecords(loader)) {
                String id = (String) get(record, "id");
                boolean accelerator = id.startsWith("sable.level-accelerator.");
                assertEquals(accelerator ? "APPLIED" : "PENDING", get(record, "status").toString(),
                    id);
            }
            assertTrue((PatchTestKit.method(first, "getChunk").access & Opcodes.ACC_SYNCHRONIZED)
                != 0, "the first load of the class is patched");
            assertEquals(0, PatchTestKit.method(second, "getChunk").access
                & Opcodes.ACC_SYNCHRONIZED, "patches run once, not on every class definition");
            return null;
        });
    }

    // In ledger order: sorted by id.
    private static List<String> sableIds() {
        return PatchRegistry.all().stream().map(ClassPatch::id)
            .filter(id -> id.startsWith("sable.")).sorted().toList();
    }

    private static List<String> expect(String status, String detail) {
        return sableIds().stream().map(id -> id + "|" + status + "|" + detail).toList();
    }

    // The isolated ledger after onLoad, as "id|STATUS|detail", with Sable at sableVersion.
    private static List<String> onLoad(String disable, String sableVersion) throws Throwable {
        return PatchTestKit.withDisableSwitch(disable, loader -> {
            loader.add(modEnvironment(sableVersion));
            Object plugin = loader.load(CompatPatchPlugin.class.getName())
                .getDeclaredConstructor().newInstance();
            PatchTestKit.invoke(plugin.getClass(), "onLoad", plugin,
                "org.texboobcat.tessellate.compat.mixin");
            List<String> lines = new ArrayList<>();
            for (Object record : PatchTestKit.isolatedRecords(loader)) {
                lines.add(get(record, "id") + "|" + get(record, "status") + "|"
                    + get(record, "detail"));
            }
            return lines;
        });
    }

    private static Object get(Object record, String accessor) throws ReflectiveOperationException {
        return record.getClass().getMethod(accessor).invoke(record);
    }

    // ModEnvironment.modVersion(id): Optional.of(sableVersion) for "sable", else empty.
    static ClassNode modEnvironment(String sableVersion) {
        ClassNode node = PatchTestKit.newClass(
            Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL | Opcodes.ACC_SUPER,
            ModEnvironment.class.getName().replace('.', '/'), "java/lang/Object");
        LabelNode absent = new LabelNode();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "modVersion",
                "(Ljava/lang/String;)Ljava/util/Optional;")
            .ldc("sable").aload(0)
            .invokevirtual("java/lang/String", "equals", "(Ljava/lang/Object;)Z")
            .jump(Opcodes.IFEQ, absent)
            .ldc(sableVersion)
            .invokestatic("java/util/Optional", "of", "(Ljava/lang/Object;)Ljava/util/Optional;")
            .returnTop()
            .label(absent)
            .invokestatic("java/util/Optional", "empty", "()Ljava/util/Optional;")
            .returnTop();
        return PatchTestKit.finish(node);
    }
}
