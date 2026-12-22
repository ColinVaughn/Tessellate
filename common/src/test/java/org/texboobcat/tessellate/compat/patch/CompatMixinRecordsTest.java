package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfig;
import org.spongepowered.asm.mixin.extensibility.IMixinErrorHandler.ErrorAction;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.IsolatedLoader;

import java.lang.reflect.Constructor;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What {@link CompatPatchPlugin} records for a plain {@link CompatMixin}: every compat mixin of an
 * installed mod has one ledger record, like every {@link ClassPatch}. Each case runs in a fresh
 * copy of Tessellate's classes with Sable reported at a chosen version, and reads mixin classes
 * from stand-ins rather than through a Mixin service.
 */
class CompatMixinRecordsTest {

    private static final String SABLE_RANGE = "[1.0.4,2.0.6]";
    private static final String TICK_MIXIN = "test.compat.TickMixin";
    private static final String TICK_ID = "sable.TickMixin";
    private static final String MERGED =
        "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    // ---- Gating: what shouldApplyMixin records ----

    @Test
    void aCompatMixinInRangeWaitsForItsTarget() throws Throwable {
        Run run = run("", "2.0.6", mixin(TICK_MIXIN, "sable", SABLE_RANGE));

        assertTrue(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|PENDING|"), run.ledger(TICK_ID));
    }

    @Test
    void aDisabledCompatMixinIsRecordedDisabled() throws Throwable {
        Run run = run(TICK_ID, "2.0.6", mixin(TICK_MIXIN, "sable", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|DISABLED|"), run.ledger(TICK_ID));
    }

    @Test
    void aCompatMixinOutsideItsRangeIsRecordedUnsupported() throws Throwable {
        Run run = run("", "2.0.7", mixin(TICK_MIXIN, "sable", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|UNSUPPORTED_VERSION|sable 2.0.7 is outside "
            + SABLE_RANGE), run.ledger(TICK_ID));
    }

    @Test
    void theDisableSwitchWinsOverAnUnsupportedVersion() throws Throwable {
        Run run = run("sable.*", "9.9.9", mixin(TICK_MIXIN, "sable", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|DISABLED|"), run.ledger(TICK_ID));
    }

    @Test
    void aVersionPrefixIsRemovedBeforeTheRangeIsChecked() throws Throwable {
        Run run = run("", "1.21.1-2.0.6", prefixed(TICK_MIXIN, "1.21.1-", SABLE_RANGE));

        assertTrue(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|PENDING|"), run.ledger(TICK_ID));
    }

    @Test
    void aPrefixedVersionOutsideTheRangeIsRecordedUnsupported() throws Throwable {
        Run run = run("", "1.21.1-2.0.7", prefixed(TICK_MIXIN, "1.21.1-", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|UNSUPPORTED_VERSION|sable 1.21.1-2.0.7 is outside "
            + "1.21.1-" + SABLE_RANGE), run.ledger(TICK_ID));
    }

    @Test
    void aVersionWithoutThePrefixIsRecordedUnsupported() throws Throwable {
        Run run = run("", "1.21.4-2.0.6", prefixed(TICK_MIXIN, "1.21.1-", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|UNSUPPORTED_VERSION|sable 1.21.4-2.0.6 is outside "
            + "1.21.1-" + SABLE_RANGE), run.ledger(TICK_ID));
    }

    @Test
    void anyVersionWithThePrefixIsInTheAnyRange() throws Throwable {
        Run any = run("", "1.21.1-9.9.9", prefixed(TICK_MIXIN, "1.21.1-", "*"));
        assertTrue(any.shouldApply("test.A", TICK_MIXIN));

        Run other = run("", "1.21.4-9.9.9", prefixed(TICK_MIXIN, "1.21.1-", "*"));
        assertFalse(other.shouldApply("test.A", TICK_MIXIN));
    }

    @Test
    void withoutAPrefixAMinecraftPrefixedVersionIsStillRefused() throws Throwable {
        Run run = run("", "1.21.1-2.0.6", mixin(TICK_MIXIN, "sable", SABLE_RANGE));

        assertFalse(run.shouldApply("test.A", TICK_MIXIN));
        assertEquals(List.of(TICK_ID + "|UNSUPPORTED_VERSION|sable 1.21.1-2.0.6 is outside "
            + SABLE_RANGE), run.ledger(TICK_ID));
    }

    @Test
    void aCompatMixinForAModNotInstalledIsNotRecorded() throws Throwable {
        Run run = run("", "2.0.6", mixin("test.compat.OtherMixin", "othermod", "[1.0,2.0]"));

        assertFalse(run.shouldApply("test.A", "test.compat.OtherMixin"));
        assertEquals(List.of(), run.ledger("othermod."));
    }

    @Test
    void anAnchorIsNotRecordedItsPatchesAre() throws Throwable {
        String anchor = "org.texboobcat.tessellate.compat.mixin.SableAnchorMixin";
        Run run = run("", "2.0.6", CompatModuleContract.readClass(anchor));

        assertTrue(run.shouldApply("dev.ryanhcode.sable.util.LevelAccelerator", anchor));
        assertEquals(List.of(), run.ledger("sable.SableAnchorMixin"));
    }

    @Test
    void aMixinWithoutTheMarkerIsAppliedAndNotRecorded() throws Throwable {
        ClassNode plain = PatchTestKit.newClass("test/compat/PlainMixin");
        Run run = run("", "2.0.6", plain);

        assertTrue(run.shouldApply("test.A", "test.compat.PlainMixin"));
        assertEquals(List.of(), run.ledger("sable.PlainMixin"));
    }

    // ---- Checking injectors: what postApply records ----

    @Test
    void aMixinWithoutInjectorsIsAppliedOnceItApplies() throws Throwable {
        ClassNode accessor = mixin(TICK_MIXIN, "sable", SABLE_RANGE);
        Run run = run("", "2.0.6", accessor);
        run.shouldApply("test.A", TICK_MIXIN);

        run.postApply("test.A", target("test/A", Map.of()), accessor, "test/A");

        assertEquals(List.of(TICK_ID + "|APPLIED|"), run.ledger(TICK_ID));
    }

    @Test
    void aHandlerForEachTargetIsNotAMiss() throws Throwable {
        // Each handler is written for one of the two targets.
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onA", "onB");
        Run run = run("", "2.0.6", tick);
        run.shouldApply("test.A", TICK_MIXIN);

        run.postApply("test.A", target("test/A", Map.of("onA", true, "onB", false)), tick,
            "test/A", "test/B");
        List<String> afterA = run.ledger(TICK_ID);
        run.postApply("test.B", target("test/B", Map.of("onA", false, "onB", true)), tick,
            "test/A", "test/B");

        assertEquals(List.of(TICK_ID + "|PENDING|onB not injected yet; waiting for test.B"),
            afterA, "onB may be for test.B, which has not loaded");
        assertEquals(List.of(TICK_ID + "|APPLIED|"), run.ledger(TICK_ID));
    }

    @Test
    void aHandlerInjectedIntoNoTargetFailsOnceEveryTargetLoaded() throws Throwable {
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onA", "lost");
        Run run = run("", "2.0.6", tick);
        run.shouldApply("test.A", TICK_MIXIN);

        run.postApply("test.B", target("test/B", Map.of("onA", false, "lost", false)), tick,
            "test/A", "test/B");
        run.postApply("test.A", target("test/A", Map.of("onA", true, "lost", false)), tick,
            "test/A", "test/B");

        assertEquals(List.of(TICK_ID + "|FAILED|no injection point for lost"),
            run.ledger(TICK_ID));
    }

    @Test
    void aSingleTargetMissFailsAtOnce() throws Throwable {
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onTick");
        Run run = run("", "2.0.6", tick);
        run.shouldApply("test.A", TICK_MIXIN);

        run.postApply("test.A", target("test/A", Map.of("onTick", false)), tick, "test/A");

        assertEquals(List.of(TICK_ID + "|FAILED|no injection point for onTick"),
            run.ledger(TICK_ID));
    }

    @Test
    void theMixinClassIsReadOnce() throws Throwable {
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onA");
        Run run = run("", "2.0.6", tick);

        run.shouldApply("test.A", TICK_MIXIN);
        run.shouldApply("test.B", TICK_MIXIN);
        run.postApply("test.A", target("test/A", Map.of("onA", true)), tick, "test/A", "test/B");
        run.postApply("test.B", target("test/B", Map.of("onA", false)), tick, "test/A", "test/B");

        assertEquals(1, run.reads().get(), "reads of " + TICK_MIXIN);
        assertEquals(List.of(TICK_ID + "|APPLIED|"), run.ledger(TICK_ID));
    }

    // ---- Mixin errors: what the error handler records ----

    @Test
    void aCompatMixinMixinCouldNotApplyIsRecordedFailed() throws Throwable {
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onA");
        Run run = run("", "2.0.6", tick);
        run.shouldApply("test.A", TICK_MIXIN);

        // With "required": false Mixin drops the mixin from test.A, warns, and tells the handler.
        Object action = run.applyError("test.A", TICK_MIXIN, run.plugin(),
            new IllegalStateException("@Shadow field gone was not located in the target class"));
        // A later target it does apply to must not hide the failure.
        run.postApply("test.B", target("test/B", Map.of("onA", true)), tick, "test/A", "test/B");

        assertEquals(ErrorAction.WARN, action, "the handler leaves Mixin's decision alone");
        assertEquals(List.of(TICK_ID + "|FAILED|Mixin could not apply it: "
                + "java.lang.IllegalStateException: @Shadow field gone was not located in the "
                + "target class"), run.ledger(TICK_ID));
    }

    @Test
    void anotherConfigsMixinErrorIsNotRecorded() throws Throwable {
        ClassNode tick = mixin(TICK_MIXIN, "sable", SABLE_RANGE, "onA");
        Run run = run("", "2.0.6", tick);
        run.shouldApply("test.A", TICK_MIXIN);

        Object action = run.applyError("test.A", TICK_MIXIN, null,
            new IllegalStateException("not ours"));

        assertEquals(ErrorAction.WARN, action);
        assertEquals(List.of(TICK_ID + "|PENDING|"), run.ledger(TICK_ID));
    }

    // A mixin class marked @CompatMixin(mod, versions), with an @Inject handler per name.
    static ClassNode mixin(String binaryName, String mod, String versions, String... handlers) {
        ClassNode node = PatchTestKit.newClass(binaryName.replace('.', '/'));
        AnnotationNode marker = new AnnotationNode(Type.getDescriptor(CompatMixin.class));
        marker.values = new ArrayList<>(List.of("mod", mod, "versions", versions));
        node.invisibleAnnotations = new ArrayList<>(List.of(marker));
        for (String handler : handlers) {
            MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, handler, "()V", null, null);
            method.visibleAnnotations = new ArrayList<>(List.of(
                new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;")));
            method.instructions.add(new InsnNode(Opcodes.RETURN));
            node.methods.add(method);
        }
        return node;
    }

    // A Sable compat mixin whose versions follow a prefix.
    static ClassNode prefixed(String binaryName, String prefix, String versions) {
        ClassNode node = mixin(binaryName, "sable", versions);
        node.invisibleAnnotations.get(0).values.addAll(List.of("versionPrefix", prefix));
        return node;
    }

    // A target into which Mixin merged TICK_MIXIN's handlers; tick() calls those mapped to true.
    static ClassNode target(String name, Map<String, Boolean> handlers) {
        ClassNode node = PatchTestKit.newClass(name);
        MethodNode tick = new MethodNode(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        node.methods.add(tick);
        handlers.forEach((handler, called) -> {
            String merged = "handler$zza000$" + handler;
            MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, merged, "()V", null, null);
            AnnotationNode mergedFrom = new AnnotationNode(MERGED);
            mergedFrom.values = new ArrayList<>(List.of("mixin", TICK_MIXIN));
            method.visibleAnnotations = new ArrayList<>(List.of(mergedFrom));
            method.instructions.add(new InsnNode(Opcodes.RETURN));
            node.methods.add(method);
            if (called) {
                tick.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
                tick.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, name, merged,
                    "()V", false));
            }
        });
        tick.instructions.add(new InsnNode(Opcodes.RETURN));
        return node;
    }

    // ---- Running the plugin in isolation ----

    private static Run run(String disable, String sableVersion, ClassNode... mixins)
        throws Throwable {
        Map<String, ClassNode> byName = new HashMap<>();
        for (ClassNode mixin : mixins) {
            byName.put(mixin.name.replace('/', '.'), mixin);
        }
        AtomicInteger reads = new AtomicInteger();
        Function<String, ClassNode> reader = name -> {
            if (name.equals(TICK_MIXIN)) {
                reads.incrementAndGet();
            }
            return byName.get(name);
        };
        return PatchTestKit.withDisableSwitch(disable, loader -> {
            loader.add(CompatPatchPluginTest.modEnvironment(sableVersion));
            Constructor<?> constructor = loader.load(CompatPatchPlugin.class.getName())
                .getDeclaredConstructor(Function.class);
            constructor.setAccessible(true);
            Object plugin = constructor.newInstance(reader);
            PatchTestKit.invoke(plugin.getClass(), "onLoad", plugin,
                "org.texboobcat.tessellate.compat.mixin");
            return new Run(loader, plugin, reads);
        });
    }

    /** A plugin in its own copy of Tessellate. */
    private record Run(IsolatedLoader loader, Object plugin, AtomicInteger reads) {

        boolean shouldApply(String target, String mixin) throws Throwable {
            return (Boolean) PatchTestKit.invoke(this.plugin.getClass(), "shouldApplyMixin",
                this.plugin, target, mixin);
        }

        // Mixin calls postApply once per target; targets are what IMixinInfo reports.
        void postApply(String target, ClassNode targetClass, ClassNode mixin,
                       String... targets) throws Throwable {
            IMixinInfo info = (IMixinInfo) Proxy.newProxyInstance(
                CompatMixinRecordsTest.class.getClassLoader(), new Class<?>[] {IMixinInfo.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getClassNode" -> mixin;
                    case "getTargetClasses" -> List.of(targets);
                    case "getClassName" -> mixin.name.replace('/', '.');
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            PatchTestKit.invoke(this.plugin.getClass(), "postApply", this.plugin, target,
                targetClass, mixin.name.replace('/', '.'), info);
        }

        // Mixin's call to the registered error handler for a mixin of the config whose plugin is
        // configPlugin; returns the action the handler chose.
        Object applyError(String target, String mixinName, Object configPlugin, Throwable error)
            throws Throwable {
            IMixinConfig config = (IMixinConfig) Proxy.newProxyInstance(
                CompatMixinRecordsTest.class.getClassLoader(),
                new Class<?>[] {IMixinConfig.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getPlugin")) {
                        return configPlugin;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
            IMixinInfo info = (IMixinInfo) Proxy.newProxyInstance(
                CompatMixinRecordsTest.class.getClassLoader(), new Class<?>[] {IMixinInfo.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getConfig" -> config;
                    case "getClassName" -> mixinName;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
            Class<?> handlerType = this.loader.load(CompatPatchPlugin.ErrorHandler.class.getName());
            Object handler = handlerType.getDeclaredConstructor().newInstance();
            return PatchTestKit.invoke(handlerType, "onApplyError", handler, target, error, info,
                ErrorAction.WARN);
        }

        // This copy's records whose id starts with prefix, as "id|STATUS|detail".
        List<String> ledger(String prefix) throws Throwable {
            List<String> lines = new ArrayList<>();
            for (Object record : PatchTestKit.isolatedRecords(this.loader)) {
                String id = String.valueOf(get(record, "id"));
                if (id.startsWith(prefix)) {
                    lines.add(id + "|" + get(record, "status") + "|" + get(record, "detail"));
                }
            }
            return lines;
        }

        private static Object get(Object record, String accessor)
            throws ReflectiveOperationException {
            return record.getClass().getMethod(accessor).invoke(record);
        }
    }
}
