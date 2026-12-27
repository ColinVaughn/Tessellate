package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodTooLargeException;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Seeded fuzzing of the stock operations. Each seed generates a method full of
 * {@code new AtomicLong(..)} constructions, {@code AtomicLong.get}/{@code addAndGet} and
 * {@code Math.abs} calls in nested ternaries, table and lookup switches, loops, try/catch,
 * try/finally and synchronized blocks, with {@code long} values (two slots) under the
 * constructions. Frames are computed as javac would leave them. The patched class must keep the
 * frames the operations rewrote, pass the type-checking verifier as written, and compute exactly
 * what the original computes, also once other mods wrap every call and construction; a patch that
 * fails must leave the class byte for byte as it was.
 */
class PatchFuzzTest {

    static final String SUBJECT = "fuzz/Subject";
    static final String ATOMIC = "java/util/concurrent/atomic/AtomicLong";
    private static final String TABLE = Symbols.class.getName();
    private static final int SEEDS = Integer.getInteger("tessellate.fuzz.seeds", 400);

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeEach
    void setUp() {
        this.hierarchy = PatchTestKit.useHierarchy((sub, sup) -> null);
    }

    @AfterEach
    void tearDown() {
        PatchTestKit.useHierarchy(this.hierarchy);
    }

    static ClassPatch fullPatch(Expect constructions) {
        return ClassPatch.builder("fuzz.subject.all")
            .mod("fuzz", "*")
            .target(SUBJECT)
            .op(PatchOp.redirectConstructions(MethodQuery.any(), ATOMIC,
                Sym.of(TABLE, "atomicLong"), constructions))
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "get")),
                Sym.of(TABLE, "hookGet"), Expect.optional()))
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "addAndGet")),
                Sym.of(TABLE, "hookAddAndGet"), Expect.optional()))
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "abs")),
                Sym.of(TABLE, "hookAbs"), Expect.optional()))
            .build();
    }

    @Test
    void everyGeneratedShapePatchesToEquivalentVerifiedCode() throws Throwable {
        int applied = 0;
        int refused = 0;
        int wrapped = 0;
        List<String> refusals = new ArrayList<>();
        long hooksBefore = Hooks.CALLS.get();
        for (int seed = 0; seed < SEEDS; seed++) {
            byte[] original = Generator.generate(seed);
            Object[] expected = run(original);
            for (int flags : new int[] {0, ClassReader.EXPAND_FRAMES}) {
                ClassNode node = read(original, flags);
                byte[] before = PatchTestKit.bytes(node);
                LateWraps wraps = LateWraps.pick(node);
                PatchRecord record = fullPatch(Expect.optional()).apply(node);
                if (record.status() != PatchRecord.Status.APPLIED) {
                    refused++;
                    if (refusals.size() < 10) {
                        refusals.add("seed " + seed + ": " + record.detail());
                    }
                    assertArrayEquals(before, PatchTestKit.bytes(node),
                        "seed " + seed + ": a refused patch changed the class");
                    continue;
                }
                applied++;
                byte[] patched = PatchTestKit.bytes(node);
                String errors = checkClass(patched);
                if (!errors.isEmpty()) {
                    fail("seed " + seed + " flags " + flags + ": patched class does not verify:\n"
                        + errors);
                }
                Object[] actual;
                try {
                    actual = run(patched);
                } catch (VerifyError e) {
                    fail("seed " + seed + " flags " + flags + ": JVM rejected the patched class: "
                        + e);
                    return;
                }
                for (int i = 0; i < expected.length; i++) {
                    if (!Objects.equals(expected[i], actual[i])) {
                        fail("seed " + seed + " flags " + flags + " input " + i + ": expected "
                            + expected[i] + ", got " + actual[i]);
                    }
                }
                // As Mixin writes it: frames recomputed.
                ClassWriter writer = new FrameWriter(ClassWriter.COMPUTE_FRAMES);
                node.accept(writer);
                assertEquals("", checkClass(writer.toByteArray()), "seed " + seed);

                assertNull(wraps.problem(), "seed " + seed);
                wrapped += wraps.apply();
                writer = new FrameWriter(ClassWriter.COMPUTE_FRAMES);
                try {
                    node.accept(writer);
                } catch (MethodTooLargeException e) {
                    continue;
                }
                assertArrayEquals(expected, run(writer.toByteArray()), "wrapped, seed " + seed);
            }
        }
        System.out.printf("fuzz: %d seeds, %d applied, %d refused, %d wrapped, %d hook calls%n",
            SEEDS, applied, refused, wrapped, Hooks.CALLS.get() - hooksBefore);
        refusals.forEach(line -> System.out.println("  refused " + line));
        assertTrue(Hooks.CALLS.get() > hooksBefore, "the patched code never reached a hook");
        // Everything generated is javac-shaped; none of it needs refusing.
        assertEquals(0, refused, String.join("\n", refusals));
    }

    @Test
    void aPatchWithOneUnmetExpectationLeavesEveryShapeUntouched() {
        for (int seed = 0; seed < SEEDS / 4; seed++) {
            byte[] original = Generator.generate(seed);
            ClassNode node = read(original, 0);
            byte[] before = PatchTestKit.bytes(node);
            // Every other operation fits and stages its edits; the last one does not.
            ClassPatch patch = ClassPatch.builder("fuzz.subject.unmet")
                .mod("fuzz", "*")
                .target(SUBJECT)
                .op(PatchOp.redirectConstructions(MethodQuery.any(), ATOMIC,
                    Sym.of(TABLE, "atomicLong"), Expect.optional()))
                .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "get")),
                    Sym.of(TABLE, "hookGet"), Expect.optional()))
                .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "abs")),
                    Sym.of(TABLE, "hookAbs"), Expect.exactly(1_000_000)))
                .build();
            PatchRecord record = patch.apply(node);
            assertEquals(PatchRecord.Status.FAILED, record.status());
            assertArrayEquals(before, PatchTestKit.bytes(node), "seed " + seed);
        }
    }

    static ClassNode read(byte[] bytes, int flags) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, flags);
        return node;
    }

    static String checkClass(byte[] bytes) {
        StringWriter errors = new StringWriter();
        try (PrintWriter writer = new PrintWriter(errors)) {
            CheckClassAdapter.verify(new ClassReader(bytes), PatchFuzzTest.class.getClassLoader(),
                false, writer);
        }
        return errors.toString();
    }

    // Results of run(p) for a few inputs: a Long, or the exception's class name.
    static Object[] run(byte[] bytes) throws Throwable {
        PatchTestKit.StandInLoader loader = new PatchTestKit.StandInLoader(
            PatchFuzzTest.class.getClassLoader());
        loader.add(SUBJECT.replace('/', '.'), bytes);
        Class<?> subject = loader.loadClass(SUBJECT.replace('/', '.'));
        Method run = subject.getMethod("run", long.class);
        long[] inputs = {0, 1, -1, 2, 3, 7, 100, -12345, Long.MIN_VALUE, Integer.MAX_VALUE};
        Object[] results = new Object[inputs.length];
        for (int i = 0; i < inputs.length; i++) {
            try {
                results[i] = run.invoke(null, inputs[i]);
            } catch (InvocationTargetException e) {
                results[i] = e.getCause().getClass().getName();
            }
        }
        return results;
    }

    /** Builds {@code public static long run(long p)}; locals: p 0-1, total 2-3, i 4, lock 5. */
    static final class Generator {
        private final Random random;
        private final MethodVisitor code;
        private int budget;
        private boolean inLoop;

        private Generator(long seed, MethodVisitor code, int budget) {
            this.random = new Random(seed);
            this.code = code;
            this.budget = budget;
        }

        static byte[] generate(long seed) {
            for (int budget = 400; ; budget /= 2) {
                try {
                    return generate(seed, budget);
                } catch (MethodTooLargeException e) {
                    if (budget < 10) {
                        throw e;
                    }
                }
            }
        }

        static byte[] generate(long seed, int budget) {
            ClassWriter writer = new FrameWriter(ClassWriter.COMPUTE_FRAMES);
            writer.visit(PatchTestKit.CLASS_VERSION, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                SUBJECT, null, "java/lang/Object", null);
            MethodVisitor run = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run",
                "(J)J", null, null);
            run.visitCode();
            run.visitInsn(Opcodes.LCONST_0);
            run.visitVarInsn(Opcodes.LSTORE, 2);
            run.visitInsn(Opcodes.ICONST_0);
            run.visitVarInsn(Opcodes.ISTORE, 4);
            Generator generator = new Generator(seed, run, budget);
            int statements = 1 + generator.random.nextInt(6);
            for (int i = 0; i < statements; i++) {
                generator.statement(3);
            }
            run.visitVarInsn(Opcodes.LLOAD, 2);
            run.visitInsn(Opcodes.LRETURN);
            run.visitMaxs(0, 0);
            run.visitEnd();
            writer.visitEnd();
            return writer.toByteArray();
        }

        private boolean spend() {
            return --this.budget > 0;
        }

        void statement(int depth) {
            int kind = depth <= 0 || !this.spend() ? 0 : this.random.nextInt(8);
            switch (kind) {
                case 1 -> this.loop(depth);
                case 2 -> this.tryCatch(depth);
                case 3 -> this.tryFinally(depth);
                case 4 -> this.synchronizedBlock(depth);
                case 5 -> this.ifElse(depth);
                case 6 -> this.storedConstruction(depth);
                default -> {
                    // total += expr
                    this.code.visitVarInsn(Opcodes.LLOAD, 2);
                    this.expression(depth);
                    this.code.visitInsn(Opcodes.LADD);
                    this.code.visitVarInsn(Opcodes.LSTORE, 2);
                }
            }
        }

        private void loop(int depth) {
            if (this.inLoop) {
                this.statement(depth - 1);
                return;
            }
            this.inLoop = true;
            Label head = new Label();
            Label end = new Label();
            this.code.visitInsn(Opcodes.ICONST_0);
            this.code.visitVarInsn(Opcodes.ISTORE, 4);
            this.code.visitLabel(head);
            this.code.visitVarInsn(Opcodes.ILOAD, 4);
            this.code.visitIntInsn(Opcodes.BIPUSH, 1 + this.random.nextInt(4));
            this.code.visitJumpInsn(Opcodes.IF_ICMPGE, end);
            this.statement(depth - 1);
            this.code.visitIincInsn(4, 1);
            this.code.visitJumpInsn(Opcodes.GOTO, head);
            this.code.visitLabel(end);
            this.inLoop = false;
        }

        private void tryCatch(int depth) {
            Label start = new Label();
            Label end = new Label();
            Label handler = new Label();
            Label after = new Label();
            this.code.visitTryCatchBlock(start, end, handler, "java/lang/ArithmeticException");
            this.code.visitLabel(start);
            this.statement(depth - 1);
            this.code.visitLabel(end);
            this.code.visitJumpInsn(Opcodes.GOTO, after);
            this.code.visitLabel(handler);
            this.code.visitInsn(Opcodes.POP);
            // The handler constructs too: total += new AtomicLong(total).get()
            this.code.visitVarInsn(Opcodes.LLOAD, 2);
            this.construct(() -> this.code.visitVarInsn(Opcodes.LLOAD, 2));
            this.get();
            this.code.visitInsn(Opcodes.LADD);
            this.code.visitVarInsn(Opcodes.LSTORE, 2);
            this.code.visitLabel(after);
        }

        // As javac compiles finally: the body copied on the normal path and in a catch-all.
        private void tryFinally(int depth) {
            Label start = new Label();
            Label end = new Label();
            Label handler = new Label();
            Label after = new Label();
            this.code.visitTryCatchBlock(start, end, handler, null);
            this.code.visitLabel(start);
            this.statement(depth - 1);
            this.code.visitLabel(end);
            this.finallyBody();
            this.code.visitJumpInsn(Opcodes.GOTO, after);
            this.code.visitLabel(handler);
            this.code.visitVarInsn(Opcodes.ASTORE, 6);
            this.finallyBody();
            this.code.visitVarInsn(Opcodes.ALOAD, 6);
            this.code.visitInsn(Opcodes.ATHROW);
            this.code.visitLabel(after);
        }

        private void finallyBody() {
            this.code.visitVarInsn(Opcodes.LLOAD, 2);
            this.construct(() -> this.code.visitLdcInsn(7L));
            this.get();
            this.code.visitInsn(Opcodes.LADD);
            this.code.visitVarInsn(Opcodes.LSTORE, 2);
        }

        private void synchronizedBlock(int depth) {
            Label start = new Label();
            Label end = new Label();
            Label handler = new Label();
            Label after = new Label();
            this.code.visitTypeInsn(Opcodes.NEW, "java/lang/Object");
            this.code.visitInsn(Opcodes.DUP);
            this.code.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V",
                false);
            this.code.visitVarInsn(Opcodes.ASTORE, 5);
            this.code.visitVarInsn(Opcodes.ALOAD, 5);
            this.code.visitInsn(Opcodes.MONITORENTER);
            this.code.visitTryCatchBlock(start, end, handler, null);
            this.code.visitLabel(start);
            this.statement(depth - 1);
            this.code.visitVarInsn(Opcodes.ALOAD, 5);
            this.code.visitInsn(Opcodes.MONITOREXIT);
            this.code.visitLabel(end);
            this.code.visitJumpInsn(Opcodes.GOTO, after);
            this.code.visitLabel(handler);
            this.code.visitVarInsn(Opcodes.ASTORE, 6);
            this.code.visitVarInsn(Opcodes.ALOAD, 5);
            this.code.visitInsn(Opcodes.MONITOREXIT);
            this.code.visitVarInsn(Opcodes.ALOAD, 6);
            this.code.visitInsn(Opcodes.ATHROW);
            this.code.visitLabel(after);
        }

        private void ifElse(int depth) {
            Label otherwise = new Label();
            Label end = new Label();
            this.condition();
            this.code.visitJumpInsn(Opcodes.IFLE, otherwise);
            this.statement(depth - 1);
            this.code.visitJumpInsn(Opcodes.GOTO, end);
            this.code.visitLabel(otherwise);
            this.statement(depth - 1);
            this.code.visitLabel(end);
        }

        // AtomicLong a = new AtomicLong(expr); total += a.get();
        private void storedConstruction(int depth) {
            this.construct(() -> this.expression(depth - 1));
            this.code.visitVarInsn(Opcodes.ASTORE, 7);
            this.code.visitVarInsn(Opcodes.LLOAD, 2);
            this.code.visitVarInsn(Opcodes.ALOAD, 7);
            this.get();
            this.code.visitInsn(Opcodes.LADD);
            this.code.visitVarInsn(Opcodes.LSTORE, 2);
        }

        // Leaves an int to compare with zero.
        private void condition() {
            this.code.visitVarInsn(Opcodes.LLOAD, 0);
            this.code.visitLdcInsn((long) this.random.nextInt(9) - 2);
            this.code.visitInsn(Opcodes.LCMP);
        }

        // Leaves a long.
        void expression(int depth) {
            int kind = depth <= 0 || !this.spend() ? this.random.nextInt(2)
                : this.random.nextInt(11);
            switch (kind) {
                case 0 -> this.code.visitVarInsn(Opcodes.LLOAD, 0);
                case 1 -> this.code.visitLdcInsn((long) this.random.nextInt(100));
                case 2, 3 -> {
                    this.construct(() -> this.expression(depth - 1));
                    this.get();
                }
                case 4 -> {
                    Label otherwise = new Label();
                    Label end = new Label();
                    this.condition();
                    this.code.visitJumpInsn(Opcodes.IFLE, otherwise);
                    this.expression(depth - 1);
                    this.code.visitJumpInsn(Opcodes.GOTO, end);
                    this.code.visitLabel(otherwise);
                    this.expression(depth - 1);
                    this.code.visitLabel(end);
                }
                case 5 -> this.tableSwitch(depth);
                case 6 -> this.lookupSwitch(depth);
                case 7 -> {
                    this.expression(depth - 1);
                    this.code.visitInsn(Opcodes.L2I);
                    this.code.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Math", "abs",
                        "(I)I", false);
                    this.code.visitInsn(Opcodes.I2L);
                }
                case 8 -> {
                    this.expression(depth - 1);
                    this.expression(depth - 1);
                    this.code.visitInsn(this.random.nextInt(4) == 0 ? Opcodes.LDIV : Opcodes.LADD);
                }
                case 9 -> {
                    // new AtomicLong(a).addAndGet(b)
                    this.construct(() -> this.expression(depth - 1));
                    this.expression(depth - 1);
                    this.code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "addAndGet",
                        "(J)J", false);
                }
                default -> {
                    // Read through its superclass: ((Number) new AtomicLong(a)).longValue()
                    this.construct(() -> this.expression(depth - 1));
                    this.code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Number",
                        "longValue", "()J", false);
                }
            }
        }

        private void tableSwitch(int depth) {
            Label end = new Label();
            Label dflt = new Label();
            Label[] cases = {new Label(), new Label(), new Label()};
            this.code.visitVarInsn(Opcodes.LLOAD, 0);
            this.code.visitInsn(Opcodes.L2I);
            this.code.visitInsn(Opcodes.ICONST_3);
            this.code.visitInsn(Opcodes.IAND);
            this.code.visitTableSwitchInsn(0, 2, dflt, cases);
            for (Label label : cases) {
                this.code.visitLabel(label);
                this.expression(depth - 1);
                this.code.visitJumpInsn(Opcodes.GOTO, end);
            }
            this.code.visitLabel(dflt);
            this.expression(depth - 1);
            this.code.visitLabel(end);
        }

        private void lookupSwitch(int depth) {
            Label end = new Label();
            Label dflt = new Label();
            Label[] cases = {new Label(), new Label()};
            this.code.visitVarInsn(Opcodes.LLOAD, 0);
            this.code.visitInsn(Opcodes.L2I);
            this.code.visitLookupSwitchInsn(dflt, new int[] {-12345, 100}, cases);
            for (Label label : cases) {
                this.code.visitLabel(label);
                this.expression(depth - 1);
                this.code.visitJumpInsn(Opcodes.GOTO, end);
            }
            this.code.visitLabel(dflt);
            this.expression(depth - 1);
            this.code.visitLabel(end);
        }

        // Leaves an initialized AtomicLong.
        private void construct(Runnable argument) {
            this.code.visitTypeInsn(Opcodes.NEW, ATOMIC);
            this.code.visitInsn(Opcodes.DUP);
            argument.run();
            this.code.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
        }

        private void get() {
            this.code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "get", "()J", false);
        }
    }

    // Common superclasses without loading the generated class.
    static final class FrameWriter extends ClassWriter {
        FrameWriter(int flags) {
            super(flags);
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            try {
                return super.getCommonSuperClass(type1, type2);
            } catch (RuntimeException | LinkageError e) {
                return "java/lang/Object";
            }
        }
    }

    /** What the patched code calls. Public: it runs in another class loader. */
    public static final class Hooks {
        public static final AtomicLong CALLS = new AtomicLong();

        private Hooks() {
        }

        public static AtomicLong atomicLong(long value) {
            CALLS.incrementAndGet();
            return new AtomicLong(value);
        }

        public static long get(AtomicLong value) {
            CALLS.incrementAndGet();
            return value.get();
        }

        public static long addAndGet(AtomicLong value, long delta) {
            CALLS.incrementAndGet();
            return value.addAndGet(delta);
        }

        public static int abs(int value) {
            CALLS.incrementAndGet();
            return Math.abs(value);
        }
    }

    @SuppressWarnings("unused")
    static final class Symbols {
        private Symbols() {
        }

        static Object atomicLong() {
            return Hooks.atomicLong(0L);
        }

        static long get(AtomicLong value) {
            return value.get();
        }

        static long addAndGet(AtomicLong value) {
            return value.addAndGet(0L);
        }

        static int abs(int value) {
            return Math.abs(value);
        }

        static long hookGet(AtomicLong value) {
            return Hooks.get(value);
        }

        static long hookAddAndGet(AtomicLong value) {
            return Hooks.addAndGet(value, 0L);
        }

        static int hookAbs() {
            return Hooks.abs(0);
        }
    }
}
