package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PatchOp#synchronizeBetween} and {@link PatchOp#guard} on a stand-in class: what they
 * change, that the result verifies and loads whether Mixin read the class with compressed or
 * expanded frames, how it behaves, and the shapes each refuses without touching the class.
 */
class WrapAndGuardTest {

    private static final String STEPPER = "testmod/Stepper";
    private static final String TABLE = Symbols.class.getName();
    private static final String PROBE =
        org.objectweb.asm.Type.getInternalName(PatchTestKit.Probe.class);

    @BeforeEach
    void reset() {
        Hooks.CALLS.clear();
        PatchTestKit.Probe.reset();
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void theHooksRunOutsideTheMonitorAndTheBodyInsideIt(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);

        PatchRecord record = patch(PatchOp.synchronizeBetween(MethodQuery.named("step"),
            sym("before"), sym("after"), Expect.exactly(1))).apply(node);

        PatchTestKit.assertApplied(record);
        assertEquals(Opcodes.ACC_PUBLIC, PatchTestKit.byKey(node, "step(IJLjava/lang/Object;)V")
            .access, "the wrapper keeps the original's access");
        assertEquals(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNCHRONIZED,
            PatchTestKit.byKey(node, "tessellate$step(IJLjava/lang/Object;)V").access);
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        PatchTestKit.invoke(type, "step", stepper, 3, 5L, "x");

        assertEquals(List.of("before:false", "after:false"), Hooks.CALLS);
        assertEquals(List.of("step:true"), probes());
        assertEquals(List.of(3, 5, 1), PatchTestKit.Probe.hits().get(0).values(),
            "arguments reach the body in their slots");
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void afterRunsWhenTheBodyThrowsAndTheExceptionPropagates(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.synchronizeBetween(MethodQuery.named("step"),
            sym("before"), sym("after"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
            () -> PatchTestKit.invoke(type, "step", stepper, -1, 0L, null));

        assertEquals("negative", thrown.getMessage());
        assertEquals(List.of("before:false", "after:false"), Hooks.CALLS);
    }

    @Test
    void aResultIsReturnedThroughTheWrapper() throws Throwable {
        ClassNode node = stepper(false);
        PatchTestKit.assertApplied(patch(PatchOp.synchronizeBetween(MethodQuery.named("twice"),
            sym("before"), sym("after"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        assertEquals(42L, PatchTestKit.invoke(type, "twice", stepper, 21L));
        assertEquals(List.of("before:false", "after:false"), Hooks.CALLS);
    }

    @Test
    void synchronizeBetweenRefusesWhatItCannotWrap() {
        assertRefused(PatchOp.synchronizeBetween(MethodQuery.named("put"), sym("before"),
            sym("after"), Expect.exactly(1)), "static");
        assertRefused(PatchOp.synchronizeBetween(MethodQuery.named("step"), sym("guard"),
            sym("after"), Expect.exactly(1)), "must be static and take only the receiver");
        assertRefused(PatchOp.synchronizeBetween(MethodQuery.named("missing"), sym("before"),
            sym("after"), Expect.exactly(1)), "found 0");
        assertRefused(PatchOp.synchronizeBetween(MethodQuery.named("step"), sym("before"),
            sym("after"), Expect.exactly(1)), "already has", node -> PatchTestKit.method(node,
            Opcodes.ACC_PRIVATE, "tessellate$step", "(IJLjava/lang/Object;)V").ret());
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aGuardThatReturnsTrueSkipsTheBody(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchRecord record = patch(PatchOp.guard(MethodQuery.named("add"), sym("guard"),
            Expect.exactly(1))).apply(node);
        PatchTestKit.assertApplied(record);
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        PatchTestKit.invoke(type, "add", stepper, "keep");
        PatchTestKit.invoke(type, "add", stepper, "skip");

        assertEquals(List.of("guard:keep", "guard:skip"), Hooks.CALLS);
        assertEquals(List.of("add:false"), probes());
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aStaticMethodWithWideArgumentsIsGuarded(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.guard(MethodQuery.named("put"),
            sym("guardPut"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);

        PatchTestKit.invoke(type, "put", null, 7L, "a", 2.5d);
        PatchTestKit.invoke(type, "put", null, -1L, "b", 0d);

        assertEquals(List.of("put 7 a 2.5", "put -1 b 0.0"), Hooks.CALLS);
        assertEquals(1, probes().size(), "the negative call was skipped");
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aMethodThatStartsWithALoopKeepsValidFrames(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.guard(MethodQuery.named("countDown"),
            sym("guardCount"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        PatchTestKit.invoke(type, "countDown", stepper, 3);
        PatchTestKit.invoke(type, "countDown", stepper, 99);

        assertEquals(List.of("count 3", "count 99"), Hooks.CALLS);
        assertEquals(List.of("countDown:false"), probes());
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aSkippedCallReturnsTheArgumentTheHookFilled(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.guard(MethodQuery.named("fill"),
            sym("guardFill"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);
        StringBuilder into = new StringBuilder();

        assertSame(into, PatchTestKit.invoke(type, "fill", stepper, 7L, into));
        assertEquals("7", into.toString());
        assertEquals(List.of(), probes(), "skipped");

        assertSame(into, PatchTestKit.invoke(type, "fill", stepper, -1L, into));
        assertEquals("7", into.toString());
        assertEquals(1, probes().size(), "made");
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aHookOnReturnIsNotCalledWhenTheMethodThrows(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.callOnReturn(MethodQuery.named("step"),
            sym("after"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);

        PatchTestKit.invoke(type, "step", stepper, 3, 5L, "x");
        assertEquals(List.of("after:false"), Hooks.CALLS);
        assertThrows(IllegalStateException.class,
            () -> PatchTestKit.invoke(type, "step", stepper, -1, 0L, null));
        assertEquals(List.of("after:false"), Hooks.CALLS);
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aHookOnEntryIsCalledOnceEvenIfTheMethodStartsWithALoop(boolean expanded)
            throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.callOnEntry(MethodQuery.named("countDown"),
            sym("before"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);

        PatchTestKit.invoke(type, "countDown", PatchTestKit.construct(type), 3);

        assertEquals(List.of("before:false"), Hooks.CALLS);
        assertEquals(List.of("countDown:false"), probes());
    }

    @Test
    void callHookRefusesWhatItCannotCallFrom() {
        assertRefused(PatchOp.callOnEntry(MethodQuery.named("put"), sym("before"),
            Expect.exactly(1)), "is static");
        assertRefused(PatchOp.callOnReturn(MethodQuery.named("twice"), sym("after"),
            Expect.exactly(1)), "does not return void");
        assertRefused(PatchOp.callOnEntry(MethodQuery.named("step"), sym("guard"),
            Expect.exactly(1)), "take only the receiver");
    }

    @ParameterizedTest(name = "expanded frames: {0}")
    @ValueSource(booleans = {false, true})
    void aHookAnswersInPlaceOfAMethod(boolean expanded) throws Throwable {
        ClassNode node = stepper(expanded);
        PatchTestKit.assertApplied(patch(PatchOp.answer(MethodQuery.named("fill"),
            sym("answerFill"), Expect.exactly(1))).apply(node));
        Class<?> type = load(node);
        Object stepper = PatchTestKit.construct(type);
        StringBuilder own = new StringBuilder();

        assertSame(own, PatchTestKit.invoke(type, "fill", stepper, 7L, own));
        assertEquals(1, probes().size(), "the method ran");
        assertEquals("other", String.valueOf(
            PatchTestKit.invoke(type, "fill", stepper, -1L, own)));
        assertNull(PatchTestKit.invoke(type, "fill", stepper, 0L, own));
    }

    @Test
    void answerRefusesWhatItCannotAnswerFor() {
        assertRefused(PatchOp.answer(MethodQuery.named("add"), sym("answerFill"),
            Expect.exactly(1)), "does not return an object");
        assertRefused(PatchOp.answer(MethodQuery.named("fill"), sym("guardFill"),
            Expect.exactly(1)), "must be static and return Object[]");
    }

    @Test
    void guardRefusesWhatItCannotGuard() {
        assertRefused(PatchOp.guard(MethodQuery.named("twice"), sym("guardTwice"),
            Expect.exactly(1)), "does not return void or its last argument's type");
        assertRefused(PatchOp.guard(MethodQuery.named("add"), sym("guardString"),
            Expect.exactly(1)), "only Object may stand in");
        assertRefused(PatchOp.guard(MethodQuery.named("add"), sym("before"), Expect.exactly(1)),
            "must be static and return boolean");
        assertRefused(PatchOp.guard(MethodQuery.named("put"), sym("guard"), Expect.exactly(1)),
            "takes 3 value(s)");
    }

    private static void assertRefused(PatchOp op, String reason) {
        assertRefused(op, reason, node -> {
        });
    }

    private static void assertRefused(PatchOp op, String reason, Consumer<ClassNode> change) {
        ClassNode node = stepper(false);
        change.accept(node);
        byte[] before = PatchTestKit.bytes(node);

        PatchRecord record = patch(op).apply(node);

        PatchTestKit.assertFailed(record);
        assertTrue(record.detail().contains(reason), record.detail());
        assertArrayEquals(before, PatchTestKit.bytes(node), "a refused patch changes nothing");
    }

    private static ClassPatch patch(PatchOp op) {
        return ClassPatch.builder("test.wrap-and-guard.patch")
            .mod("test", "*")
            .target(STEPPER.replace('/', '.'))
            .op(op)
            .build();
    }

    private static Sym sym(String name) {
        return Sym.of(TABLE, name);
    }

    private static List<String> probes() {
        return PatchTestKit.Probe.hits().stream()
            .map(hit -> hit.label() + ":" + hit.holdsLock()).toList();
    }

    private static Class<?> load(ClassNode node) {
        PatchTestKit.StandInLoader loader = PatchTestKit.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(STEPPER);
        assertNotNull(type);
        assertSame(loader, type.getClassLoader());
        return type;
    }

    /**
     * {@code testmod.Stepper}: {@code twice} returns a long; {@code add}, {@code put} and
     * {@code countDown} are void, the last starting with a loop, so its first instruction has a
     * frame.
     */
    private static ClassNode stepper(boolean expanded) {
        ClassNode node = PatchTestKit.newClass(STEPPER);
        PatchTestKit.defaultConstructor(node);
        // step(a, b, c) throws for a negative a, else probes (a, (int) b, c != null ? 1 : 0).
        LabelNode ok = new LabelNode();
        LabelNode isNull = new LabelNode();
        LabelNode pushed = new LabelNode();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "step", "(IJLjava/lang/Object;)V")
            .iload(1).jump(Opcodes.IFGE, ok)
            .typeInsn(Opcodes.NEW, "java/lang/IllegalStateException").op(Opcodes.DUP)
            .ldc("negative")
            .invokespecial("java/lang/IllegalStateException", "<init>", "(Ljava/lang/String;)V")
            .op(Opcodes.ATHROW)
            .label(ok)
            .ldc("step").aload(0)
            .iload(1).lload(2).op(Opcodes.L2I)
            .aload(4).jump(Opcodes.IFNULL, isNull).iconst(1).jump(Opcodes.GOTO, pushed)
            .label(isNull).iconst(0)
            .label(pushed)
            .invokestatic(PROBE, "hit", "(Ljava/lang/String;Ljava/lang/Object;III)V")
            .ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "twice", "(J)J")
            .lload(1).lload(1).op(Opcodes.LADD).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "add", "(Ljava/lang/Object;)V")
            .probe("add").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "put",
                "(JLjava/lang/Object;D)V")
            .probe("put").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "fill",
                "(JLjava/lang/StringBuilder;)Ljava/lang/StringBuilder;")
            .probe("fill").aload(3).returnTop();
        LabelNode loop = new LabelNode();
        LabelNode done = new LabelNode();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "countDown", "(I)V")
            .label(loop)
            .iload(1).jump(Opcodes.IFLE, done)
            .insn(new org.objectweb.asm.tree.IincInsnNode(1, -1))
            .jump(Opcodes.GOTO, loop)
            .label(done)
            .probe("countDown")
            .ret();
        ClassNode finished = PatchTestKit.finish(node);
        if (!expanded) {
            return finished;
        }
        ClassNode wide = new ClassNode();
        new ClassReader(PatchTestKit.bytes(finished)).accept(wide, ClassReader.EXPAND_FRAMES);
        return wide;
    }

    /** The hooks the patched stand-in calls. Public: it runs in another class loader. */
    public static final class Hooks {
        public static final List<String> CALLS = new CopyOnWriteArrayList<>();

        private Hooks() {
        }

        public static void before(Object self) {
            CALLS.add("before:" + Thread.holdsLock(self));
        }

        public static void after(Object self) {
            CALLS.add("after:" + Thread.holdsLock(self));
        }

        public static boolean guard(Object self, Object item) {
            CALLS.add("guard:" + item);
            return "skip".equals(item);
        }

        public static boolean guardPut(long a, Object b, double c) {
            CALLS.add("put " + a + " " + b + " " + c);
            return a < 0;
        }

        public static boolean guardCount(Object self, int n) {
            CALLS.add("count " + n);
            return n > 10;
        }

        public static boolean guardFill(Object self, long a, StringBuilder into) {
            if (a < 0) {
                return false;
            }
            into.append(a);
            return true;
        }

        public static Object[] answerFill(Object self, long a, StringBuilder into) {
            return a > 0 ? null : new Object[] {a < 0 ? new StringBuilder("other") : null};
        }

        public static boolean guardTwice(Object self, long a) {
            return false;
        }

        public static boolean guardString(Object self, String item) {
            return false;
        }
    }

    @SuppressWarnings("unused")
    private static final class Symbols {
        static void before(Object self) {
            Hooks.before(self);
        }

        static void after(Object self) {
            Hooks.after(self);
        }

        static boolean guard(Object self, Object item) {
            return Hooks.guard(self, item);
        }

        static boolean guardPut(long a, Object b, double c) {
            return Hooks.guardPut(a, b, c);
        }

        static boolean guardCount(Object self, int n) {
            return Hooks.guardCount(self, n);
        }

        static boolean guardFill(Object self, long a, StringBuilder into) {
            return Hooks.guardFill(self, a, into);
        }

        static Object[] answerFill(Object self, long a, StringBuilder into) {
            return Hooks.answerFill(self, a, into);
        }

        static boolean guardTwice(Object self, long a) {
            return Hooks.guardTwice(self, a);
        }

        static boolean guardString(Object self, String item) {
            return Hooks.guardString(self, item);
        }
    }
}
