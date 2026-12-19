package org.texboobcat.tessellate.compat.patch;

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
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.patch.RedirectConstructionsTest.assertFails;
import static org.texboobcat.tessellate.compat.patch.RedirectConstructionsTest.defineVerified;
import static org.texboobcat.tessellate.compat.patch.RedirectConstructionsTest.method;
import static org.texboobcat.tessellate.compat.patch.RedirectConstructionsTest.read;

/**
 * Constructions with a branch in their arguments, whose stack map frames name the object under
 * construction. Every patched class is written with its frames as they are (as the patch dump and
 * the compatibility audit write it) and verified by the JVM's type-checking verifier, which is the
 * one that reads those frames.
 */
class RedirectConstructionFramesTest {

    private static final String ARRAY_LIST = "java/util/ArrayList";
    private static final String TABLE = Symbols.class.getName();

    @BeforeEach
    void setUp() {
        Hooks.CALLS.clear();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aTernaryArgumentIsRewritten(int readFlags) throws Exception {
        Class<?> shapes = patched(Shapes.class, readFlags, "ternary", sized("ternary"));

        shapes.getMethod("ternary", boolean.class).invoke(null, true);
        shapes.getMethod("ternary", boolean.class).invoke(null, false);
        assertEquals(List.of("sized 1", "sized 2"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aSwitchExpressionArgumentWithAThrowingArmIsRewritten(int readFlags) throws Exception {
        Class<?> shapes = patched(Shapes.class, readFlags, "switched", sized("switched"));

        shapes.getMethod("switched", int.class).invoke(null, 0);
        shapes.getMethod("switched", int.class).invoke(null, 1);
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
            () -> shapes.getMethod("switched", int.class).invoke(null, 7));
        assertInstanceOf(IllegalArgumentException.class, thrown.getCause());
        assertEquals(List.of("sized 10", "sized 20"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aLongUnderTheConstructionCountsAsOneFrameEntry(int readFlags) throws Exception {
        // base + new Wide(7L, b ? 1 : 2, s).sum(): a long under the construction and a long
        // argument before the branch. Frames list values, not slots, so the object is at entries
        // 1 and 2, not 2 and 3.
        Class<?> shapes = patched(Shapes.class, readFlags, "wide",
            PatchOp.redirectConstructions(MethodQuery.named("wide"), Wide.class.getName(),
                sym("wide"), Expect.exactly(1)));

        Object one = shapes.getMethod("wide", long.class, boolean.class, String.class)
            .invoke(null, 1_000_000L, true, "abc");
        Object two = shapes.getMethod("wide", long.class, boolean.class, String.class)
            .invoke(null, 1_000_000L, false, "abcd");

        // The factory multiplies the long by 100.
        assertEquals(1_000_000L + 700 + 1 + 3, one);
        assertEquals(1_000_000L + 700 + 2 + 4, two);
        assertEquals(List.of("wide 1", "wide 2"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void nestedConstructionsOfOneTypeAreBothRewritten(int readFlags) throws Exception {
        // new ArrayList<>(new ArrayList<>(b ? xs : ys)): the frames in the inner arguments name
        // both objects.
        Class<?> shapes = patched(Shapes.class, readFlags, "nested",
            PatchOp.redirectConstructions(MethodQuery.named("nested"), ARRAY_LIST,
                sym("copyList"), Expect.exactly(2)));

        Object list = shapes.getMethod("nested", boolean.class, List.class, List.class)
            .invoke(null, false, List.of("x"), List.of("y"));

        assertEquals(List.of("y", "list", "list"), list);
        assertEquals(List.of("list 1", "list 2"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void nestedConstructionsAreRewrittenInEitherOrder(int readFlags) throws Exception {
        // new ArrayList<>(new LinkedHashSet<>(b ? xs : ys)), one operation per type.
        List<Object> expected = List.of("x", "set", "list");
        assertEquals(expected, mixed(readFlags, outerLists(), innerSets()));
        assertEquals(expected, mixed(readFlags, innerSets(), outerLists()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void onlyTheOuterOrOnlyTheInnerConstructionCanBeRewritten(int readFlags) throws Exception {
        assertEquals(List.of("x", "list"), mixed(readFlags, outerLists()));
        assertEquals(List.of("x", "set"), mixed(readFlags, innerSets()));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aConstructionInALoopWithABranchyArgumentIsRewritten(int readFlags) throws Exception {
        Class<?> shapes = patched(Shapes.class, readFlags, "loop",
            PatchOp.redirectConstructions(MethodQuery.named("loop"), AtomicInteger.class.getName(),
                sym("atomicInt"), Expect.exactly(1)));

        // (0 + 1000) + (-1 + 1000) + (2 + 1000) + (-3 + 1000)
        assertEquals(3998, shapes.getMethod("loop", int.class).invoke(null, 4));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void anArmThatThrowsInsteadOfYieldingAnArgumentIsRewritten(int readFlags) throws Exception {
        // new ArrayList<>(xs == null ? fail() : xs)
        Class<?> shapes = patched(Shapes.class, readFlags, "required", copyLists("required"));

        assertEquals(List.of("x", "list"),
            shapes.getMethod("required", List.class).invoke(null, List.of("x")));
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
            () -> shapes.getMethod("required", List.class).invoke(null, (Object) null));
        assertInstanceOf(IllegalStateException.class, thrown.getCause());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aTernaryInAConstructorBodyIsRewritten(int readFlags) throws Exception {
        Class<?> subject = patched(InConstructor.class, readFlags, "<init>",
            PatchOp.redirectConstructions(MethodQuery.named("<init>"), ARRAY_LIST, sym("sized"),
                Expect.exactly(1)));

        Object instance = subject.getConstructor(boolean.class).newInstance(false);

        assertInstanceOf(ArrayList.class, subject.getMethod("list").invoke(instance));
        assertEquals(List.of("sized 2"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aTernaryInASuperConstructorCallIsRewritten(int readFlags) throws Exception {
        // super(new ArrayList<>(small ? 1 : 2)): the frames also hold the uninitialized this.
        Class<?> subject = patched(InSuperCall.class, readFlags, "<init>",
            PatchOp.redirectConstructions(MethodQuery.named("<init>"), ARRAY_LIST, sym("sized"),
                Expect.exactly(1)));

        Object instance = subject.getConstructor(boolean.class).newInstance(true);

        assertInstanceOf(ArrayList.class, ((Base) instance).value());
        assertEquals(List.of("sized 1"), Hooks.CALLS);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aTernaryInAStaticInitializerIsRewritten(int readFlags) throws Exception {
        // Defining the class runs its static initializer.
        patched(InStaticInit.class, readFlags, "<clinit>",
            PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), ARRAY_LIST, sym("sized"),
                Expect.exactly(1)));

        assertEquals(List.of("sized 1"), Hooks.CALLS);
    }

    // Frames javac never writes, which name the object where removing it would break them.

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aFrameInDeadCodeNamingTheObjectFailsThePatch(int readFlags) throws Exception {
        // L0: new ArrayList; dup; iconst_1; <init>(I); areturn, then dead code whose frame holds
        // the object L0 creates and initializes it. Valid, but once the new is gone L0 names
        // iconst_1.
        byte[] original = handWritten((make, created) -> {
            make.visitInsn(Opcodes.ICONST_1);
            init(make);
            make.visitInsn(Opcodes.ARETURN);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 2, new Object[]{created, created});
            make.visitInsn(Opcodes.ICONST_2);
            init(make);
            make.visitInsn(Opcodes.ARETURN);
        });
        defineVerified(original);

        assertFails(original, readFlags, patch(sized("make")), "in make, a stack map "
            + "frame outside the arguments of new ArrayList(I)V names its uninitialized object");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aFrameHoldingTheObjectElsewhereInTheArgumentsFailsThePatch(int readFlags)
        throws Exception {
        // new; dup; iconst_1; goto L3, with dead code between whose frame has the object over
        // an int instead of under the arguments.
        byte[] original = handWritten((make, created) -> {
            Label call = new Label();
            make.visitInsn(Opcodes.ICONST_1);
            make.visitJumpInsn(Opcodes.GOTO, call);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 3,
                new Object[]{Opcodes.INTEGER, created, created});
            make.visitInsn(Opcodes.POP);
            make.visitInsn(Opcodes.POP);
            make.visitInsn(Opcodes.POP);
            make.visitInsn(Opcodes.ACONST_NULL);
            make.visitInsn(Opcodes.ATHROW);
            make.visitLabel(call);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 3,
                new Object[]{created, created, Opcodes.INTEGER});
            init(make);
            make.visitInsn(Opcodes.ARETURN);
        });
        defineVerified(original);

        assertFails(original, readFlags, patch(sized("make")), "in make, a stack map "
            + "frame inside the arguments of new ArrayList(I)V names its uninitialized object "
            + "other than as the two entries under them");
    }

    @Test
    void aOneEntryFrameNamingTheObjectFailsThePatch() throws Exception {
        // As above, but the dead code's frame is same_locals_1_stack_item: one entry, which
        // cannot hold both.
        byte[] original = handWritten((make, created) -> {
            Label call = new Label();
            make.visitInsn(Opcodes.ICONST_1);
            make.visitJumpInsn(Opcodes.GOTO, call);
            make.visitFrame(Opcodes.F_SAME1, 0, null, 1, new Object[]{created});
            make.visitInsn(Opcodes.POP);
            make.visitInsn(Opcodes.ACONST_NULL);
            make.visitInsn(Opcodes.ATHROW);
            make.visitLabel(call);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 3,
                new Object[]{created, created, Opcodes.INTEGER});
            init(make);
            make.visitInsn(Opcodes.ARETURN);
        });
        defineVerified(original);

        assertFails(original, 0, patch(sized("make")), "in make, a stack map frame "
            + "inside the arguments of new ArrayList(I)V names its uninitialized object other "
            + "than as the two entries under them");
        // Expanded, the same frame is a full one holding one entry.
        assertFails(original, ClassReader.EXPAND_FRAMES, patch(sized("make")),
            "other than as the two entries under them");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aDeadFrameNamingTheObjectInsideTheArgumentsFailsThePatch(int readFlags)
        throws Exception {
        // new; dup; iconst_1; goto CALL, then dead code whose frame names the object exactly as
        // the live one does and initializes it. Rewriting would leave that <init> without its
        // receiver, and the verifier checks dead code against its frame too.
        byte[] original = handWritten((make, created) -> {
            Label call = new Label();
            make.visitInsn(Opcodes.ICONST_1);
            make.visitJumpInsn(Opcodes.GOTO, call);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 3,
                new Object[]{created, created, Opcodes.INTEGER});
            init(make);
            make.visitInsn(Opcodes.ARETURN);
            make.visitLabel(call);
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 3,
                new Object[]{created, created, Opcodes.INTEGER});
            init(make);
            make.visitInsn(Opcodes.ARETURN);
        });
        defineVerified(original);

        assertFails(original, readFlags, patch(sized("make")), "in make, a stack map frame in "
            + "dead code names the uninitialized object of new ArrayList(I)V");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aFrameRightAfterTheDupFailsThePatchWhenAnotherFrameIsBeforeTheNew(int readFlags)
        throws Exception {
        // iconst_0; ifeq L; L: FRAME []; new; dup; FRAME [L, L]; iconst_1; <init>; areturn.
        // Removing new and dup would put both frames at one offset, which no class file allows.
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "test/Subject", null,
            "java/lang/Object", null);
        MethodVisitor make = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "make",
            "()Ljava/util/List;", null, null);
        make.visitCode();
        Label created = new Label();
        make.visitInsn(Opcodes.ICONST_0);
        make.visitJumpInsn(Opcodes.IFEQ, created);
        make.visitLabel(created);
        make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 0, new Object[0]);
        make.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
        make.visitInsn(Opcodes.DUP);
        make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 2, new Object[]{created, created});
        make.visitInsn(Opcodes.ICONST_1);
        init(make);
        make.visitInsn(Opcodes.ARETURN);
        make.visitMaxs(3, 0);
        make.visitEnd();
        writer.visitEnd();
        byte[] original = writer.toByteArray();
        defineVerified(original);

        assertFails(original, readFlags, patch(sized("make")), "in make, the arguments of new "
            + "ArrayList(I)V start at a stack map frame");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, ClassReader.EXPAND_FRAMES})
    void aFrameRightAfterTheDupFailsThePatchEvenAlone(int readFlags) throws Exception {
        // With no frame before the new, the rewrite would be valid, but nested constructions can
        // bring two such frames together, and javac never starts arguments at a jump target, so
        // any frame there is refused.
        byte[] original = handWritten((make, created) -> {
            make.visitFrame(Opcodes.F_FULL, 0, new Object[0], 2, new Object[]{created, created});
            make.visitInsn(Opcodes.ICONST_1);
            init(make);
            make.visitInsn(Opcodes.ARETURN);
        });
        defineVerified(original);

        assertFails(original, readFlags, patch(sized("make")), "start at a stack map frame");
    }

    private static List<Object> mixed(int readFlags, PatchOp... ops) throws Exception {
        Hooks.CALLS.clear();
        ClassPatch.Builder builder = ClassPatch.builder("test.constructions.frames")
            .mod("test", "*")
            .target("test.Subject");
        for (PatchOp op : ops) {
            builder.op(op);
        }
        Class<?> shapes = patched(Shapes.class, readFlags, "mixed", builder.build());
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) shapes.getMethod("mixed", boolean.class, List.class,
            List.class).invoke(null, true, List.of("x"), List.of("y"));
        assertInstanceOf(ArrayList.class, list);
        return list;
    }

    private static PatchOp outerLists() {
        return copyLists("mixed");
    }

    private static PatchOp innerSets() {
        return PatchOp.redirectConstructions(MethodQuery.named("mixed"),
            LinkedHashSet.class.getName(), sym("copySet"), Expect.exactly(1));
    }

    private static PatchOp copyLists(String in) {
        return PatchOp.redirectConstructions(MethodQuery.named(in), ARRAY_LIST, sym("copyList"),
            Expect.exactly(1));
    }

    private static PatchOp sized(String in) {
        return PatchOp.redirectConstructions(MethodQuery.named(in), ARRAY_LIST, sym("sized"),
            Expect.exactly(1));
    }

    private static Sym sym(String name) {
        return Sym.of(TABLE, name);
    }

    private static ClassPatch patch(PatchOp op) {
        return ClassPatch.builder("test.constructions.frames")
            .mod("test", "*")
            .target("test.Subject")
            .op(op)
            .build();
    }

    private static Class<?> patched(Class<?> subject, int readFlags, String in, PatchOp op)
        throws Exception {
        return patched(subject, readFlags, in, patch(op));
    }

    // Applies the patch to the javac-compiled class, checks that the method's frames were
    // rewritten rather than dropped, and defines the result with its frames as they are.
    private static Class<?> patched(Class<?> subject, int readFlags, String in, ClassPatch patch)
        throws Exception {
        ClassNode node = read(compiled(subject), readFlags);
        assertTrue(uninitialized(method(node, in)).size() >= 2,
            "the subject should have frames naming an object under construction");
        Map<LabelNode, AbstractInsnNode> before = uninitializedEverywhere(node);

        PatchRecord record = patch.apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertFramesNameOnlyTheirOwnNews(node, before);
        return defineVerified(node);
    }

    /**
     * Checks that every uninitialized entry left in a frame names the {@code new} it named before
     * the patch, which is still there: none names a removed one.
     */
    static void assertFramesNameOnlyTheirOwnNews(ClassNode node,
                                                 Map<LabelNode, AbstractInsnNode> before) {
        for (MethodNode method : node.methods) {
            for (LabelNode label : uninitialized(method)) {
                AbstractInsnNode named = designated(label);
                assertNotNull(before.get(label), "a frame names a label it did not name before");
                assertSame(before.get(label), named, "a frame names another new than before");
                assertEquals(Opcodes.NEW, named.getOpcode());
                assertTrue(method.instructions.contains(named));
            }
        }
    }

    /** What each label naming an uninitialized object in a frame designates. */
    static Map<LabelNode, AbstractInsnNode> uninitializedEverywhere(ClassNode node) {
        Map<LabelNode, AbstractInsnNode> named = new IdentityHashMap<>();
        for (MethodNode method : node.methods) {
            for (LabelNode label : uninitialized(method)) {
                named.put(label, designated(label));
            }
        }
        return named;
    }

    private static List<LabelNode> uninitialized(MethodNode method) {
        List<LabelNode> labels = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FrameNode frame) {
                Stream.concat(entries(frame.local), entries(frame.stack))
                    .filter(LabelNode.class::isInstance)
                    .map(LabelNode.class::cast)
                    .forEach(labels::add);
            }
        }
        return labels;
    }

    private static Stream<Object> entries(List<Object> list) {
        return list == null ? Stream.empty() : list.stream();
    }

    // The instruction a label stands for: the next one that is not a label, line or frame.
    private static AbstractInsnNode designated(LabelNode label) {
        AbstractInsnNode insn = label.getNext();
        while (insn != null && insn.getOpcode() < 0) {
            insn = insn.getNext();
        }
        return insn;
    }

    private static byte[] compiled(Class<?> subject) {
        String resource = subject.getName().replace('.', '/') + ".class";
        try (var in = RedirectConstructionFramesTest.class.getClassLoader()
            .getResourceAsStream(resource)) {
            return java.util.Objects.requireNonNull(in, resource).readAllBytes();
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /** A method body after {@code new ArrayList; dup}, given the label on the {@code new}. */
    private interface Body {
        void write(MethodVisitor method, Label created);
    }

    // static List make() { L0: new ArrayList; dup; <body> }, with the frames the body writes.
    private static byte[] handWritten(Body body) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "test/Subject", null,
            "java/lang/Object", null);
        MethodVisitor make = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "make",
            "()Ljava/util/List;", null, null);
        make.visitCode();
        Label created = new Label();
        make.visitLabel(created);
        make.visitTypeInsn(Opcodes.NEW, ARRAY_LIST);
        make.visitInsn(Opcodes.DUP);
        body.write(make, created);
        make.visitMaxs(3, 0);
        make.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void init(MethodVisitor method) {
        method.visitMethodInsn(Opcodes.INVOKESPECIAL, ARRAY_LIST, "<init>", "(I)V", false);
    }

    /** Compiled by javac; each method has a branch inside the arguments of a construction. */
    public static final class Shapes {
        private Shapes() {
        }

        public static List<Object> ternary(boolean small) {
            return new ArrayList<>(small ? 1 : 2);
        }

        public static List<Object> switched(int k) {
            return new ArrayList<>(switch (k) {
                case 0 -> 10;
                case 1 -> 20;
                default -> throw new IllegalArgumentException("k = " + k);
            });
        }

        public static long wide(long base, boolean b, String s) {
            return base + new Wide(7L, b ? 1 : 2, s).sum();
        }

        public static List<Object> nested(boolean b, List<Object> xs, List<Object> ys) {
            return new ArrayList<>(new ArrayList<>(b ? xs : ys));
        }

        public static List<Object> mixed(boolean b, List<Object> xs, List<Object> ys) {
            return new ArrayList<>(new LinkedHashSet<>(b ? xs : ys));
        }

        public static int loop(int n) {
            int total = 0;
            for (int i = 0; i < n; i++) {
                total += new AtomicInteger(i % 2 == 0 ? i : -i).get();
            }
            return total;
        }

        public static List<Object> required(List<Object> xs) {
            return new ArrayList<>(xs == null ? fail() : xs);
        }

        private static List<Object> fail() {
            throw new IllegalStateException("no list");
        }
    }

    /** Compiled by javac: a branch in the arguments of a construction in a constructor body. */
    public static final class InConstructor {
        private final List<Object> list;

        public InConstructor(boolean small) {
            this.list = new ArrayList<>(small ? 1 : 2);
        }

        public List<Object> list() {
            return this.list;
        }
    }

    /** The superclass of {@link InSuperCall}; loaded normally, so public. */
    public static class Base {
        private final Object value;

        public Base(Object value) {
            this.value = value;
        }

        public Object value() {
            return this.value;
        }
    }

    /** Compiled by javac: a branch in the arguments of a construction passed to super. */
    public static final class InSuperCall extends Base {
        public InSuperCall(boolean small) {
            super(new ArrayList<>(small ? 1 : 2));
        }
    }

    /** Compiled by javac: a branch in the arguments of a construction in a static initializer. */
    public static final class InStaticInit {
        static boolean small = Boolean.parseBoolean("true");
        public static final List<Object> LIST = new ArrayList<>(small ? 1 : 2);

        private InStaticInit() {
        }
    }

    /** Constructed with a long, an int and a reference, to tell values from slots. */
    public static final class Wide {
        private final long a;
        private final int b;
        private final String c;

        public Wide(long a, int b, String c) {
            this.a = a;
            this.b = b;
            this.c = c;
        }

        public long sum() {
            return this.a + this.b + this.c.length();
        }
    }

    /** Factories the patched test classes call. Public: they run in another class loader. */
    public static final class Hooks {
        public static final List<Object> CALLS = new CopyOnWriteArrayList<>();

        private Hooks() {
        }

        public static ArrayList<Object> sized(int capacity) {
            CALLS.add("sized " + capacity);
            return new ArrayList<>(capacity);
        }

        public static ArrayList<Object> copyList(Collection<?> source) {
            ArrayList<Object> copy = new ArrayList<>(source);
            copy.add("list");
            CALLS.add("list " + source.size());
            return copy;
        }

        public static LinkedHashSet<Object> copySet(Collection<?> source) {
            LinkedHashSet<Object> copy = new LinkedHashSet<>(source);
            copy.add("set");
            return copy;
        }

        public static AtomicInteger atomicInt(int value) {
            return new AtomicInteger(value + 1000);
        }

        public static Wide wide(long a, int b, String c) {
            CALLS.add("wide " + b);
            return new Wide(a * 100, b, c);
        }
    }

    /** The test's symbol table: one call per method, read back by {@link SymbolTable}. */
    @SuppressWarnings("unused")
    static final class Symbols {
        private Symbols() {
        }

        static Object sized() {
            return Hooks.sized(0);
        }

        static Object copyList(Collection<?> source) {
            return Hooks.copyList(source);
        }

        static Object copySet() {
            return Hooks.copySet(null);
        }

        static Object atomicInt() {
            return Hooks.atomicInt(0);
        }

        static Object wide() {
            return Hooks.wide(0, 0, null);
        }
    }
}
