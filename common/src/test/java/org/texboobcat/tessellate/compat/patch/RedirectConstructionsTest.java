package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedirectConstructionsTest {

    private static final String SUBJECT = "test/Subject";
    private static final String HASH_MAP = "java/util/HashMap";
    private static final String ARRAY_LIST = "java/util/ArrayList";
    private static final String TABLE = Symbols.class.getName();

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeEach
    void setUp() {
        Hooks.CALLS.clear();
        // No Mixin here: an unknown hierarchy, unless a test says otherwise.
        this.hierarchy = RedirectCalls.hierarchy;
        RedirectCalls.hierarchy = (sub, sup) -> null;
    }

    @AfterEach
    void restoreHierarchy() {
        RedirectCalls.hierarchy = this.hierarchy;
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aHashMapFieldBecomesAConcurrentHashMap(int readFlags) throws Exception {
        byte[] original = generate(writer -> {
            writer.visitField(Opcodes.ACC_PRIVATE, "map", "Ljava/util/Map;", null, null);
            writer.visitField(Opcodes.ACC_PRIVATE, "linked", "Ljava/util/Map;", null, null);
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null,
                null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            init.visitVarInsn(Opcodes.ALOAD, 0);
            newObject(init, HASH_MAP, "()V");
            init.visitFieldInsn(Opcodes.PUTFIELD, SUBJECT, "map", "Ljava/util/Map;");
            // A subclass is another type and stays as it is.
            init.visitVarInsn(Opcodes.ALOAD, 0);
            newObject(init, "java/util/LinkedHashMap", "()V");
            init.visitFieldInsn(Opcodes.PUTFIELD, SUBJECT, "linked", "Ljava/util/Map;");
            init.visitInsn(Opcodes.RETURN);
            init.visitMaxs(0, 0);
            init.visitEnd();
            getter(writer, "map");
            getter(writer, "linked");
        });
        ClassNode node = read(original, readFlags);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.named("<init>"),
            "java.util.HashMap", sym("concurrentMap"), Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(List.of("constructed HashMap in <init> with "
            + "RedirectConstructionsTest$Hooks.concurrentMap"), record.changes());
        Class<?> subject = defineVerified(node);
        Object instance = subject.getConstructor().newInstance();
        assertInstanceOf(ConcurrentHashMap.class, subject.getMethod("map").invoke(instance));
        assertInstanceOf(java.util.LinkedHashMap.class,
            subject.getMethod("linked").invoke(instance));
        assertEquals(List.of("concurrentMap"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aConstructionInALoopKeepsTheFramesAroundIt(int readFlags) throws Exception {
        // static long sum(int n) {
        //     long total = 0;
        //     for (int i = 0; i < n; i++) {
        //         AtomicLong a = new AtomicLong(i * 2L);
        //         total += a.get();
        //     }
        //     return total;
        // }
        byte[] original = generate(writer -> {
            MethodVisitor sum = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "sum",
                "(I)J", null, null);
            sum.visitCode();
            sum.visitInsn(Opcodes.LCONST_0);
            sum.visitVarInsn(Opcodes.LSTORE, 1);
            sum.visitInsn(Opcodes.ICONST_0);
            sum.visitVarInsn(Opcodes.ISTORE, 3);
            Label head = new Label();
            Label done = new Label();
            sum.visitLabel(head);
            sum.visitVarInsn(Opcodes.ILOAD, 3);
            sum.visitVarInsn(Opcodes.ILOAD, 0);
            sum.visitJumpInsn(Opcodes.IF_ICMPGE, done);
            sum.visitTypeInsn(Opcodes.NEW, "java/util/concurrent/atomic/AtomicLong");
            sum.visitInsn(Opcodes.DUP);
            sum.visitVarInsn(Opcodes.ILOAD, 3);
            sum.visitInsn(Opcodes.I2L);
            sum.visitLdcInsn(2L);
            sum.visitInsn(Opcodes.LMUL);
            sum.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/concurrent/atomic/AtomicLong",
                "<init>", "(J)V", false);
            sum.visitVarInsn(Opcodes.ASTORE, 4);
            sum.visitVarInsn(Opcodes.LLOAD, 1);
            sum.visitVarInsn(Opcodes.ALOAD, 4);
            sum.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/concurrent/atomic/AtomicLong",
                "get", "()J", false);
            sum.visitInsn(Opcodes.LADD);
            sum.visitVarInsn(Opcodes.LSTORE, 1);
            sum.visitIincInsn(3, 1);
            sum.visitJumpInsn(Opcodes.GOTO, head);
            sum.visitLabel(done);
            sum.visitVarInsn(Opcodes.LLOAD, 1);
            sum.visitInsn(Opcodes.LRETURN);
            sum.visitMaxs(0, 0);
            sum.visitEnd();
        });
        ClassNode node = read(original, readFlags);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.named("sum"),
            "java.util.concurrent.atomic.AtomicLong", sym("atomicLong"), Expect.exactly(1)))
            .apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        Class<?> subject = defineVerified(node);
        // (0 + 1000) + (2 + 1000) + (4 + 1000)
        assertEquals(3006L, subject.getMethod("sum", int.class).invoke(null, 3));
    }

    @Test
    void constructionsOfSeveralTypesAreCountedTogether() throws Exception {
        // static Map a() { return new HashMap(); } static Map b() { return new TreeMap(); }
        byte[] original = generate(writer -> {
            MethodVisitor a = staticMethod(writer, "a", "()Ljava/util/Map;");
            newObject(a, HASH_MAP, "()V");
            end(a, Opcodes.ARETURN);
            MethodVisitor b = staticMethod(writer, "b", "()Ljava/util/Map;");
            newObject(b, "java/util/TreeMap", "()V");
            end(b, Opcodes.ARETURN);
        });
        List<String> types = List.of("java.util.HashMap", "java.util.TreeMap");
        ClassNode node = read(original, 0);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.any(), types,
            sym("concurrentMap"), Expect.exactly(2))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        Class<?> subject = defineVerified(node);
        assertInstanceOf(ConcurrentHashMap.class, subject.getMethod("a").invoke(null));
        assertInstanceOf(ConcurrentHashMap.class, subject.getMethod("b").invoke(null));
        PatchOp one = PatchOp.redirectConstructions(MethodQuery.any(), types,
            sym("concurrentMap"), Expect.exactly(1));
        assertTrue(one.toString().startsWith("redirect new HashMap|TreeMap -> "), one::toString);
        assertFails(original, 0, one, "expected exactly 1 construction(s), found 2");
    }

    @Test
    void theArgumentsReachTheFactory() throws Exception {
        // static List make(int n) { return new ArrayList(n * 2); }
        byte[] original = generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "(I)Ljava/util/List;");
            make.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            make.visitInsn(Opcodes.DUP);
            make.visitVarInsn(Opcodes.ILOAD, 0);
            make.visitInsn(Opcodes.ICONST_2);
            make.visitInsn(Opcodes.IMUL);
            make.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>", "(I)V", false);
            end(make, Opcodes.ARETURN);
        });
        ClassNode node = read(original, 0);

        PatchRecord record = patch(sizedLists(Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertTrue(news(method(node, "make")).isEmpty());
        Object list = defineVerified(node).getMethod("make", int.class).invoke(null, 21);
        assertInstanceOf(CopyOnWriteArrayList.class, list);
        assertEquals(List.of(42), Hooks.CALLS);
    }

    @Test
    void nestedConstructionsArePairedWithTheirOwnConstructors() throws Exception {
        // static List nest(Collection c) { return new ArrayList(new ArrayList(c)); }
        byte[] original = generate(writer -> {
            MethodVisitor nest = staticMethod(writer, "nest",
                "(Ljava/util/Collection;)Ljava/util/List;");
            nest.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            nest.visitInsn(Opcodes.DUP);
            nest.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            nest.visitInsn(Opcodes.DUP);
            nest.visitVarInsn(Opcodes.ALOAD, 0);
            nest.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>",
                "(Ljava/util/Collection;)V", false);
            nest.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>",
                "(Ljava/util/Collection;)V", false);
            end(nest, Opcodes.ARETURN);
        });
        ClassNode node = read(original, 0);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.named("nest"),
            ARRAY_LIST, sym("copy"), Expect.exactly(2))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertTrue(news(method(node, "nest")).isEmpty());
        Object list = defineVerified(node).getMethod("nest", Collection.class)
            .invoke(null, List.of("a"));
        assertEquals(List.of("a", "copied 1", "copied 2"), list);
    }

    @Test
    void onlyTheConstructorMatchingTheFactoryIsReplaced() throws Exception {
        // static List nest(int n) { return new ArrayList(new ArrayList(n)); }: the outer call
        // takes a Collection, the inner an int, and the factory replaces the inner one only.
        byte[] original = generate(writer -> {
            MethodVisitor nest = staticMethod(writer, "nest", "(I)Ljava/util/List;");
            nest.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            nest.visitInsn(Opcodes.DUP);
            nest.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            nest.visitInsn(Opcodes.DUP);
            nest.visitVarInsn(Opcodes.ILOAD, 0);
            nest.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>", "(I)V", false);
            nest.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>",
                "(Ljava/util/Collection;)V", false);
            end(nest, Opcodes.ARETURN);
        });

        // The factory returns a List, and the outer constructor takes a Collection: without a
        // readable hierarchy that cannot be shown to fit.
        assertFails(original, 0, sizedLists(Expect.exactly(1)), "the factory returns "
            + "java.util.List, which is not known to fit where new ArrayList(I)V is used");

        RedirectCalls.hierarchy = (sub, sup) -> "java/util/List".equals(sub)
            && "java/util/Collection".equals(sup) ? Boolean.TRUE : null;
        ClassNode node = read(original, 0);
        PatchRecord record = patch(sizedLists(Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(1, news(method(node, "nest")).size());
        Object list = defineVerified(node).getMethod("nest", int.class).invoke(null, 5);
        assertInstanceOf(ArrayList.class, list);
        assertEquals(List.of(5), Hooks.CALLS);
    }

    @Test
    void aConstructionPassedToASuperConstructorIsReplaced() throws Exception {
        // class Subject extends HashMap { Subject() { super(new HashMap()); } }
        byte[] original = generate(HASH_MAP, writer -> {
            MethodVisitor init = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null,
                null);
            init.visitCode();
            init.visitVarInsn(Opcodes.ALOAD, 0);
            newObject(init, HASH_MAP, "()V");
            init.visitMethodInsn(Opcodes.INVOKESPECIAL, HASH_MAP, "<init>", "(Ljava/util/Map;)V",
                false);
            end(init, Opcodes.RETURN);
        });
        ClassNode node = read(original, 0);

        PatchRecord record = patch(concurrentMaps(MethodQuery.named("<init>"),
            Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertInstanceOf(HashMap.class, defineVerified(node).getConstructor().newInstance());
        assertEquals(List.of("concurrentMap"), Hooks.CALLS);
    }

    @Test
    void aDiscardedConstructionStillCallsTheFactory() throws Exception {
        // static void touch() { new HashMap(); }, compiled as new, dup, <init>, pop.
        byte[] original = generate(writer -> {
            MethodVisitor touch = staticMethod(writer, "touch", "()V");
            newObject(touch, HASH_MAP, "()V");
            touch.visitInsn(Opcodes.POP);
            end(touch, Opcodes.RETURN);
        });
        ClassNode node = read(original, 0);

        PatchRecord record = patch(concurrentMaps(MethodQuery.any(), Expect.exactly(1)))
            .apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        defineVerified(node).getMethod("touch").invoke(null);
        assertEquals(List.of("concurrentMap"), Hooks.CALLS);
    }

    @Test
    void branchesInTheArgumentsAreFineWhenFramesAreRecomputed() throws Exception {
        byte[] original = ternaryArgument();
        ClassNode node = read(original, ClassReader.SKIP_FRAMES);

        PatchRecord record = patch(sizedLists(Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        ClassWriter writer = new FrameWriter(ClassWriter.COMPUTE_FRAMES);
        node.accept(writer);
        Class<?> subject = defineVerified(writer.toByteArray());
        subject.getMethod("pick", boolean.class).invoke(null, true);
        subject.getMethod("pick", boolean.class).invoke(null, false);
        assertEquals(List.of(1, 2), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void framesInsideTheArgumentsAreRewritten(int readFlags) throws Exception {
        // The frames ASM computed for the ternary hold the uninitialized ArrayList; written as
        // they are, they must still verify.
        ClassNode node = read(ternaryArgument(), readFlags);
        var before = RedirectConstructionFramesTest.uninitializedEverywhere(node);

        PatchRecord record = patch(sizedLists(Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        RedirectConstructionFramesTest.assertFramesNameOnlyTheirOwnNews(node, before);
        Class<?> subject = defineVerified(node);
        subject.getMethod("pick", boolean.class).invoke(null, true);
        subject.getMethod("pick", boolean.class).invoke(null, false);
        assertEquals(List.of(1, 2), Hooks.CALLS);
    }

    @Test
    void aConstructionWithoutDupFailsThePatch() {
        // new HashMap() whose result is never kept: new, <init>, with no dup.
        byte[] original = generate(writer -> {
            MethodVisitor touch = staticMethod(writer, "touch", "()V");
            touch.visitTypeInsn(Opcodes.NEW, HASH_MAP);
            touch.visitMethodInsn(Opcodes.INVOKESPECIAL, HASH_MAP, "<init>", "()V", false);
            end(touch, Opcodes.RETURN);
        });
        assertFails(original, 0, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "new HashMap()V is not followed by dup");
    }

    @Test
    void aNewNotImmediatelyFollowedByDupFailsThePatch() {
        byte[] original = generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "()Ljava/util/Map;");
            make.visitTypeInsn(Opcodes.NEW, HASH_MAP);
            make.visitInsn(Opcodes.NOP);
            make.visitInsn(Opcodes.DUP);
            make.visitMethodInsn(Opcodes.INVOKESPECIAL, HASH_MAP, "<init>", "()V", false);
            end(make, Opcodes.ARETURN);
        });
        assertFails(original, 0, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "new HashMap()V is not followed by dup");
    }

    @Test
    void anObjectConstructedOnTwoPathsFailsThePatch() {
        // new HashMap; dup; if (b) <init> else <init>: one new, two constructor calls.
        ClassNode node = handWritten("make", "(Z)Ljava/util/Map;", 3, method -> {
            LabelNode other = new LabelNode();
            LabelNode done = new LabelNode();
            method.add(new TypeInsnNode(Opcodes.NEW, HASH_MAP));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(new VarInsnNode(Opcodes.ILOAD, 0));
            method.add(new JumpInsnNode(Opcodes.IFEQ, other));
            method.add(constructorCall(HASH_MAP, "()V"));
            method.add(new JumpInsnNode(Opcodes.GOTO, done));
            method.add(other);
            method.add(constructorCall(HASH_MAP, "()V"));
            method.add(done);
            method.add(new InsnNode(Opcodes.ARETURN));
        });
        assertFails(node, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "in make, found 2 constructor calls for one new HashMap; expected 1");
    }

    @Test
    void twoObjectsMeetingAtOneConstructorFailThePatch() {
        // if (b) { new; dup } else { new; dup } <init>: which new the call initializes depends on
        // the path.
        ClassNode node = handWritten("make", "(Z)Ljava/util/Map;", 2, method -> {
            LabelNode other = new LabelNode();
            LabelNode done = new LabelNode();
            method.add(new VarInsnNode(Opcodes.ILOAD, 0));
            method.add(new JumpInsnNode(Opcodes.IFEQ, other));
            method.add(new TypeInsnNode(Opcodes.NEW, HASH_MAP));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(new JumpInsnNode(Opcodes.GOTO, done));
            method.add(other);
            method.add(new TypeInsnNode(Opcodes.NEW, HASH_MAP));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(done);
            method.add(constructorCall(HASH_MAP, "()V"));
            method.add(new InsnNode(Opcodes.ARETURN));
        });
        assertFails(node, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "in make, found 0 constructor calls for one new HashMap; expected 1");
    }

    @Test
    void anUninitializedObjectMovedUnderItsArgumentsFailsThePatch() {
        // new ArrayList; dup; iconst_0; dup_x2; <init>(I); swap; pop: valid, but dup_x2 reaches
        // under the two entries the rewrite removes.
        ClassNode node = handWritten("make", "()Ljava/util/List;", 4, method -> {
            method.add(new TypeInsnNode(Opcodes.NEW, ARRAY_LIST));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(new InsnNode(Opcodes.ICONST_0));
            method.add(new InsnNode(Opcodes.DUP_X2));
            method.add(constructorCall(ARRAY_LIST, "(I)V"));
            method.add(new InsnNode(Opcodes.SWAP));
            method.add(new InsnNode(Opcodes.POP));
            method.add(new InsnNode(Opcodes.ARETURN));
        });
        assertFails(node, sizedLists(Expect.exactly(1)),
            "in make, the uninitialized object of new ArrayList(I)V is stored or moved before "
                + "its constructor runs");
    }

    @Test
    void anUninitializedObjectInALocalFailsThePatch() {
        // new HashMap; dup; dup; astore_0; <init>; areturn
        ClassNode node = handWritten("make", "()Ljava/util/Map;", 3, method -> {
            method.add(new TypeInsnNode(Opcodes.NEW, HASH_MAP));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(new InsnNode(Opcodes.DUP));
            method.add(new VarInsnNode(Opcodes.ASTORE, 0));
            method.add(constructorCall(HASH_MAP, "()V"));
            method.add(new InsnNode(Opcodes.ARETURN));
        });
        assertFails(node, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "is stored or moved before its constructor runs");
    }

    @Test
    void aFactoryWithOtherArgumentsMatchesNothing() {
        byte[] original = mapReturningMethod();
        assertFails(original, 0, PatchOp.redirectConstructions(MethodQuery.any(), HASH_MAP,
                sym("sizedList"), Expect.exactly(1)),
            "expected exactly 1 construction(s), found 0");
    }

    @Test
    void aFactoryReturningAPrimitiveIsRejected() {
        assertFails(mapReturningMethod(), 0, PatchOp.redirectConstructions(MethodQuery.any(),
            HASH_MAP, sym("primitive"), Expect.exactly(1)), "the factory must return an object");
    }

    @Test
    void anInstanceMethodIsNotAFactory() {
        assertFails(mapReturningMethod(), 0, PatchOp.redirectConstructions(MethodQuery.any(),
            HASH_MAP, sym("mapSize"), Expect.exactly(1)), "the factory must be a static method");
    }

    @Test
    void aSupertypeFactoryIsRejectedWhereTheResultIsUsedAsTheType() {
        // static int size() { return new HashMap().size(); }: a Map is not a HashMap.
        byte[] original = generate(writer -> {
            MethodVisitor size = staticMethod(writer, "size", "()I");
            newObject(size, HASH_MAP, "()V");
            size.visitMethodInsn(Opcodes.INVOKEVIRTUAL, HASH_MAP, "size", "()I", false);
            end(size, Opcodes.IRETURN);
        });
        RedirectCalls.hierarchy = (sub, sup) -> false;
        assertFails(original, 0, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "the factory returns java.util.Map, which is not known to fit where new HashMap()V "
                + "is used");
    }

    @Test
    void aSubtypeFactoryFitsWhereverTheTypeDid() throws Exception {
        // static Map make() { HashMap m = new HashMap(); return m; } with a factory returning a
        // subclass of HashMap: fine even though the local's type is not checked.
        byte[] original = generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "()Ljava/util/Map;");
            newObject(make, HASH_MAP, "()V");
            make.visitVarInsn(Opcodes.ASTORE, 0);
            make.visitVarInsn(Opcodes.ALOAD, 0);
            end(make, Opcodes.ARETURN);
        });
        PatchOp op = PatchOp.redirectConstructions(MethodQuery.any(), HASH_MAP,
            sym("linkedMap"), Expect.exactly(1));
        assertFails(original, 0, op, "the factory returns java.util.LinkedHashMap, which is "
            + "not known to fit");

        RedirectCalls.hierarchy = (sub, sup) -> "java/util/LinkedHashMap".equals(sub)
            && HASH_MAP.equals(sup);
        ClassNode node = read(original, 0);
        PatchRecord record = patch(op).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertInstanceOf(java.util.LinkedHashMap.class,
            defineVerified(node).getMethod("make").invoke(null));
    }

    @Test
    void aConcurrentHashMapFactoryFitsAMapReturnWithTheRealHierarchy() throws Exception {
        // static Map make() { return new HashMap(); }, as in-game: Mixin's hierarchy must see
        // that ConcurrentHashMap implements Map, an interface.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        ClassNode node = read(mapReturningMethod(), 0);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.any(), HASH_MAP,
            sym("concurrentHashMap"), Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertInstanceOf(ConcurrentHashMap.class,
            defineVerified(node).getMethod("make").invoke(null));
    }

    @Test
    void aLineNumberBeforeTheConsumingCallIsNotAJoin() throws Exception {
        // static Map wrap() { return Collections.unmodifiableMap(
        //     new HashMap()); }: javac puts a label and a line number before the call.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        ClassNode node = read(generate(writer -> {
            MethodVisitor wrap = staticMethod(writer, "wrap", "()Ljava/util/Map;");
            newObject(wrap, HASH_MAP, "()V");
            Label call = new Label();
            wrap.visitLabel(call);
            wrap.visitLineNumber(9, call);
            wrap.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections",
                "unmodifiableMap", "(Ljava/util/Map;)Ljava/util/Map;", false);
            end(wrap, Opcodes.ARETURN);
        }), 0);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.any(), HASH_MAP,
            sym("concurrentHashMap"), Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        Object wrapped = defineVerified(node).getMethod("wrap").invoke(null);
        assertEquals("java.util.Collections$UnmodifiableMap", wrapped.getClass().getName());
    }

    @Test
    void aConcurrentHashMapFactoryIsRejectedWhereAHashMapIsNeededWithTheRealHierarchy() {
        // static int size() { return new HashMap().size(); }: ConcurrentHashMap is no HashMap.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        byte[] original = generate(writer -> {
            MethodVisitor size = staticMethod(writer, "size", "()I");
            newObject(size, HASH_MAP, "()V");
            size.visitMethodInsn(Opcodes.INVOKEVIRTUAL, HASH_MAP, "size", "()I", false);
            end(size, Opcodes.IRETURN);
        });
        assertFails(original, 0, PatchOp.redirectConstructions(MethodQuery.any(), HASH_MAP,
                sym("concurrentHashMap"), Expect.exactly(1)),
            "the factory returns java.util.concurrent.ConcurrentHashMap, which is not known to fit");
    }

    @Test
    void aSupertypeFactoryFitsAThrow() throws Exception {
        // static void boom() { throw new IllegalStateException("x"); }, with a factory returning
        // RuntimeException: athrow takes any Throwable.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        String exception = "java/lang/IllegalStateException";
        ClassNode node = read(generate(writer -> {
            MethodVisitor boom = staticMethod(writer, "boom", "()V");
            boom.visitTypeInsn(Opcodes.NEW, exception);
            boom.visitInsn(Opcodes.DUP);
            boom.visitLdcInsn("x");
            boom.visitMethodInsn(Opcodes.INVOKESPECIAL, exception, "<init>",
                "(Ljava/lang/String;)V", false);
            end(boom, Opcodes.ATHROW);
        }), 0);

        PatchRecord record = patch(PatchOp.redirectConstructions(MethodQuery.any(),
            "java.lang.IllegalStateException", sym("failure"), Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        var thrown = assertThrows(java.lang.reflect.InvocationTargetException.class,
            () -> defineVerified(node).getMethod("boom").invoke(null));
        assertEquals("failure: x", thrown.getCause().getMessage());
    }

    @Test
    void aSupertypeFactoryFitsACastToItsOwnType() throws Exception {
        // static Map make() { return (Map) new HashMap(); }, with a factory returning Map.
        ClassNode node = read(castTo("java/util/Map"), 0);

        PatchRecord record = patch(concurrentMaps(MethodQuery.any(), Expect.exactly(1)))
            .apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertInstanceOf(ConcurrentHashMap.class,
            defineVerified(node).getMethod("make").invoke(null));
    }

    @Test
    void aSupertypeFactoryIsRejectedBeforeACastItMayNotPass() {
        // (HashMap) new HashMap(): the verifier would take a Map there, but the cast would throw
        // a ClassCastException on the ConcurrentHashMap the factory returns.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        assertFails(castTo(HASH_MAP), 0, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "the factory returns java.util.Map, which is not known to fit");
    }

    // static Map make() { return (cast) new HashMap(); }
    private static byte[] castTo(String cast) {
        return generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "()Ljava/util/Map;");
            newObject(make, HASH_MAP, "()V");
            make.visitTypeInsn(Opcodes.CHECKCAST, cast);
            end(make, Opcodes.ARETURN);
        });
    }

    @Test
    void expectedCountsAreEnforced() {
        byte[] original = generate(writer -> {
            MethodVisitor two = staticMethod(writer, "two", "()V");
            newObject(two, HASH_MAP, "()V");
            two.visitInsn(Opcodes.POP);
            newObject(two, HASH_MAP, "()V");
            two.visitInsn(Opcodes.POP);
            end(two, Opcodes.RETURN);
        });
        assertFails(original, 0, concurrentMaps(MethodQuery.any(), Expect.exactly(1)),
            "expected exactly 1 construction(s), found 2");
        assertFails(original, 0, concurrentMaps(MethodQuery.named("gone"), Expect.exactly(1)),
            "no method matches gone");

        ClassNode node = read(original, 0);
        PatchRecord optional = patch(concurrentMaps(MethodQuery.named("gone"), Expect.optional()))
            .apply(node);
        assertEquals(PatchRecord.Status.APPLIED, optional.status(), optional.detail());
        PatchRecord both = patch(concurrentMaps(MethodQuery.any(), Expect.atLeast(2))).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, both.status(), both.detail());
        assertTrue(news(method(node, "two")).isEmpty());
    }

    @Test
    void aFailingOperationLeavesTheConstructionsAlone() {
        ClassPatch patch = ClassPatch.builder("test.constructions.all-or-nothing")
            .mod("test", "*")
            .target("test.Subject")
            .op(concurrentMaps(MethodQuery.any(), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("gone"), Expect.exactly(1)))
            .build();
        assertFails(mapReturningMethod(), 0, patch, "synchronize gone");
    }

    @Test
    void twoOperationsOnOneConstructionFailThePatch() {
        ClassPatch twice = ClassPatch.builder("test.constructions.twice")
            .mod("test", "*")
            .target("test.Subject")
            .op(concurrentMaps(MethodQuery.any(), Expect.exactly(1)))
            .op(concurrentMaps(MethodQuery.named("make"), Expect.exactly(1)))
            .build();
        assertFails(mapReturningMethod(), 0, twice,
            "in make, new HashMap is already changed by another operation");

        ClassPatch claimed = ClassPatch.builder("test.constructions.claimed")
            .mod("test", "*")
            .target("test.Subject")
            .op(PatchOp.custom("claims every new", (node, context) -> {
                for (MethodNode method : node.methods) {
                    news(method).forEach(context::claim);
                }
            }))
            .op(concurrentMaps(MethodQuery.any(), Expect.exactly(1)))
            .build();
        assertFails(mapReturningMethod(), 0, claimed, "is already changed by another operation");
    }

    @Test
    void aCallInsideTheArgumentsCanBeRedirectedToo() throws Exception {
        // static List make(int n) { return new ArrayList(Math.abs(n)); }
        byte[] original = generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "(I)Ljava/util/List;");
            make.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            make.visitInsn(Opcodes.DUP);
            make.visitVarInsn(Opcodes.ILOAD, 0);
            make.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Math", "abs", "(I)I", false);
            make.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>", "(I)V", false);
            end(make, Opcodes.ARETURN);
        });
        ClassNode node = read(original, 0);
        ClassPatch both = ClassPatch.builder("test.constructions.with-redirect")
            .mod("test", "*")
            .target("test.Subject")
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(sym("abs")), sym("doubled"),
                Expect.exactly(1)))
            .op(sizedLists(Expect.exactly(1)))
            .build();

        PatchRecord record = both.apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        defineVerified(node).getMethod("make", int.class).invoke(null, -5);
        assertEquals(List.of(-10), Hooks.CALLS);
    }

    @Test
    void aJavacFieldInitializerIsReplaced() throws Exception {
        ClassNode node = read(javacSubject(), 0);

        PatchRecord record = patch(concurrentMaps(MethodQuery.named("<init>"), Expect.exactly(1)))
            .apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        Class<?> subject = defineVerified(node);
        Object instance = subject.getConstructor().newInstance();
        assertInstanceOf(ConcurrentHashMap.class, subject.getMethod("map").invoke(instance));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aJavacTernaryInTheArgumentsIsReplaced(int readFlags) throws Exception {
        // javac writes frames with the uninitialized ArrayList inside new ArrayList<>(b ? 1 : 2);
        // the rewrite drops it from them. More shapes are in RedirectConstructionFramesTest.
        ClassNode node = read(javacSubject(), readFlags);
        var before = RedirectConstructionFramesTest.uninitializedEverywhere(node);

        PatchRecord record = patch(sizedLists(Expect.exactly(1))).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        RedirectConstructionFramesTest.assertFramesNameOnlyTheirOwnNews(node, before);
        Class<?> subject = defineVerified(node);
        assertInstanceOf(CopyOnWriteArrayList.class,
            subject.getMethod("pick", boolean.class).invoke(null, false));
        assertEquals(List.of(2), Hooks.CALLS);
    }

    /** Compiled by javac; patched and redefined in a fresh loader by the tests above. */
    public static final class JavacSubject {
        private final Map<Object, Object> map = new HashMap<>();

        public Map<Object, Object> map() {
            return this.map;
        }

        public static List<Object> pick(boolean small) {
            return new ArrayList<>(small ? 1 : 2);
        }
    }

    private static byte[] javacSubject() {
        String resource = JavacSubject.class.getName().replace('.', '/') + ".class";
        try (var in = RedirectConstructionsTest.class.getClassLoader()
            .getResourceAsStream(resource)) {
            return java.util.Objects.requireNonNull(in, resource).readAllBytes();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // static List pick(boolean b) { return new ArrayList(b ? 1 : 2); }; javac and COMPUTE_FRAMES
    // put frames holding the uninitialized ArrayList inside the arguments.
    private static byte[] ternaryArgument() {
        return generate(writer -> {
            MethodVisitor pick = staticMethod(writer, "pick", "(Z)Ljava/util/List;");
            Label two = new Label();
            Label done = new Label();
            pick.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
            pick.visitInsn(Opcodes.DUP);
            pick.visitVarInsn(Opcodes.ILOAD, 0);
            pick.visitJumpInsn(Opcodes.IFEQ, two);
            pick.visitInsn(Opcodes.ICONST_1);
            pick.visitJumpInsn(Opcodes.GOTO, done);
            pick.visitLabel(two);
            pick.visitInsn(Opcodes.ICONST_2);
            pick.visitLabel(done);
            pick.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>", "(I)V", false);
            end(pick, Opcodes.ARETURN);
        });
    }

    // static Map make() { return new HashMap(); }
    private static byte[] mapReturningMethod() {
        return generate(writer -> {
            MethodVisitor make = staticMethod(writer, "make", "()Ljava/util/Map;");
            newObject(make, HASH_MAP, "()V");
            end(make, Opcodes.ARETURN);
        });
    }

    private static PatchOp concurrentMaps(MethodQuery in, Expect expect) {
        return PatchOp.redirectConstructions(in, "java.util.HashMap", sym("concurrentMap"),
            expect);
    }

    private static PatchOp sizedLists(Expect expect) {
        return PatchOp.redirectConstructions(MethodQuery.any(), "java.util.ArrayList",
            sym("sizedList"), expect);
    }

    private static Sym sym(String name) {
        return Sym.of(TABLE, name);
    }

    private static ClassPatch patch(PatchOp op) {
        return ClassPatch.builder("test.constructions.patch")
            .mod("test", "*")
            .target("test.Subject")
            .op(op)
            .build();
    }

    private static void assertFails(byte[] original, int readFlags, PatchOp op, String reason) {
        assertFails(original, readFlags, patch(op), reason);
    }

    static void assertFails(byte[] original, int readFlags, ClassPatch patch,
                                    String reason) {
        ClassNode node = read(original, readFlags);
        byte[] before = write(node);
        PatchRecord record = patch.apply(node);
        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains(reason), record.detail());
        assertArrayEquals(before, write(node), "a failed patch must leave the class untouched");
    }

    private static void assertFails(ClassNode node, PatchOp op, String reason) {
        byte[] before = write(node);
        PatchRecord record = patch(op).apply(node);
        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains(reason), record.detail());
        assertArrayEquals(before, write(node), "a failed patch must leave the class untouched");
    }

    private static byte[] generate(Consumer<ClassWriter> body) {
        return generate("java/lang/Object", body);
    }

    private static byte[] generate(String superName, Consumer<ClassWriter> body) {
        ClassWriter writer = new FrameWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, SUBJECT, null,
            superName, null);
        body.accept(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    // A class whose one method is written instruction by instruction, with no frames, for shapes
    // javac never emits.
    private static ClassNode handWritten(String name, String desc, int maxStack,
                                         Consumer<InsnList> body) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V1_5;
        node.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER;
        node.name = SUBJECT;
        node.superName = "java/lang/Object";
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, desc,
            null, null);
        body.accept(method.instructions);
        method.maxStack = maxStack;
        method.maxLocals = 1;
        node.methods.add(method);
        return node;
    }

    private static MethodInsnNode constructorCall(String type, String desc) {
        return new MethodInsnNode(Opcodes.INVOKESPECIAL, type, "<init>", desc, false);
    }

    private static MethodVisitor staticMethod(ClassWriter writer, String name, String desc) {
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name,
            desc, null, null);
        method.visitCode();
        return method;
    }

    private static void end(MethodVisitor method, int returnOpcode) {
        method.visitInsn(returnOpcode);
        method.visitMaxs(0, 0);
        method.visitEnd();
    }

    private static void newObject(MethodVisitor method, String type, String desc) {
        method.visitTypeInsn(Opcodes.NEW, type);
        method.visitInsn(Opcodes.DUP);
        method.visitMethodInsn(Opcodes.INVOKESPECIAL, type, "<init>", desc, false);
    }

    private static void getter(ClassWriter writer, String field) {
        MethodVisitor get = writer.visitMethod(Opcodes.ACC_PUBLIC, field, "()Ljava/lang/Object;",
            null, null);
        get.visitCode();
        get.visitVarInsn(Opcodes.ALOAD, 0);
        get.visitFieldInsn(Opcodes.GETFIELD, SUBJECT, field, "Ljava/util/Map;");
        end(get, Opcodes.ARETURN);
    }

    static ClassNode read(byte[] bytes, int flags) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, flags);
        return node;
    }

    // Frames as they stand, as CompatPatchPlugin.dump writes them; Mixin recomputes its own.
    static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    static Class<?> defineVerified(ClassNode node) throws AnalyzerException {
        return defineVerified(write(node));
    }

    // Verifies the class with ASM's analyzer and CheckClassAdapter, then defines it in a fresh
    // loader and links it, which runs the JVM's own verifier over its stack map frames.
    static Class<?> defineVerified(byte[] bytes) throws AnalyzerException {
        ClassNode node = read(bytes, 0);
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
        StringWriter problems = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(bytes), RedirectConstructionsTest.class
            .getClassLoader(), false, new PrintWriter(problems));
        assertEquals("", problems.toString());
        try {
            String name = node.name.replace('/', '.');
            return Class.forName(name, true, new Loader(name, bytes));
        } catch (ClassNotFoundException e) {
            throw new AssertionError(e);
        }
    }

    static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst()
            .orElseThrow();
    }

    static List<AbstractInsnNode> news(MethodNode method) {
        return Arrays.stream(method.instructions.toArray())
            .filter(insn -> insn.getOpcode() == Opcodes.NEW)
            .toList();
    }

    // Defines the patched class itself, even when the test's loader has the unpatched one.
    private static final class Loader extends ClassLoader {
        private final String name;
        private final byte[] bytes;

        Loader(String name, byte[] bytes) {
            super(RedirectConstructionsTest.class.getClassLoader());
            this.name = name;
            this.bytes = bytes;
        }

        @Override
        protected Class<?> loadClass(String className, boolean resolve)
            throws ClassNotFoundException {
            if (!className.equals(this.name)) {
                return super.loadClass(className, resolve);
            }
            synchronized (getClassLoadingLock(className)) {
                Class<?> loaded = findLoadedClass(className);
                return loaded != null ? loaded
                    : defineClass(className, this.bytes, 0, this.bytes.length);
            }
        }
    }

    // COMPUTE_FRAMES needs common superclasses; the test class itself can't be loaded for that.
    private static final class FrameWriter extends ClassWriter {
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

    /** Factories the patched test classes call. Public: they run in another class loader. */
    public static final class Hooks {
        public static final List<Object> CALLS = new CopyOnWriteArrayList<>();

        private Hooks() {
        }

        public static Map<Object, Object> concurrentMap() {
            CALLS.add("concurrentMap");
            return new ConcurrentHashMap<>();
        }

        public static java.util.LinkedHashMap<Object, Object> linkedMap() {
            return new java.util.LinkedHashMap<>();
        }

        public static RuntimeException failure(String message) {
            return new RuntimeException("failure: " + message);
        }

        public static ConcurrentHashMap<Object, Object> concurrentHashMap() {
            return new ConcurrentHashMap<>();
        }

        public static List<Object> sizedList(int capacity) {
            CALLS.add(capacity);
            return new CopyOnWriteArrayList<>();
        }

        public static AtomicLong atomicLong(long value) {
            return new AtomicLong(value + 1000);
        }

        public static ArrayList<Object> copy(Collection<?> source) {
            ArrayList<Object> copy = new ArrayList<>(source);
            copy.add("copied " + copy.size());
            return copy;
        }

        public static int doubled(int value) {
            return value * 2;
        }

        public static int primitive() {
            return 0;
        }
    }

    /** The test's symbol table: one call per method, read back by {@link SymbolTable}. */
    @SuppressWarnings("unused")
    static final class Symbols {
        private Symbols() {
        }

        static Object concurrentMap() {
            return Hooks.concurrentMap();
        }

        static Object linkedMap() {
            return Hooks.linkedMap();
        }

        static Object failure() {
            return Hooks.failure(null);
        }

        static Object concurrentHashMap() {
            return Hooks.concurrentHashMap();
        }

        static Object sizedList() {
            return Hooks.sizedList(0);
        }

        static Object atomicLong() {
            return Hooks.atomicLong(0);
        }

        static Object copy() {
            return Hooks.copy(null);
        }

        static int abs(int value) {
            return Math.abs(value);
        }

        static int doubled(int value) {
            return Hooks.doubled(value);
        }

        static int primitive() {
            return Hooks.primitive();
        }

        static int mapSize(Map<?, ?> map) {
            return map.size();
        }
    }
}
