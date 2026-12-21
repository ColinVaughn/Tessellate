package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.opentest4j.AssertionFailedError;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The kit's checks must be able to fail, or the tests built on them prove nothing. */
class PatchTestKitTest {

    private static final String NAME = "test/kit/Counter";

    @Test
    void verifyRejectsBrokenCode() {
        ClassNode node = PatchTestKit.newClass(NAME);
        // Pops from an empty stack.
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "broken", "()V")
            .op(Opcodes.POP).ret();
        ClassNode finished = PatchTestKit.finish(node);

        assertThrows(AssertionFailedError.class,
            () -> PatchTestKit.verify(finished, PatchTestKit.loader(finished)));
    }

    @Test
    void comparisonsSeeEveryKindOfChange() {
        ClassNode before = counter();

        ClassNode flagged = PatchTestKit.copy(before);
        PatchTestKit.method(flagged, "count").access |= Opcodes.ACC_SYNCHRONIZED;
        assertEquals(Map.of("count()I", "access 0x9 -> 0x29"),
            PatchTestKit.changedMethods(before, flagged));
        PatchTestKit.assertOnlySynchronized(before, flagged, "count()I");
        assertThrows(AssertionFailedError.class,
            () -> PatchTestKit.assertUnchanged(before, flagged));

        ClassNode added = PatchTestKit.copy(before);
        PatchTestKit.method(added, Opcodes.ACC_PUBLIC, "extra", "()V").ret();
        assertEquals(Map.of("extra()V", "added"), PatchTestKit.changedMethods(before, added));
        assertThrows(AssertionFailedError.class,
            () -> PatchTestKit.assertUnchanged(before, added));

        ClassNode removed = PatchTestKit.copy(before);
        removed.methods.remove(removed.methods.size() - 1);
        assertThrows(AssertionFailedError.class,
            () -> PatchTestKit.changedMethods(before, removed));

        ClassNode field = PatchTestKit.copy(before);
        PatchTestKit.field(field, Opcodes.ACC_PUBLIC, "extra", "I");
        assertThrows(AssertionFailedError.class, () -> PatchTestKit.changedMethods(before, field));

        PatchTestKit.assertUnchanged(before, PatchTestKit.copy(before));
    }

    @Test
    void definedStandInsRunAndReportToTheProbe() throws Throwable {
        PatchTestKit.Probe.reset();
        ClassNode node = counter();
        PatchTestKit.method(node, "count").access |= Opcodes.ACC_SYNCHRONIZED;
        PatchTestKit.verify(node, PatchTestKit.loader(node));

        Class<?> type = PatchTestKit.loader(node).load(NAME);

        assertEquals(7, PatchTestKit.invokeStatic(type, "count"));
        assertEquals(List.of("count"), PatchTestKit.Probe.hits().stream()
            .map(PatchTestKit.Probe.Hit::label).toList());
        assertTrue(PatchTestKit.Probe.hits().get(0).holdsLock());
    }

    @Test
    void isolatedLoadersCopyTessellateClassesAndRecordForbiddenLoads() {
        PatchTestKit.IsolatedLoader loader = PatchTestKit.IsolatedLoader.tessellate(
            name -> name.equals("java.sql.Date"));

        Class<?> copy = loader.load(VersionRange.class.getName());

        assertTrue(copy != VersionRange.class && copy.getClassLoader() == loader);
        assertTrue(loader.load(PatchTestKit.Probe.class.getName()) == PatchTestKit.Probe.class,
            "the probe is shared");
        assertThrows(AssertionError.class, () -> loader.load("java.sql.Date"));
        assertEquals(List.of("java.sql.Date"), loader.forbiddenLoads());
    }

    @Test
    void iconstPushesEveryIntExactly() throws Throwable {
        int[] values = {-1, 5, 100, -128, 200, -1000, 32767, 70000, Integer.MIN_VALUE};
        ClassNode node = PatchTestKit.newClass(NAME);
        PatchTestKit.defaultConstructor(node);
        for (int i = 0; i < values.length; i++) {
            PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "value" + i, "()I")
                .iconst(values[i]).returnTop();
        }
        ClassNode finished = PatchTestKit.finish(node);
        PatchTestKit.verify(finished, PatchTestKit.loader(finished));
        Class<?> loaded = PatchTestKit.loader(finished).load(NAME.replace('/', '.'));

        for (int i = 0; i < values.length; i++) {
            assertEquals(values[i], PatchTestKit.invokeStatic(loaded, "value" + i));
        }
    }

    private static ClassNode counter() {
        ClassNode node = PatchTestKit.newClass(NAME);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "count", "()I")
            .probe("count").iconst(7).returnTop();
        return PatchTestKit.finish(node);
    }
}
