package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.objectweb.asm.util.CheckClassAdapter;
import org.objectweb.asm.util.Textifier;
import org.objectweb.asm.util.TraceMethodVisitor;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Test helpers for {@link ClassPatch} authors: build stand-in classes shaped like the target mod's,
 * run patches over them the way {@link CompatPatchPlugin#postApply} does, check exactly what
 * changed, verify the result, and define and run it in a throwaway class loader.
 *
 * Never copy the target mod's class files into tests; build stand-ins with only the members and
 * calls the patches look for, using real descriptors (learn them with {@code javap -p -c}).
 *
 * <pre>{@code
 * ClassNode node = PatchTestKit.newClass("com/example/Cache");
 * PatchTestKit.method(node, ACC_PUBLIC, "clear", "()V").probe("clear").ret();
 * node = PatchTestKit.finish(node);
 * ClassNode before = PatchTestKit.copy(node);
 * List<PatchRecord> records = PatchTestKit.applyRegistered("com.example.Cache", node);
 * PatchTestKit.assertOnlySynchronized(before, node, "clear()V");
 * PatchTestKit.StandInLoader loader = PatchTestKit.loader(node);
 * PatchTestKit.verify(node, loader);
 * }</pre>
 */
public final class PatchTestKit {

    public static final int CLASS_VERSION = Opcodes.V21;
    private static final String PROBE = Type.getInternalName(Probe.class);

    private PatchTestKit() {
    }

    /** A public class extending {@code Object}. Names are internal names (slashes). */
    public static ClassNode newClass(String name, String... interfaces) {
        return newClass(Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, "java/lang/Object",
            interfaces);
    }

    public static ClassNode newClass(int access, String name, String superName,
                                     String... interfaces) {
        ClassNode node = new ClassNode();
        node.version = CLASS_VERSION;
        node.access = access;
        node.name = name;
        node.superName = superName;
        node.interfaces = new ArrayList<>(Arrays.asList(interfaces));
        return node;
    }

    public static ClassNode newInterface(String name, String... interfaces) {
        return newClass(Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT, name,
            "java/lang/Object", interfaces);
    }

    public static FieldNode field(ClassNode node, int access, String name, String desc) {
        FieldNode field = new FieldNode(access, name, desc, null, null);
        node.fields.add(field);
        return field;
    }

    /** Adds a method to {@code node} and returns a builder for its code. */
    public static Code method(ClassNode node, int access, String name, String desc) {
        MethodNode method = new MethodNode(access, name, desc, null, null);
        node.methods.add(method);
        return new Code(node, method);
    }

    /** Adds {@code public <init>()V} calling the superclass's no-argument constructor. */
    public static void defaultConstructor(ClassNode node) {
        method(node, Opcodes.ACC_PUBLIC, "<init>", "()V").superInit().ret();
    }

    /**
     * Writes the class with computed frames and maxima and reads it back, as Mixin would hand it
     * to a plugin. Stand-ins must not merge two different reference types at a branch target:
     * frames are computed without loading classes.
     */
    public static ClassNode finish(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        node.accept(writer);
        return read(writer.toByteArray());
    }

    public static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    /** The class file as it stands, frames and maxima untouched. */
    public static byte[] bytes(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    public static ClassNode copy(ClassNode node) {
        return read(bytes(node));
    }

    public static final class Code {
        private final ClassNode owner;
        private final MethodNode method;

        private Code(ClassNode owner, MethodNode method) {
            this.owner = owner;
            this.method = method;
        }

        public MethodNode node() {
            return this.method;
        }

        public Code insn(AbstractInsnNode insn) {
            this.method.instructions.add(insn);
            return this;
        }

        public Code op(int opcode) {
            return this.insn(new InsnNode(opcode));
        }

        public Code aload(int slot) {
            return this.insn(new VarInsnNode(Opcodes.ALOAD, slot));
        }

        public Code astore(int slot) {
            return this.insn(new VarInsnNode(Opcodes.ASTORE, slot));
        }

        public Code iload(int slot) {
            return this.insn(new VarInsnNode(Opcodes.ILOAD, slot));
        }

        public Code lload(int slot) {
            return this.insn(new VarInsnNode(Opcodes.LLOAD, slot));
        }

        public Code lstore(int slot) {
            return this.insn(new VarInsnNode(Opcodes.LSTORE, slot));
        }

        public Code iconst(int value) {
            if (value >= -1 && value <= 5) {
                return this.op(Opcodes.ICONST_0 + value);
            }
            if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
                return this.insn(new IntInsnNode(Opcodes.BIPUSH, value));
            }
            if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
                return this.insn(new IntInsnNode(Opcodes.SIPUSH, value));
            }
            return this.ldc(value);
        }

        public Code ldc(Object constant) {
            return this.insn(new LdcInsnNode(constant));
        }

        public Code typeInsn(int opcode, String type) {
            return this.insn(new TypeInsnNode(opcode, type));
        }

        public Code getfield(String owner, String name, String desc) {
            return this.insn(new FieldInsnNode(Opcodes.GETFIELD, owner, name, desc));
        }

        public Code putfield(String owner, String name, String desc) {
            return this.insn(new FieldInsnNode(Opcodes.PUTFIELD, owner, name, desc));
        }

        public Code getstatic(String owner, String name, String desc) {
            return this.insn(new FieldInsnNode(Opcodes.GETSTATIC, owner, name, desc));
        }

        public Code putstatic(String owner, String name, String desc) {
            return this.insn(new FieldInsnNode(Opcodes.PUTSTATIC, owner, name, desc));
        }

        public Code invokevirtual(String owner, String name, String desc) {
            return this.insn(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, owner, name, desc, false));
        }

        public Code invokestatic(String owner, String name, String desc) {
            return this.insn(new MethodInsnNode(Opcodes.INVOKESTATIC, owner, name, desc, false));
        }

        public Code invokespecial(String owner, String name, String desc) {
            return this.insn(new MethodInsnNode(Opcodes.INVOKESPECIAL, owner, name, desc, false));
        }

        public Code invokeinterface(String owner, String name, String desc) {
            return this.insn(new MethodInsnNode(Opcodes.INVOKEINTERFACE, owner, name, desc,
                true));
        }

        public Code jump(int opcode, LabelNode target) {
            return this.insn(new JumpInsnNode(opcode, target));
        }

        public Code label(LabelNode label) {
            return this.insn(label);
        }

        /** {@code new type(); } with a no-argument constructor, leaving the object on the stack. */
        public Code newObject(String type) {
            return this.typeInsn(Opcodes.NEW, type).op(Opcodes.DUP)
                .invokespecial(type, "<init>", "()V");
        }

        public Code superInit() {
            return this.aload(0).invokespecial(this.owner.superName, "<init>", "()V");
        }

        /** Loads the receiver (if any) and every argument, in order. */
        public Code loadArgs() {
            int slot = 0;
            if ((this.method.access & Opcodes.ACC_STATIC) == 0) {
                this.aload(0);
                slot = 1;
            }
            for (Type argument : Type.getArgumentTypes(this.method.desc)) {
                this.insn(new VarInsnNode(argument.getOpcode(Opcodes.ILOAD), slot));
                slot += argument.getSize();
            }
            return this;
        }

        /**
         * Reports {@code label} to {@link Probe} with whether the thread holds the lock a
         * {@code synchronized} modifier would take: {@code this}, or the class for a static
         * method.
         */
        public Code probe(String label) {
            this.ldc(label);
            if ((this.method.access & Opcodes.ACC_STATIC) != 0) {
                this.ldc(Type.getObjectType(this.owner.name));
            } else {
                this.aload(0);
            }
            return this.invokestatic(PROBE, "hit", "(Ljava/lang/String;Ljava/lang/Object;)V");
        }

        /** Like {@link #probe(String)}, also reporting three int locals. */
        public Code probe(String label, int xSlot, int ySlot, int zSlot) {
            this.ldc(label);
            if ((this.method.access & Opcodes.ACC_STATIC) != 0) {
                this.ldc(Type.getObjectType(this.owner.name));
            } else {
                this.aload(0);
            }
            this.iload(xSlot).iload(ySlot).iload(zSlot);
            return this.invokestatic(PROBE, "hit", "(Ljava/lang/String;Ljava/lang/Object;III)V");
        }

        /** Returns the method's default value: nothing, zero, false or null. */
        public Code ret() {
            Type returns = Type.getReturnType(this.method.desc);
            switch (returns.getSort()) {
                case Type.VOID -> {
                    return this.op(Opcodes.RETURN);
                }
                case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> this.iconst(0);
                case Type.LONG -> this.op(Opcodes.LCONST_0);
                case Type.FLOAT -> this.op(Opcodes.FCONST_0);
                case Type.DOUBLE -> this.op(Opcodes.DCONST_0);
                default -> this.op(Opcodes.ACONST_NULL);
            }
            return this.returnTop();
        }

        public Code returnTop() {
            return this.op(Type.getReturnType(this.method.desc).getOpcode(Opcodes.IRETURN));
        }
    }

    public static MethodNode method(ClassNode node, String name, String desc) {
        return node.methods.stream()
            .filter(method -> method.name.equals(name) && method.desc.equals(desc))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no method " + name + desc + " in " + node.name));
    }

    public static MethodNode method(ClassNode node, String name) {
        List<MethodNode> found = node.methods.stream()
            .filter(method -> method.name.equals(name)).toList();
        assertEquals(1, found.size(), "methods named " + name + " in " + node.name);
        return found.get(0);
    }

    public static List<MethodInsnNode> calls(MethodNode method) {
        return StreamSupport.stream(method.instructions.spliterator(), false)
            .filter(MethodInsnNode.class::isInstance)
            .map(MethodInsnNode.class::cast)
            .toList();
    }

    /** {@code name + desc}, the key used by the comparison helpers. */
    public static String key(MethodNode method) {
        return method.name + method.desc;
    }

    /** Which methods {@code query} selects, as a patch operation would see them. */
    public static List<MethodNode> select(MethodQuery query, ClassNode node) {
        return query.select(node, new PatchContext(node.name.replace('/', '.')));
    }

    /**
     * Every registered patch for a target class, in registry order. Fails if there is none, so a
     * mistyped target cannot make a test pass with nothing applied.
     */
    public static List<ClassPatch> patchesFor(String targetBinaryName) {
        List<ClassPatch> patches = PatchRegistry.all().stream()
            .filter(patch -> patch.target().equals(targetBinaryName))
            .toList();
        if (patches.isEmpty()) {
            throw new AssertionError("no registered patch targets " + targetBinaryName);
        }
        return patches;
    }

    public static ClassPatch patch(String id) {
        return PatchRegistry.all().stream()
            .filter(patch -> patch.id().equals(id))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no registered patch " + id));
    }

    /**
     * Applies patches to one class in order, as {@link CompatPatchPlugin#postApply} does: each
     * one independently, a throwing patch recorded as failed rather than escaping.
     */
    public static List<PatchRecord> applyAll(List<ClassPatch> patches, ClassNode node) {
        List<PatchRecord> records = new ArrayList<>();
        for (ClassPatch patch : patches) {
            PatchRecord record;
            try {
                record = patch.apply(node);
            } catch (RuntimeException e) {
                record = PatchRecord.failed(patch, e.toString());
            }
            records.add(record);
        }
        return records;
    }

    /** {@link #applyAll} with every registered patch for {@code targetBinaryName}. */
    public static List<PatchRecord> applyRegistered(String targetBinaryName, ClassNode node) {
        return applyAll(patchesFor(targetBinaryName), node);
    }

    /** Applies the registered patch {@code id} alone and fails unless it applied. */
    public static PatchRecord apply1(String id, ClassNode node) {
        PatchRecord record = patch(id).apply(node);
        assertApplied(record);
        return record;
    }

    public static void assertApplied(PatchRecord record) {
        assertEquals(PatchRecord.Status.APPLIED, record.status(),
            record.id() + ": " + record.detail());
    }

    public static void assertFailed(PatchRecord record) {
        assertEquals(PatchRecord.Status.FAILED, record.status(), record.id() + " applied: "
            + record.changes());
        assertTrue(record.changes().isEmpty(), "a failed patch reports no changes");
    }

    public static void resetLedger() {
        PatchLedger.clear();
    }

    /** The method's access flags and code as text, for exact comparisons. */
    public static String text(MethodNode method) {
        Textifier printer = new Textifier();
        TraceMethodVisitor tracer = new TraceMethodVisitor(printer);
        method.accept(tracer);
        StringWriter out = new StringWriter();
        try (PrintWriter writer = new PrintWriter(out)) {
            writer.println("access 0x" + Integer.toHexString(method.access));
            printer.print(writer);
        }
        return out.toString();
    }

    /** The instruction text of one call, as {@link #text} prints it. */
    public static String callText(int opcode, String owner, String name, String desc,
                                  boolean itf) {
        MethodNode method = new MethodNode(Opcodes.ACC_STATIC, "x", "()V", null, null);
        method.instructions.add(new MethodInsnNode(opcode, owner, name, desc, itf));
        // The line after the access line; the rest is MAXSTACK and MAXLOCALS.
        return text(method).lines().skip(1).findFirst().orElseThrow().strip();
    }

    public static String callText(MemberRef ref) {
        return callText(ref.opcode(), ref.owner(), ref.name(), ref.desc(), ref.itf());
    }

    /** Fails unless the class is byte for byte what {@code before} was. */
    public static void assertUnchanged(ClassNode before, ClassNode after) {
        assertArrayEquals(bytes(before), bytes(after), () -> "class " + after.name
            + " changed: " + changedMethods(before, after));
    }

    /**
     * Method keys whose access or code differ, with what changed, and keys of methods added
     * ("added"). Also fails if methods were removed or reordered, or if anything outside the
     * methods changed.
     */
    public static Map<String, String> changedMethods(ClassNode before, ClassNode patched) {
        ClassNode after = withoutBridges(patched);
        List<String> beforeKeys = before.methods.stream().map(PatchTestKit::key).toList();
        List<String> kept = after.methods.stream().map(PatchTestKit::key)
            .filter(beforeKeys::contains).toList();
        assertEquals(beforeKeys, kept, "methods removed or reordered");
        assertArrayEquals(bytes(withoutMethods(before)), bytes(withoutMethods(after)),
            "something other than methods changed in " + after.name);
        Map<String, String> changed = new LinkedHashMap<>();
        for (MethodNode now : after.methods) {
            int index = beforeKeys.indexOf(key(now));
            if (index < 0) {
                changed.put(key(now), "added");
                continue;
            }
            MethodNode old = before.methods.get(index);
            if (!text(old).equals(text(now))) {
                changed.put(key(old), old.access != now.access
                    ? "access 0x" + Integer.toHexString(old.access) + " -> 0x"
                    + Integer.toHexString(now.access) : "code");
            }
        }
        return changed;
    }

    private static ClassNode withoutMethods(ClassNode node) {
        ClassNode copy = copy(node);
        copy.methods.clear();
        return copy;
    }

    /**
     * Fails unless exactly the given methods (keys {@code name + desc}) changed, each only by
     * gaining {@code ACC_SYNCHRONIZED}.
     */
    public static void assertOnlySynchronized(ClassNode before, ClassNode after,
                                              String... methodKeys) {
        Map<String, String> changed = changedMethods(before, after);
        assertEquals(List.of(methodKeys), List.copyOf(changed.keySet()), "changed methods");
        for (String methodKey : methodKeys) {
            MethodNode old = byKey(before, methodKey);
            MethodNode now = byKey(after, methodKey);
            assertEquals(0, old.access & Opcodes.ACC_SYNCHRONIZED, methodKey + " was synchronized");
            assertEquals(old.access | Opcodes.ACC_SYNCHRONIZED, now.access, methodKey + " access");
            MethodNode sameAccess = copy(after).methods.get(after.methods.indexOf(now));
            sameAccess.access = old.access;
            assertEquals(text(old), text(sameAccess), methodKey + " code changed");
        }
    }

    /**
     * Fails unless {@code methodKey}'s code is {@code before}'s with exactly {@code count}
     * occurrences of the {@code original} call replaced by the {@code replacement} call, and
     * nothing else in it changed.
     */
    public static void assertCallsReplaced(ClassNode before, ClassNode after, String methodKey,
                                           String original, String replacement, int count) {
        String oldText = text(byKey(before, methodKey));
        String newText = text(byKey(withoutBridges(after), methodKey));
        List<String> oldLines = oldText.lines().toList();
        List<String> newLines = newText.lines().toList();
        assertEquals(oldLines.size(), newLines.size(), methodKey + " instruction count");
        int replaced = 0;
        for (int i = 0; i < oldLines.size(); i++) {
            String was = oldLines.get(i).strip();
            String now = newLines.get(i).strip();
            if (was.equals(now)) {
                continue;
            }
            assertEquals(original, was, methodKey + " line " + i + " changed unexpectedly");
            assertEquals(replacement, now, methodKey + " line " + i);
            replaced++;
        }
        assertEquals(count, replaced, "calls replaced in " + methodKey);
    }

    /**
     * A copy of the class with calls to the bridges {@link PatchOp#redirectCalls} adds for a
     * widened receiver replaced by the hook calls they make, and the bridges removed. Fails if a
     * bridge does anything but pass its arguments on.
     */
    public static ClassNode withoutBridges(ClassNode node) {
        ClassNode copy = copy(node);
        Map<String, MethodInsnNode> hooks = new LinkedHashMap<>();
        for (MethodNode method : List.copyOf(copy.methods)) {
            if (!method.name.startsWith("tessellate$redirect$")) {
                continue;
            }
            List<MethodInsnNode> calls = calls(method);
            assertEquals(1, calls.size(), key(method) + " calls");
            int expected = Type.getArgumentTypes(method.desc).length + 2
                + ((method.access & Opcodes.ACC_STATIC) == 0 ? 1 : 0)
                + (Type.getReturnType(method.desc).equals(Type.getReturnType(calls.get(0).desc))
                    ? 0 : 1);
            assertEquals(expected,
                Arrays.stream(method.instructions.toArray())
                    .filter(insn -> insn.getOpcode() >= 0).count(), key(method) + " instructions");
            hooks.put(key(method), calls.get(0));
            copy.methods.remove(method);
        }
        for (MethodNode method : copy.methods) {
            for (MethodInsnNode call : calls(method)) {
                MethodInsnNode hook = call.owner.equals(copy.name)
                    ? hooks.get(call.name + call.desc) : null;
                if (hook != null) {
                    method.instructions.set(call, hook.clone(Map.of()));
                }
            }
        }
        return copy;
    }

    public static MethodNode byKey(ClassNode node, String methodKey) {
        return node.methods.stream().filter(method -> key(method).equals(methodKey)).findFirst()
            .orElseThrow(() -> new AssertionError("no method " + methodKey + " in " + node.name));
    }

    /**
     * Verifies every method with ASM's {@link BasicVerifier}, then the whole class with
     * {@link CheckClassAdapter} and a type-checking verifier that resolves classes through
     * {@code loader} (which must see the stand-ins the class refers to).
     */
    public static void verify(ClassNode node, ClassLoader loader) {
        for (MethodNode method : node.methods) {
            try {
                new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
            } catch (AnalyzerException e) {
                fail(node.name + "." + key(method) + " does not verify: " + e.getMessage());
            }
        }
        StringWriter errors = new StringWriter();
        try (PrintWriter writer = new PrintWriter(errors)) {
            CheckClassAdapter.verify(new ClassReader(bytes(node)), loader, false, writer);
        }
        assertEquals("", errors.toString(), node.name + " does not verify");
    }

    /**
     * Subtype answers read from the class files on the test class path, Minecraft's included,
     * standing in for Mixin's {@code ClassInfo}, which cannot read Minecraft classes in a unit
     * test. A redirect that widens a receiver, such as Sable's neighbour-read patch, fails without
     * one. Loads no classes.
     */
    public static BiFunction<String, String, Boolean> classpathHierarchy() {
        return new ClassHierarchy(ClassHierarchy.resources(PatchTestKit.class.getClassLoader()))
            ::isSubtype;
    }

    /** Sets the hierarchy the redirect operations check against; returns the one it replaced. */
    public static BiFunction<String, String, Boolean> useHierarchy(
        BiFunction<String, String, Boolean> hierarchy) {
        BiFunction<String, String, Boolean> previous = RedirectCalls.hierarchy;
        RedirectCalls.hierarchy = hierarchy;
        return previous;
    }

    /** A loader that defines the given stand-ins, delegating everything else to the tests'. */
    public static StandInLoader loader(ClassNode... nodes) {
        StandInLoader loader = new StandInLoader(PatchTestKit.class.getClassLoader());
        for (ClassNode node : nodes) {
            loader.add(node);
        }
        return loader;
    }

    /** Defines stand-in classes on demand; one per test, thrown away after. */
    public static final class StandInLoader extends ClassLoader {
        private final Map<String, byte[]> classes = new ConcurrentHashMap<>();

        public StandInLoader(ClassLoader parent) {
            super(parent);
        }

        /** Adds a class; it is defined as written now, the first time it is loaded. */
        public StandInLoader add(ClassNode node) {
            this.classes.put(node.name.replace('/', '.'), bytes(node));
            return this;
        }

        public StandInLoader add(String binaryName, byte[] bytes) {
            this.classes.put(binaryName.replace('/', '.'), bytes.clone());
            return this;
        }

        public Class<?> load(String name) {
            try {
                return Class.forName(name.replace('/', '.'), true, this);
            } catch (ClassNotFoundException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = this.classes.get(name);
            if (bytes == null) {
                throw new ClassNotFoundException(name);
            }
            return this.defineClass(name, bytes, 0, bytes.length);
        }
    }

    /**
     * Calls the declared method named {@code name} that the arguments fit (null fits any
     * reference, a box its primitive), rethrowing what it throws.
     */
    public static Object invoke(Class<?> type, String name, Object receiver, Object... args)
        throws Throwable {
        List<Method> found = Arrays.stream(type.getDeclaredMethods())
            .filter(method -> method.getName().equals(name) && fits(method, args)).toList();
        assertEquals(1, found.size(), "methods named " + name + " fitting the arguments in "
            + type.getName());
        Method method = found.get(0);
        method.setAccessible(true);
        try {
            return method.invoke(receiver, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static boolean fits(Method method, Object[] args) {
        Class<?>[] parameters = method.getParameterTypes();
        if (parameters.length != args.length) {
            return false;
        }
        for (int i = 0; i < args.length; i++) {
            Class<?> parameter = parameters[i];
            if (args[i] == null ? parameter.isPrimitive()
                : !box(parameter).isInstance(args[i])) {
                return false;
            }
        }
        return true;
    }

    private static Class<?> box(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        return java.lang.invoke.MethodType.methodType(type).wrap().returnType();
    }

    public static Object construct(Class<?> type, Object... args) throws Throwable {
        assertEquals(1, type.getDeclaredConstructors().length, "constructors of " + type);
        var constructor = type.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        try {
            return constructor.newInstance(args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    /**
     * Child-first loader for isolation tests: classes {@code childFirst} accepts are defined again
     * from the parent's class files (so their static state is fresh), {@code extra} supplies
     * classes the parent lacks, and loading a class {@code forbidden} accepts is recorded and
     * fails with {@link ClassNotFoundException}.
     */
    public static final class IsolatedLoader extends ClassLoader {
        private final Predicate<String> childFirst;
        private final Predicate<String> forbidden;
        private final Map<String, byte[]> extra = new ConcurrentHashMap<>();
        private final List<String> forbiddenLoads = Collections.synchronizedList(new ArrayList<>());

        public IsolatedLoader(Predicate<String> childFirst, Predicate<String> forbidden) {
            super(PatchTestKit.class.getClassLoader());
            this.childFirst = childFirst;
            this.forbidden = forbidden;
        }

        /** Child-first for Tessellate's classes except this kit (so {@link Probe} is shared). */
        public static IsolatedLoader tessellate(Predicate<String> forbidden) {
            return new IsolatedLoader(name -> name.startsWith("org.texboobcat.tessellate.")
                && !name.startsWith(PatchTestKit.class.getName()), forbidden);
        }

        public IsolatedLoader add(ClassNode node) {
            this.extra.put(node.name.replace('/', '.'), bytes(node));
            return this;
        }

        /** Sets this loader's own copy of the hierarchy the redirect operations check against. */
        public IsolatedLoader withHierarchy(BiFunction<String, String, Boolean> hierarchy) {
            try {
                Field field = this.load(RedirectCalls.class.getName()).getDeclaredField("hierarchy");
                field.setAccessible(true);
                field.set(null, hierarchy);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
            return this;
        }

        /** Every forbidden class something tried to load, in order. */
        public List<String> forbiddenLoads() {
            return List.copyOf(this.forbiddenLoads);
        }

        public Class<?> load(String name) {
            try {
                return Class.forName(name, true, this);
            } catch (ClassNotFoundException e) {
                throw new AssertionError(e);
            }
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (this.getClassLoadingLock(name)) {
                Class<?> loaded = this.findLoadedClass(name);
                if (loaded == null) {
                    loaded = this.define(name);
                }
                if (loaded == null) {
                    return super.loadClass(name, resolve);
                }
                if (resolve) {
                    this.resolveClass(loaded);
                }
                return loaded;
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            if (this.forbidden.test(name)) {
                this.forbiddenLoads.add(name);
                throw new ClassNotFoundException("forbidden in this test: " + name);
            }
            byte[] bytes = this.extra.get(name);
            if (bytes == null && this.childFirst.test(name)) {
                bytes = this.parentBytes(name);
            }
            return bytes == null ? null : this.defineClass(name, bytes, 0, bytes.length);
        }

        private byte[] parentBytes(String name) {
            String resource = name.replace('.', '/') + ".class";
            try (InputStream in = this.getParent().getResourceAsStream(resource)) {
                return in == null ? null : in.readAllBytes();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Code to run in a fresh copy of Tessellate's classes. */
    @FunctionalInterface
    public interface InIsolation<T> {
        T run(IsolatedLoader loader) throws Throwable;
    }

    /**
     * Runs {@code body} in a fresh {@link IsolatedLoader#tessellate} copy, nothing forbidden, with
     * {@code -Dtessellate.patches.disable} set to {@code value} (cleared when null), and restores
     * the property after. The switch is read once per class load, so each value needs a fresh
     * copy; add stand-ins to the loader before loading anything that uses them.
     */
    public static <T> T withDisableSwitch(String value, InIsolation<T> body) throws Throwable {
        String previous = System.getProperty(PatchSwitches.DISABLE_PROPERTY);
        setOrClearProperty(PatchSwitches.DISABLE_PROPERTY, value);
        try {
            return body.run(IsolatedLoader.tessellate(name -> false));
        } finally {
            setOrClearProperty(PatchSwitches.DISABLE_PROPERTY, previous);
        }
    }

    public static void setOrClearProperty(String property, String value) {
        if (value == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, value);
        }
    }

    /** {@link PatchLedger#records()} of an isolated copy, as objects of that copy's classes. */
    public static List<?> isolatedRecords(IsolatedLoader loader) throws Throwable {
        return (List<?>) invokeStatic(loader.load(PatchLedger.class.getName()), "records");
    }

    /** Calls a static method of a class from another loader by name, unwrapping failures. */
    public static Object invokeStatic(Class<?> type, String name, Object... args)
        throws Throwable {
        return invoke(type, name, null, args);
    }

    /**
     * Where stand-in code reports that it ran. Shared by every loader the kit makes, so code
     * defined in a throwaway loader can report to the test.
     */
    public static final class Probe {
        private static final List<Hit> HITS = Collections.synchronizedList(new ArrayList<>());

        private Probe() {
        }

        public record Hit(String label, boolean holdsLock, Thread thread, List<Integer> values) {
        }

        public static void hit(String label, Object lock) {
            HITS.add(new Hit(label, Thread.holdsLock(Objects.requireNonNull(lock)),
                Thread.currentThread(), List.of()));
        }

        public static void hit(String label, Object lock, int x, int y, int z) {
            HITS.add(new Hit(label, Thread.holdsLock(Objects.requireNonNull(lock)),
                Thread.currentThread(), List.of(x, y, z)));
        }

        public static List<Hit> hits() {
            synchronized (HITS) {
                return List.copyOf(HITS);
            }
        }

        public static void reset() {
            HITS.clear();
        }
    }
}
