package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stress and edge cases for the stock operations: very large methods and classes (timed),
 * constructions in a constructor's {@code super(...)} arguments, lambda bodies of a named method,
 * synchronizing unusual methods, one patch applied from many threads, and version strings that
 * are not versions.
 */
class PatchEngineStressTest {

    private static final String SUBJECT = PatchFuzzTest.SUBJECT;
    private static final String ATOMIC = PatchFuzzTest.ATOMIC;
    private static final String TABLE = PatchFuzzTest.Symbols.class.getName();
    private static final Handle METAFACTORY = new Handle(Opcodes.H_INVOKESTATIC,
        "java/lang/invoke/LambdaMetafactory", "metafactory",
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;", false);

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeEach
    void setUp() {
        this.hierarchy = PatchTestKit.useHierarchy((sub, sup) -> null);
    }

    @AfterEach
    void tearDown() {
        PatchTestKit.useHierarchy(this.hierarchy);
    }

    @Test
    void aMethodNear64KiBWithThousandsOfSitesPatchesQuickly() throws Throwable {
        largeMethod(true);
        largeMethod(false);
    }

    private static void largeMethod(boolean lines) throws Throwable {
        // total += new AtomicLong(p + i).get(), with (lines) a line number between the
        // constructor call and get(), as javac writes a call continued on the next line.
        int sites = 2400;
        System.out.println(lines ? "with a line label after each constructor call:"
            : "with no labels:");
        byte[] original = generate(run -> {
            for (int i = 0; i < sites; i++) {
                run.visitVarInsn(Opcodes.LLOAD, 2);
                run.visitTypeInsn(Opcodes.NEW, ATOMIC);
                run.visitInsn(Opcodes.DUP);
                run.visitVarInsn(Opcodes.LLOAD, 0);
                run.visitLdcInsn((long) i);
                run.visitInsn(Opcodes.LADD);
                run.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
                if (lines) {
                    Label line = new Label();
                    run.visitLabel(line);
                    run.visitLineNumber(i + 1, line);
                }
                run.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "get", "()J", false);
                run.visitInsn(Opcodes.LADD);
                run.visitVarInsn(Opcodes.LSTORE, 2);
            }
        });
        System.out.printf("large method: %d bytes of class file, %d sites%n", original.length,
            sites);
        assertTrue(original.length > 40_000, "not large: " + original.length);

        ClassNode node = PatchFuzzTest.read(original, 0);
        PatchRecord record = PatchFuzzTest.fullPatch(Expect.exactly(sites)).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals("", PatchFuzzTest.checkClass(PatchTestKit.bytes(node)));
        assertArrayEquals(PatchFuzzTest.run(original), PatchFuzzTest.run(PatchTestKit.bytes(node)));

        time("large method, constructions + calls", original,
            PatchFuzzTest.fullPatch(Expect.exactly(sites)));
        time("large method, calls only", original, ClassPatch.builder("fuzz.subject.calls")
            .mod("fuzz", "*").target(SUBJECT)
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "get")),
                Sym.of(TABLE, "hookGet"), Expect.exactly(sites)))
            .build());
        time("large method, synchronize", original, ClassPatch.builder("fuzz.subject.sync")
            .mod("fuzz", "*").target(SUBJECT)
            .op(PatchOp.synchronize(MethodQuery.named("run"), Expect.exactly(1)))
            .build());
        long copy = median(() -> {
            ClassNode copyOf = new ClassNode();
            PatchFuzzTest.read(original, 0).accept(copyOf);
        }) - median(() -> PatchFuzzTest.read(original, 0));
        System.out.printf("  of which ClassPatch's undo copy of the class: ~%.2f ms%n",
            copy / 1e6);
    }

    @Test
    void deeplyNestedConstructionsPatchAndRun() throws Throwable {
        // new AtomicLong(new AtomicLong(... new AtomicLong(p).get() ...).get()).get(), each level
        // behind a ternary so every level's arguments hold stack map frames naming every
        // construction outside it.
        int depth = 120;
        byte[] original = generate(run -> {
            run.visitVarInsn(Opcodes.LLOAD, 2);
            nest(run, depth);
            run.visitInsn(Opcodes.LADD);
            run.visitVarInsn(Opcodes.LSTORE, 2);
        });
        ClassNode node = PatchFuzzTest.read(original, 0);
        PatchRecord record = PatchFuzzTest.fullPatch(Expect.exactly(depth)).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals("", PatchFuzzTest.checkClass(PatchTestKit.bytes(node)));
        assertArrayEquals(PatchFuzzTest.run(original), PatchFuzzTest.run(PatchTestKit.bytes(node)));
        time("nested " + depth + " deep with frames", original,
            PatchFuzzTest.fullPatch(Expect.exactly(depth)));
    }

    private static void nest(MethodVisitor run, int depth) {
        run.visitTypeInsn(Opcodes.NEW, ATOMIC);
        run.visitInsn(Opcodes.DUP);
        Label otherwise = new Label();
        Label end = new Label();
        run.visitVarInsn(Opcodes.LLOAD, 0);
        run.visitInsn(Opcodes.LCONST_0);
        run.visitInsn(Opcodes.LCMP);
        run.visitJumpInsn(Opcodes.IFLE, otherwise);
        if (depth > 1) {
            nest(run, depth - 1);
        } else {
            run.visitVarInsn(Opcodes.LLOAD, 0);
        }
        run.visitJumpInsn(Opcodes.GOTO, end);
        run.visitLabel(otherwise);
        run.visitLdcInsn((long) depth);
        run.visitLabel(end);
        run.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
        run.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "get", "()J", false);
    }

    @Test
    void aClassWithThousandsOfMethodsPatchesQuickly() throws Throwable {
        int methods = 3000;
        ClassWriter writer = new PatchFuzzTest.FrameWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(PatchTestKit.CLASS_VERSION, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SUBJECT,
            null, "java/lang/Object", null);
        for (int m = 0; m < methods; m++) {
            MethodVisitor code = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                "m" + m, "(J)J", null, null);
            code.visitCode();
            code.visitTypeInsn(Opcodes.NEW, ATOMIC);
            code.visitInsn(Opcodes.DUP);
            code.visitVarInsn(Opcodes.LLOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "get", "()J", false);
            code.visitInsn(Opcodes.LRETURN);
            code.visitMaxs(0, 0);
            code.visitEnd();
        }
        writer.visitEnd();
        byte[] original = writer.toByteArray();
        ClassNode node = PatchFuzzTest.read(original, 0);
        PatchRecord record = PatchFuzzTest.fullPatch(Expect.exactly(methods)).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals("", PatchFuzzTest.checkClass(PatchTestKit.bytes(node)));
        time(methods + " methods, one construction each", original,
            PatchFuzzTest.fullPatch(Expect.exactly(methods)));
        time(methods + " methods, synchronize one by name", original,
            ClassPatch.builder("fuzz.subject.sync").mod("fuzz", "*").target(SUBJECT)
                .op(PatchOp.synchronize(MethodQuery.named("m17"), Expect.exactly(1)))
                .build());
    }

    private static void time(String label, byte[] original, ClassPatch patch) {
        long total = median(() -> {
            ClassNode node = PatchFuzzTest.read(original, 0);
            assertEquals(PatchRecord.Status.APPLIED, patch.apply(node).status());
        });
        long read = median(() -> PatchFuzzTest.read(original, 0));
        System.out.printf("%s: %.2f ms per apply (excluding %.2f ms to read the class)%n", label,
            (total - read) / 1e6, read / 1e6);
    }

    private static long median(Runnable body) {
        for (int i = 0; i < 5; i++) {
            body.run();
        }
        long[] times = new long[15];
        for (int i = 0; i < times.length; i++) {
            long start = System.nanoTime();
            body.run();
            times[i] = System.nanoTime() - start;
        }
        Arrays.sort(times);
        return times[times.length / 2];
    }

    private static byte[] generate(Consumer<MethodVisitor> body) {
        ClassWriter writer = new PatchFuzzTest.FrameWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(PatchTestKit.CLASS_VERSION, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SUBJECT,
            null, "java/lang/Object", null);
        MethodVisitor run = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run",
            "(J)J", null, null);
        run.visitCode();
        run.visitInsn(Opcodes.LCONST_0);
        run.visitVarInsn(Opcodes.LSTORE, 2);
        body.accept(run);
        run.visitVarInsn(Opcodes.LLOAD, 2);
        run.visitInsn(Opcodes.LRETURN);
        run.visitMaxs(0, 0);
        run.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void aConstructionInASuperCallsArgumentsOfASubclassOfTheSameType() throws Throwable {
        // class Subject extends AtomicLong {
        //     public Subject(long p) { super(p > 0 ? new AtomicLong(p).get() : 2); }
        //     public static long run(long p) { return new Subject(p).get(); }
        // }
        // The super call is AtomicLong.<init>(J)V too, on uninitializedThis; only the inner
        // construction is ours.
        ClassWriter writer = new PatchFuzzTest.FrameWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(PatchTestKit.CLASS_VERSION, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SUBJECT,
            null, ATOMIC, null);
        MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(J)V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        Label otherwise = new Label();
        Label end = new Label();
        init.visitVarInsn(Opcodes.LLOAD, 1);
        init.visitInsn(Opcodes.LCONST_0);
        init.visitInsn(Opcodes.LCMP);
        init.visitJumpInsn(Opcodes.IFLE, otherwise);
        init.visitTypeInsn(Opcodes.NEW, ATOMIC);
        init.visitInsn(Opcodes.DUP);
        init.visitVarInsn(Opcodes.LLOAD, 1);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
        init.visitMethodInsn(Opcodes.INVOKEVIRTUAL, ATOMIC, "get", "()J", false);
        init.visitJumpInsn(Opcodes.GOTO, end);
        init.visitLabel(otherwise);
        init.visitLdcInsn(2L);
        init.visitLabel(end);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, ATOMIC, "<init>", "(J)V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        MethodVisitor run = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "run",
            "(J)J", null, null);
        run.visitCode();
        run.visitTypeInsn(Opcodes.NEW, SUBJECT);
        run.visitInsn(Opcodes.DUP);
        run.visitVarInsn(Opcodes.LLOAD, 0);
        run.visitMethodInsn(Opcodes.INVOKESPECIAL, SUBJECT, "<init>", "(J)V", false);
        run.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SUBJECT, "get", "()J", false);
        run.visitInsn(Opcodes.LRETURN);
        run.visitMaxs(0, 0);
        run.visitEnd();
        writer.visitEnd();
        byte[] original = writer.toByteArray();

        for (int flags : new int[] {0, ClassReader.EXPAND_FRAMES}) {
            ClassNode node = PatchFuzzTest.read(original, flags);
            PatchRecord record = PatchFuzzTest.fullPatch(Expect.exactly(1)).apply(node);
            assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
            assertEquals("", PatchFuzzTest.checkClass(PatchTestKit.bytes(node)));
            assertArrayEquals(PatchFuzzTest.run(original),
                PatchFuzzTest.run(PatchTestKit.bytes(node)));
        }
    }

    @Test
    void aCallInALambdaBodyOfANamedMethodFailsThePatch() {
        // handle() { Runnable r = () -> Math.abs(1); r.run(); return Math.abs(2); }
        // The query names handle, so its lambda lambda$handle$0 is not selected. The call in it
        // must not be left behind while the patch reports success.
        ClassNode node = PatchTestKit.newClass(SUBJECT);
        PatchTestKit.defaultConstructor(node);
        MethodNode lambda = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC
            | Opcodes.ACC_SYNTHETIC, "lambda$handle$0", "()V", null, null);
        lambda.visitCode();
        lambda.visitInsn(Opcodes.ICONST_1);
        lambda.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false);
        lambda.visitInsn(Opcodes.POP);
        lambda.visitInsn(Opcodes.RETURN);
        lambda.visitMaxs(1, 0);
        node.methods.add(lambda);
        MethodNode handle = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "handle",
            "()I", null, null);
        handle.visitCode();
        handle.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", METAFACTORY,
            Type.getType("()V"), new Handle(Opcodes.H_INVOKESTATIC, SUBJECT, "lambda$handle$0",
                "()V", false), Type.getType("()V"));
        handle.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/lang/Runnable", "run", "()V", true);
        handle.visitInsn(Opcodes.ICONST_2);
        handle.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false);
        handle.visitInsn(Opcodes.IRETURN);
        handle.visitMaxs(1, 0);
        node.methods.add(handle);
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = ClassPatch.builder("fuzz.subject.lambda").mod("fuzz", "*")
            .target(SUBJECT)
            .op(PatchOp.redirectCalls(MethodQuery.named("handle"),
                List.of(Sym.of(TABLE, "abs")), Sym.of(TABLE, "hookAbs"), Expect.atLeast(1)))
            .build().apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status(),
            "applied, leaving Math.abs in lambda$handle$0: " + record.changes());
        assertTrue(record.detail().contains("lambda$handle$0"), record.detail());
        PatchTestKit.assertUnchanged(before, node);

        PatchRecord included = ClassPatch.builder("fuzz.subject.lambda").mod("fuzz", "*")
            .target(SUBJECT)
            .op(PatchOp.redirectCalls(MethodQuery.any().includingSynthetic(),
                List.of(Sym.of(TABLE, "abs")), Sym.of(TABLE, "hookAbs"), Expect.exactly(2)))
            .build().apply(node);
        assertEquals(PatchRecord.Status.APPLIED, included.status(), included.detail());
    }

    @Test
    void synchronizingUnusualMethods() throws Throwable {
        ClassNode node = PatchTestKit.newClass(Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER
            | Opcodes.ACC_ABSTRACT, SUBJECT, "java/lang/Object");
        PatchTestKit.defaultConstructor(node);
        node.methods.add(new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_NATIVE, "nativeOne",
            "()V", null, null));
        node.methods.add(new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "abstractOne",
            "()V", null, null));
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNCHRONIZED, "already", "()V")
            .op(Opcodes.RETURN);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC,
            "bridge", "()V").op(Opcodes.RETURN);
        node = PatchTestKit.finish(node);

        assertEquals(PatchRecord.Status.APPLIED, sync(node, "nativeOne").status());
        assertEquals(PatchRecord.Status.APPLIED, sync(node, "already").status());
        assertEquals(PatchRecord.Status.FAILED, sync(node, "abstractOne").status());
        // Synthetic methods are not selected, so the expectation fails.
        assertEquals(PatchRecord.Status.FAILED, sync(node, "bridge").status());
        assertEquals(PatchRecord.Status.FAILED, sync(node, "<init>").status());
        PatchTestKit.verify(node, PatchTestKit.loader(node));
        PatchTestKit.loader(node).loadClass(SUBJECT.replace('/', '.'));
    }

    private static PatchRecord sync(ClassNode node, String name) {
        return ClassPatch.builder("fuzz.subject.sync").mod("fuzz", "*").target(SUBJECT)
            .op(PatchOp.synchronize(MethodQuery.named(name), Expect.exactly(1)))
            .build().apply(node);
    }

    @Test
    void onePatchAppliedFromManyThreadsAtOnceGivesTheSameClassEveryTime() throws Exception {
        byte[] original = PatchFuzzTest.Generator.generate(42);
        ClassPatch patch = PatchFuzzTest.fullPatch(Expect.atLeast(1));
        ClassNode reference = PatchFuzzTest.read(original, 0);
        assertEquals(PatchRecord.Status.APPLIED, patch.apply(reference).status());
        byte[] expected = PatchTestKit.bytes(reference);
        ExecutorService pool = Executors.newFixedThreadPool(16);
        try {
            List<Future<byte[]>> results = new ArrayList<>();
            for (int i = 0; i < 800; i++) {
                results.add(pool.submit(() -> {
                    ClassNode node = PatchFuzzTest.read(original, 0);
                    PatchRecord record = patch.apply(node);
                    PatchLedger.record(record);
                    assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
                    return PatchTestKit.bytes(node);
                }));
            }
            for (Future<byte[]> result : results) {
                assertArrayEquals(expected, result.get());
            }
        } finally {
            pool.shutdownNow();
            PatchLedger.clear();
        }
    }

    @Test
    void noInstalledVersionStringMakesARangeThrow() {
        List<VersionRange> ranges = List.of(VersionRange.parse("[1.0.4,2.0.6]"),
            VersionRange.parse("[1.0,2.0)"), VersionRange.parse("(,1.0],[1.2,)"),
            VersionRange.parse("2.0.6"));
        List<String> odd = new ArrayList<>(List.of("", " ", "-", "+", "--", "..", "1..2",
            "${version}", "${file.jarVersion}", "1.0.0-", "1.0.0+", "1.0.0-+", "-1", "+1",
            "99999999999999999999999.0", "1.0.0-99999999999999999999999",
            "\u0661.\u0662", "1.0.0-\u0661", "1.21.1-", "NONE", "1.0.0-beta..1", "\0",
            "1.0-SNAPSHOT", "2.0.6+mc1.21.1+again", "a-b-c-d", "1.2.3.4.5.6.7.8.9"));
        Random random = new Random(7);
        String alphabet = "0123456789.-+abAZ_ \u0661";
        for (int i = 0; i < 20_000; i++) {
            StringBuilder version = new StringBuilder();
            for (int c = random.nextInt(14); c > 0; c--) {
                version.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }
            odd.add(version.toString());
        }
        for (String version : odd) {
            for (VersionRange range : ranges) {
                try {
                    range.contains(version);
                } catch (RuntimeException e) {
                    throw new AssertionError("'" + version + "' in " + range + " threw", e);
                }
            }
        }
    }
}
