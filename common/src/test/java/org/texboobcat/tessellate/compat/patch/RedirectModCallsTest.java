package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PatchOp#redirectModCalls} for each {@link CallKind}, against a stand-in mod built with
 * ASM: {@code testmod/Util} (static methods), {@code testmod/Shape} (an interface with an
 * instance and a static method), {@code testmod/Square} implementing it, {@code testmod/Counter}
 * (a class), and {@code testmod/Caller}, the class being patched.
 */
class RedirectModCallsTest {

    private static final String CALLER = "testmod/Caller";
    private static final String UTIL = "testmod/Util";
    private static final String SHAPE = "testmod/Shape";
    private static final String SQUARE = "testmod/Square";
    private static final String COUNTER = "testmod/Counter";
    private static final String TABLE = Symbols.class.getName();

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeEach
    void setUp() {
        Hooks.CALLS.clear();
        this.hierarchy = RedirectCalls.hierarchy;
        RedirectCalls.hierarchy = (sub, sup) -> null;
    }

    @AfterEach
    void restoreHierarchy() {
        RedirectCalls.hierarchy = this.hierarchy;
    }

    @Test
    void aStaticModCallReachesTheHook() throws Exception {
        ClassNode caller = read(caller());

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callStatic"),
            CallKind.STATIC, "testmod.Util", "add", sym("add"), Expect.exactly(1))).apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(List.of("redirected add in callStatic to RedirectModCallsTest$Hooks.add"),
            record.changes());
        MethodInsnNode call = calls(method(caller, "callStatic")).get(0);
        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals(Hooks.class.getName().replace('.', '/'), call.owner);
        assertEquals(-1, run(caller, "callStatic", 2, 3));
        assertEquals(List.of("add 2 3"), Hooks.CALLS);
    }

    @Test
    void anInterfaceModCallReachesTheHook() throws Exception {
        ClassNode caller = read(caller());

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callInterface"),
            CallKind.INTERFACE, "testmod.Shape", "area", sym("area"), Expect.exactly(1)))
            .apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        MethodInsnNode call = calls(method(caller, "callInterface")).get(1);
        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals(false, call.itf);
        assertEquals(99, run(caller, "callInterface", 4));
        assertEquals(List.of("area testmod.Square 4"), Hooks.CALLS);
    }

    @Test
    void aStaticInterfaceMethodIsAStaticCall() throws Exception {
        ClassNode caller = read(caller());

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callUnit"),
            CallKind.STATIC, "testmod/Shape", "unit", sym("unit"), Expect.exactly(1)))
            .apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(7, run(caller, "callUnit"));
    }

    @Test
    void theOriginalOverloadStillRedirectsVirtualCalls() throws Exception {
        ClassNode legacy = read(caller());
        ClassNode explicit = read(caller());

        PatchRecord before = patch(PatchOp.redirectModCalls(MethodQuery.named("callVirtual"),
            "testmod.Counter", "next", sym("next"), Expect.exactly(1))).apply(legacy);
        PatchRecord after = patch(PatchOp.redirectModCalls(MethodQuery.named("callVirtual"),
            CallKind.VIRTUAL, "testmod.Counter", "next", sym("next"), Expect.exactly(1)))
            .apply(explicit);

        assertEquals(PatchRecord.Status.APPLIED, before.status(), before.detail());
        assertEquals(before.changes(), after.changes());
        assertArrayEquals(write(legacy), write(explicit));
        assertEquals(1005, run(legacy, "callVirtual", 5));
        assertEquals(List.of("next testmod.Counter 5"), Hooks.CALLS);
    }

    @Test
    void eachKindMatchesOnlyItsOwnInstruction() {
        // Same owner, name and descriptor, different call instruction: not the call asked for.
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.VIRTUAL, "testmod.Shape",
            "area", sym("area"), Expect.atLeast(1)), "expected at least 1 call(s), found 0");
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.INTERFACE,
            "testmod.Counter", "next", sym("next"), Expect.atLeast(1)),
            "expected at least 1 call(s), found 0");
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC,
            "testmod.Counter", "next", sym("next"), Expect.atLeast(1)),
            "expected at least 1 call(s), found 0");
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.INTERFACE,
            "testmod.Shape", "unit", sym("staticUnitAsInstance"), Expect.atLeast(1)),
            "expected at least 1 call(s), found 0");
    }

    @Test
    void aModCallWithAnotherDescriptorIsLeftAlone() {
        // As if the mod's add took longs in this version.
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC, "testmod.Util",
            "add", sym("addLongs"), Expect.exactly(1)), "expected exactly 1 call(s), found 0");
    }

    @Test
    void anInstanceCallNeedsAHookTakingTheReceiver() {
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.INTERFACE,
            "testmod.Shape", "area", sym("unit"), Expect.exactly(1)),
            "redirect Shape.area: the hook must take the receiver first");
    }

    @Test
    void theHookMustBeStatic() {
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC, "testmod.Util",
            "add", sym("mapSize"), Expect.exactly(1)), "must be a static method");
    }

    @Test
    void aReceiverThatIsNotASupertypeIsRejected() {
        RedirectCalls.hierarchy = (sub, sup) -> false;
        assertFails(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.INTERFACE,
                "testmod.Shape", "area", sym("areaOfRunnable"), Expect.exactly(1)),
            "hook argument 0 is java.lang.Runnable, the call passes testmod.Shape");
    }

    @Test
    void anInterfaceReceiverWidensToASuperInterfaceWithTheRealHierarchy() throws Exception {
        // In-game the hierarchy is Mixin's; it must find super-interfaces, not just classes.
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        ClassNode caller = read(caller());

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callList"),
            CallKind.INTERFACE, "java.util.List", "size", sym("sizeOf"), Expect.exactly(1)))
            .apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(102, run(caller, "callList"));
        assertEquals(List.of("sizeOf 2"), Hooks.CALLS);
    }

    @Test
    void anUnrelatedInterfaceIsRejectedWithTheRealHierarchy() {
        RedirectCalls.hierarchy = RedirectCalls::mixinHierarchy;
        assertFails(PatchOp.redirectModCalls(MethodQuery.named("callList"), CallKind.INTERFACE,
                "java.util.List", "size", sym("sizeOfMap"), Expect.exactly(1)),
            "hook argument 0 is java.util.Map, the call passes java.util.List");
    }

    @Test
    void expectedCountsAreEnforced() {
        assertFails(PatchOp.redirectModCalls(MethodQuery.named("callStaticTwice"),
                CallKind.STATIC, "testmod.Util", "add", sym("add"), Expect.exactly(1)),
            "expected exactly 1 call(s), found 2");
        assertFails(PatchOp.redirectModCalls(MethodQuery.named("gone"), CallKind.STATIC,
                "testmod.Util", "add", sym("add"), Expect.exactly(1)),
            "no method matches gone");

        ClassNode caller = read(caller());
        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC,
            "testmod.Util", "add", sym("add"), Expect.exactly(3))).apply(caller);
        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
    }

    @Test
    void aFailingOperationLeavesTheOtherKindsAlone() {
        ClassPatch patch = ClassPatch.builder("test.mod-calls.all-or-nothing")
            .mod("test", "*")
            .target("testmod.Caller")
            .op(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.INTERFACE, "testmod.Shape",
                "area", sym("area"), Expect.exactly(1)))
            .op(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC, "testmod.Util",
                "add", sym("addLongs"), Expect.exactly(1)))
            .build();
        assertFails(patch, "found 0");
    }

    @Test
    void twoOperationsOnOneModCallFailThePatch() {
        ClassPatch twice = ClassPatch.builder("test.mod-calls.twice")
            .mod("test", "*")
            .target("testmod.Caller")
            .op(PatchOp.redirectModCalls(MethodQuery.named("callStatic"), CallKind.STATIC,
                "testmod.Util", "add", sym("add"), Expect.exactly(1)))
            .op(PatchOp.redirectModCalls(MethodQuery.any(), CallKind.STATIC, "testmod.Util",
                "add", sym("add"), Expect.atLeast(1)))
            .build();
        assertFails(twice, "a call to add is already changed by another operation");
    }

    /**
     * MixinExtras runs {@code @WrapOperation}, {@code @WrapWithCondition} and
     * {@code @ModifyExpressionValue} after the patches, on call instructions it picked before
     * them, and checks the other mod's handler against the call's argument types.
     */
    @Test
    void aCallAnotherModIsAboutToWrapStaysInPlaceWithItsTypes() throws Exception {
        ClassNode caller = read(caller());
        MethodNode method = method(caller, "callVirtual");
        MethodInsnNode queued = calls(method).get(1);
        List<Type> types = operands(queued);

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callVirtual"),
            "testmod.Counter", "next", sym("next"), Expect.exactly(1))).apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertTrue(method.instructions.contains(queued), "the queued call was removed");
        assertEquals(types, operands(queued));
        wrap(caller, method, queued);
        assertEquals(2005, run(caller, "callVirtual", 5));
        assertEquals(List.of("next testmod.Counter 5"), Hooks.CALLS);
    }

    @Test
    void callsToOneHookShareABridge() throws Exception {
        ClassNode caller = read(caller());
        ClassPatch patch = patch(PatchOp.redirectModCalls(MethodQuery.named("callVirtual"),
            "testmod.Counter", "next", sym("next"), Expect.exactly(1)));
        int methods = caller.methods.size();
        assertEquals(PatchRecord.Status.APPLIED, patch.apply(caller).status());
        MethodInsnNode bridged = calls(method(caller, "callVirtual")).get(1);
        MethodNode again = method(read(caller()), "callVirtual");
        again.name = "callVirtualAgain";
        caller.methods.add(again);

        PatchRecord record = patch(PatchOp.redirectModCalls(MethodQuery.named("callVirtualAgain"),
            "testmod.Counter", "next", sym("next"), Expect.exactly(1))).apply(caller);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(bridged.name, calls(again).get(1).name);
        assertEquals(methods + 2, caller.methods.size());
        assertEquals(1005, run(caller, "callVirtualAgain", 5));
    }

    // The types a call takes off the stack, receiver first.
    private static List<Type> operands(MethodInsnNode call) {
        List<Type> types = new ArrayList<>(Arrays.asList(Type.getArgumentTypes(call.desc)));
        if (call.getOpcode() != Opcodes.INVOKESTATIC) {
            types.add(0, Type.getObjectType(call.owner));
        }
        return types;
    }

    // What @WrapOperation does: moves the call into a method of its own and calls that instead.
    private static void wrap(ClassNode node, MethodNode method, MethodInsnNode call) {
        String desc = Type.getMethodDescriptor(Type.getReturnType(call.desc),
            operands(call).toArray(Type[]::new));
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC,
            "wrapOperation$test", desc, null, null);
        handler.visitVarInsn(Opcodes.ALOAD, 0);
        handler.visitVarInsn(Opcodes.ILOAD, 1);
        handler.visitMethodInsn(call.getOpcode(), call.owner, call.name, call.desc, call.itf);
        handler.visitIntInsn(Opcodes.SIPUSH, 1000);
        handler.visitInsn(Opcodes.IADD);
        handler.visitInsn(Opcodes.IRETURN);
        handler.visitMaxs(2, 2);
        node.methods.add(handler);
        method.instructions.insertBefore(call, new MethodInsnNode(Opcodes.INVOKESTATIC, node.name,
            handler.name, desc, false));
        method.instructions.remove(call);
    }

    private static byte[] util() {
        return generate(UTIL, "java/lang/Object", Opcodes.ACC_PUBLIC, writer -> {
            MethodVisitor add = method(writer, Opcodes.ACC_STATIC, "add", "(II)I");
            add.visitVarInsn(Opcodes.ILOAD, 0);
            add.visitVarInsn(Opcodes.ILOAD, 1);
            add.visitInsn(Opcodes.IADD);
            end(add, Opcodes.IRETURN);
        });
    }

    private static byte[] shape() {
        return generate(SHAPE, "java/lang/Object",
            Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, writer -> {
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "area", "(I)I", null,
                    null).visitEnd();
                MethodVisitor unit = method(writer, Opcodes.ACC_STATIC, "unit", "()I");
                unit.visitInsn(Opcodes.ICONST_1);
                end(unit, Opcodes.IRETURN);
            });
    }

    private static byte[] square() {
        return generate(SQUARE, "java/lang/Object", Opcodes.ACC_PUBLIC, new String[] {SHAPE},
            writer -> {
                defaultConstructor(writer);
                MethodVisitor area = method(writer, 0, "area", "(I)I");
                area.visitVarInsn(Opcodes.ILOAD, 1);
                area.visitVarInsn(Opcodes.ILOAD, 1);
                area.visitInsn(Opcodes.IMUL);
                end(area, Opcodes.IRETURN);
            });
    }

    private static byte[] counter() {
        return generate(COUNTER, "java/lang/Object", Opcodes.ACC_PUBLIC, writer -> {
            defaultConstructor(writer);
            MethodVisitor next = method(writer, 0, "next", "(I)I");
            next.visitVarInsn(Opcodes.ILOAD, 1);
            next.visitInsn(Opcodes.ICONST_1);
            next.visitInsn(Opcodes.IADD);
            end(next, Opcodes.IRETURN);
        });
    }

    private static byte[] caller() {
        return generate(CALLER, "java/lang/Object", Opcodes.ACC_PUBLIC, writer -> {
            // static int callStatic(int a, int b) { return Util.add(a, b); }
            MethodVisitor callStatic = method(writer, Opcodes.ACC_STATIC, "callStatic", "(II)I");
            callStatic.visitVarInsn(Opcodes.ILOAD, 0);
            callStatic.visitVarInsn(Opcodes.ILOAD, 1);
            callStatic.visitMethodInsn(Opcodes.INVOKESTATIC, UTIL, "add", "(II)I", false);
            end(callStatic, Opcodes.IRETURN);

            // static int callStaticTwice(int a) { return Util.add(Util.add(a, a), a); }
            MethodVisitor twice = method(writer, Opcodes.ACC_STATIC, "callStaticTwice", "(I)I");
            twice.visitVarInsn(Opcodes.ILOAD, 0);
            twice.visitVarInsn(Opcodes.ILOAD, 0);
            twice.visitMethodInsn(Opcodes.INVOKESTATIC, UTIL, "add", "(II)I", false);
            twice.visitVarInsn(Opcodes.ILOAD, 0);
            twice.visitMethodInsn(Opcodes.INVOKESTATIC, UTIL, "add", "(II)I", false);
            end(twice, Opcodes.IRETURN);

            // static int callInterface(int x) { Shape s = new Square(); return s.area(x); }
            MethodVisitor callInterface = method(writer, Opcodes.ACC_STATIC, "callInterface",
                "(I)I");
            callInterface.visitTypeInsn(Opcodes.NEW, SQUARE);
            callInterface.visitInsn(Opcodes.DUP);
            callInterface.visitMethodInsn(Opcodes.INVOKESPECIAL, SQUARE, "<init>", "()V", false);
            callInterface.visitVarInsn(Opcodes.ILOAD, 0);
            callInterface.visitMethodInsn(Opcodes.INVOKEINTERFACE, SHAPE, "area", "(I)I", true);
            end(callInterface, Opcodes.IRETURN);

            // static int callUnit() { return Shape.unit(); }
            MethodVisitor callUnit = method(writer, Opcodes.ACC_STATIC, "callUnit", "()I");
            callUnit.visitMethodInsn(Opcodes.INVOKESTATIC, SHAPE, "unit", "()I", true);
            end(callUnit, Opcodes.IRETURN);

            // static int callVirtual(int x) { return new Counter().next(x); }
            MethodVisitor callVirtual = method(writer, Opcodes.ACC_STATIC, "callVirtual", "(I)I");
            callVirtual.visitTypeInsn(Opcodes.NEW, COUNTER);
            callVirtual.visitInsn(Opcodes.DUP);
            callVirtual.visitMethodInsn(Opcodes.INVOKESPECIAL, COUNTER, "<init>", "()V", false);
            callVirtual.visitVarInsn(Opcodes.ILOAD, 0);
            callVirtual.visitMethodInsn(Opcodes.INVOKEVIRTUAL, COUNTER, "next", "(I)I", false);
            end(callVirtual, Opcodes.IRETURN);

            // static int callList() { return List.of("a", "b").size(); }
            MethodVisitor callList = method(writer, Opcodes.ACC_STATIC, "callList", "()I");
            callList.visitLdcInsn("a");
            callList.visitLdcInsn("b");
            callList.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/util/List;", true);
            callList.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I",
                true);
            end(callList, Opcodes.IRETURN);
        });
    }

    private static Sym sym(String name) {
        return Sym.of(TABLE, name);
    }

    private static ClassPatch patch(PatchOp op) {
        return ClassPatch.builder("test.mod-calls.patch")
            .mod("test", "*")
            .target("testmod.Caller")
            .op(op)
            .build();
    }

    private static void assertFails(PatchOp op, String reason) {
        assertFails(patch(op), reason);
    }

    private static void assertFails(ClassPatch patch, String reason) {
        ClassNode node = read(caller());
        byte[] before = write(node);
        PatchRecord record = patch.apply(node);
        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains(reason), record.detail());
        assertArrayEquals(before, write(node), "a failed patch must leave the class untouched");
    }

    // Verifies the patched caller, defines it with the stand-in mod in a fresh loader (which runs
    // the JVM's verifier) and calls one of its static int methods.
    private static int run(ClassNode caller, String name, Object... args) throws Exception {
        byte[] bytes = write(caller);
        Map<String, byte[]> classes = new HashMap<>();
        classes.put(UTIL, util());
        classes.put(SHAPE, shape());
        classes.put(SQUARE, square());
        classes.put(COUNTER, counter());
        classes.put(CALLER, bytes);
        Loader loader = new Loader(classes);
        verify(bytes, loader);
        Class<?> type = Class.forName(CALLER.replace('/', '.'), true, loader);
        Method method = Arrays.stream(type.getMethods())
            .filter(candidate -> candidate.getName().equals(name)).findFirst().orElseThrow();
        return (Integer) method.invoke(null, args);
    }

    private static void verify(byte[] bytes, ClassLoader loader) throws AnalyzerException {
        ClassNode node = read(bytes);
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
        StringWriter problems = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(bytes), loader, false,
            new PrintWriter(problems));
        assertEquals("", problems.toString());
    }

    private static byte[] generate(String name, String superName, int access,
                                   Consumer<ClassWriter> body) {
        return generate(name, superName, access, null, body);
    }

    private static byte[] generate(String name, String superName, int access,
                                   String[] interfaces, Consumer<ClassWriter> body) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        int flags = (access & Opcodes.ACC_INTERFACE) != 0 ? access : access | Opcodes.ACC_SUPER;
        writer.visit(Opcodes.V21, flags, name, null, superName, interfaces);
        body.accept(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void defaultConstructor(ClassWriter writer) {
        MethodVisitor init = method(writer, 0, "<init>", "()V");
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        end(init, Opcodes.RETURN);
    }

    private static MethodVisitor method(ClassWriter writer, int access, String name,
                                        String desc) {
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | access, name, desc, null,
            null);
        method.visitCode();
        return method;
    }

    private static void end(MethodVisitor method, int returnOpcode) {
        method.visitInsn(returnOpcode);
        method.visitMaxs(0, 0);
        method.visitEnd();
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst()
            .orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        return Arrays.stream(method.instructions.toArray())
            .filter(MethodInsnNode.class::isInstance)
            .map(MethodInsnNode.class::cast)
            .toList();
    }

    private static final class Loader extends ClassLoader {
        private final Map<String, byte[]> classes;

        Loader(Map<String, byte[]> classes) {
            super(RedirectModCallsTest.class.getClassLoader());
            this.classes = classes;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = this.classes.get(name.replace('.', '/'));
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return defineClass(name, bytes, 0, bytes.length);
        }
    }

    /** The hooks the patched caller calls. Public: it runs in another class loader. */
    public static final class Hooks {
        public static final List<String> CALLS = new CopyOnWriteArrayList<>();

        private Hooks() {
        }

        public static int add(int a, int b) {
            CALLS.add("add " + a + " " + b);
            return -1;
        }

        public static long addLongs(long a, long b) {
            return a + b;
        }

        public static int area(Object shape, int scale) {
            CALLS.add("area " + shape.getClass().getName() + " " + scale);
            return 99;
        }

        public static int areaOfRunnable(Runnable shape, int scale) {
            return scale;
        }

        public static int unit() {
            return 7;
        }

        public static int staticUnitAsInstance(Object shape) {
            return 7;
        }

        public static int next(Object counter, int step) {
            CALLS.add("next " + counter.getClass().getName() + " " + step);
            return 1000 + step;
        }

        public static int sizeOf(java.util.Collection<?> values) {
            CALLS.add("sizeOf " + values.size());
            return 100 + values.size();
        }

        public static int sizeOfMap(Map<?, ?> values) {
            return values.size();
        }
    }

    @SuppressWarnings("unused")
    static final class Symbols {
        private Symbols() {
        }

        static int add() {
            return Hooks.add(0, 0);
        }

        static long addLongs() {
            return Hooks.addLongs(0, 0);
        }

        static int area(Object shape) {
            return Hooks.area(shape, 0);
        }

        static int areaOfRunnable() {
            return Hooks.areaOfRunnable(null, 0);
        }

        static int unit() {
            return Hooks.unit();
        }

        static int staticUnitAsInstance() {
            return Hooks.staticUnitAsInstance(null);
        }

        static int next(Object counter) {
            return Hooks.next(counter, 0);
        }

        static int sizeOf(java.util.Collection<?> values) {
            return Hooks.sizeOf(values);
        }

        static int sizeOfMap(Map<?, ?> values) {
            return Hooks.sizeOfMap(values);
        }

        static int mapSize(Map<?, ?> map) {
            return map.size();
        }
    }
}
