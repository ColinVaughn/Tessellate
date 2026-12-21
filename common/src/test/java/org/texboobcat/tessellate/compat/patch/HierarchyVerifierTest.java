package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The type-checking verifier the compat audit runs over every patched class. ASM's
 * {@link BasicVerifier} treats every reference as one type, so a hook taking the wrong type would
 * pass it and fail only when the JVM loads the class.
 */
class HierarchyVerifierTest {

    private static final String OWNER = "testmod/Checked";
    private static final ClassLoader CLASSPATH = HierarchyVerifierTest.class.getClassLoader();

    @Test
    void aMistypedReceiverPassesBasicVerifierButFailsTypeChecking() {
        // static int read(String s) { return s.intValue(); }: an Integer method on a String.
        ClassNode node = owner(method("read", "(Ljava/lang/String;)I", code -> {
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I",
                false);
            code.visitInsn(Opcodes.IRETURN);
        }));

        assertDoesNotThrow(() -> new Analyzer<>(new BasicVerifier()).analyze(OWNER,
            node.methods.get(0)), "the old audit check accepts it");
        AnalyzerException rejected = assertThrows(AnalyzerException.class,
            () -> analyze(node, hierarchy()));
        assertTrue(rejected.getMessage().contains("java/lang/Integer"), rejected.getMessage());
        assertThrows(VerifyError.class, () -> load(node));
    }

    @Test
    void argumentsAreCheckedAsTheJvmChecksThem() throws Exception {
        // static void append(StringBuilder sb, String s) { sb.append((StringBuffer) s); }, minus
        // the cast: a class parameter takes only that class and its subclasses.
        ClassNode wrongClass = owner(append("java/lang/StringBuffer"));
        // The JVM lets any class through to an interface parameter and checks at the call.
        ClassNode anInterface = owner(append("java/lang/CharSequence"));
        ClassNode unrelatedInterface = owner(append("java/lang/Runnable"));

        assertThrows(AnalyzerException.class, () -> analyze(wrongClass, hierarchy()));
        assertThrows(VerifyError.class, () -> load(wrongClass));
        analyze(anInterface, hierarchy());
        load(anInterface);
        analyze(unrelatedInterface, hierarchy());
        load(unrelatedInterface);
    }

    @Test
    void subtypesAndInterfacesAreAccepted() throws AnalyzerException {
        // static int size(ArrayList list) { return ((AbstractList) list).size() + list.size(); }
        ClassNode node = owner(method("size", "(Ljava/util/ArrayList;)I", code -> {
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/AbstractCollection", "size",
                "()I", false);
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I", true);
            code.visitInsn(Opcodes.IADD);
            code.visitInsn(Opcodes.IRETURN);
        }));

        analyze(node, hierarchy());
    }

    @Test
    void branchesMergeToTheCommonSuperclass() throws AnalyzerException {
        // static int pick(boolean b) { AbstractList l = b ? new ArrayList() : new LinkedList();
        //     return l.size() + l.hashCode(); } as AbstractList, then as List.
        ClassNode accepted = owner(pick("java/util/AbstractList"));
        ClassNode rejected = owner(pick("java/util/ArrayList"));

        analyze(accepted, hierarchy());
        assertThrows(AnalyzerException.class, () -> analyze(rejected, hierarchy()),
            "ArrayList | LinkedList is an AbstractList, not an ArrayList");
    }

    @Test
    void unknownTypesAreAssumedCompatibleAndRecorded() throws AnalyzerException {
        // A dependency of the audited mod that is on neither the jar nor the class path.
        ClassNode node = owner(method("read", "(Ltestmod/Missing;)I", code -> {
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Integer", "intValue", "()I",
                false);
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "testmod/AlsoMissing", "size", "()I",
                false);
            code.visitInsn(Opcodes.IADD);
            code.visitInsn(Opcodes.IRETURN);
        }));
        ClassHierarchy hierarchy = hierarchy();

        analyze(node, hierarchy);

        assertEquals(Set.of("testmod/AlsoMissing", "testmod/Missing"), hierarchy.unknown());
    }

    @Test
    void theClassUnderCheckComesFromTheJar() throws AnalyzerException {
        // The audited class extends another class of the mod's own, so both come from the jar.
        ClassNode base = node("testmod/Base", "java/util/ArrayList");
        ClassNode node = owner(method("size", "(L" + OWNER + ";)I", code -> {
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "size", "()I", true);
            code.visitInsn(Opcodes.IRETURN);
        }));
        node.superName = base.name;
        ClassHierarchy hierarchy = new ClassHierarchy(ClassHierarchy.classes(
            Map.of(OWNER, PatchTestKit.bytes(node), base.name, PatchTestKit.bytes(base)),
            ClassHierarchy.resources(CLASSPATH)));

        analyze(node, hierarchy);

        assertEquals(Boolean.TRUE, hierarchy.isSubtype(OWNER, "java/util/Collection"));
        assertEquals(Boolean.FALSE, hierarchy.isSubtype(OWNER, "java/util/Map"));
        assertEquals(Set.of(), hierarchy.unknown());
    }

    @Test
    void aSubtypeAnswerIsUnknownOnlyWhenTheHierarchyIsIncomplete() {
        ClassNode partial = node("testmod/Partial", "testmod/Missing");
        ClassHierarchy hierarchy = new ClassHierarchy(ClassHierarchy.classes(
            Map.of(partial.name, PatchTestKit.bytes(partial)),
            ClassHierarchy.resources(CLASSPATH)));

        assertEquals(Boolean.TRUE, hierarchy.isSubtype("java/util/ArrayList", "java/util/List"));
        assertEquals(Boolean.FALSE, hierarchy.isSubtype("java/util/List", "java/util/ArrayList"));
        assertEquals(Boolean.TRUE, hierarchy.isSubtype("testmod/Partial", "java/lang/Object"));
        assertNull(hierarchy.isSubtype("testmod/Partial", "java/util/List"));
        assertNull(hierarchy.isSubtype("testmod/Missing", "java/util/List"));
    }

    @Test
    void framesAreComputedFromTheHierarchyWithoutLoadingClasses() {
        ClassHierarchy hierarchy = hierarchy();

        assertEquals("java/util/AbstractList",
            hierarchy.commonSuperClass("java/util/ArrayList", "java/util/LinkedList"));
        assertEquals("java/util/List",
            hierarchy.commonSuperClass("java/util/List", "java/util/ArrayList"));
        assertEquals("java/lang/Object",
            hierarchy.commonSuperClass("java/util/List", "java/util/Map"));
        assertEquals("java/lang/Object",
            hierarchy.commonSuperClass("testmod/Missing", "java/util/ArrayList"));
        // A COMPUTE_FRAMES writer, as Mixin uses in game, gets its merges from the hierarchy.
        ClassWriter writer = hierarchy.classWriter(ClassWriter.COMPUTE_FRAMES);
        owner(pick("java/util/AbstractList")).accept(writer);
        assertTrue(writer.toByteArray().length > 0);
    }

    @Test
    void anIntermediaryHierarchyIsReadFromNamedClasses() {
        // As for a Fabric release: the jar says class_2, the class path has ArrayList.
        TinyMapping mapping = new TinyMapping(Map.of(
            "net/minecraft/class_1", "java/util/AbstractList",
            "net/minecraft/class_2", "java/util/ArrayList"));
        ClassHierarchy hierarchy = new ClassHierarchy(
            mapping.runtimeNames(ClassHierarchy.resources(CLASSPATH)));

        assertEquals(Boolean.TRUE, hierarchy.isSubtype("net/minecraft/class_2",
            "net/minecraft/class_1"));
        assertEquals(Boolean.FALSE, hierarchy.isSubtype("net/minecraft/class_1",
            "net/minecraft/class_2"));
        assertEquals(Boolean.TRUE, hierarchy.isSubtype("net/minecraft/class_2",
            "java/util/List"));
        // A named class is not in the runtime namespace: a jar naming it could not link.
        assertNull(hierarchy.isSubtype("java/util/ArrayList", "java/util/List"));
        assertEquals(Set.of("java/util/ArrayList"), hierarchy.unknown());
    }

    @Test
    void aTinyFileGivesTheIntermediaryToNamedClassNames() {
        TinyMapping mapping = TinyMapping.parse(List.of(
            "tiny\t2\t0\tofficial\tintermediary\tnamed",
            "c\taqu\tnet/minecraft/class_3218\tnet/minecraft/server/level/ServerLevel",
            "\tm\t()V\ta\tmethod_1\ttick",
            "c\tdhi\tnet/minecraft/class_1937\tnet/minecraft/world/level/Level"));

        assertEquals(Map.of(
            "net/minecraft/class_3218", "net/minecraft/server/level/ServerLevel",
            "net/minecraft/class_1937", "net/minecraft/world/level/Level"), mapping.toNamed());
        assertThrows(IllegalArgumentException.class,
            () -> TinyMapping.parse(List.of("tiny\t2\t0\tofficial\tnamed")));
    }

    @Test
    void theVerifierNeverLoadsAClass() {
        // Its answers come from class files; loading would run static initializers of mod code.
        HierarchyVerifier verifier = new HierarchyVerifier(hierarchy(), owner());
        assertThrows(UnsupportedOperationException.class,
            () -> verifier.getClass(Type.getObjectType("java/util/List")));
    }

    private static ClassHierarchy hierarchy() {
        return new ClassHierarchy(ClassHierarchy.resources(CLASSPATH));
    }

    private static void analyze(ClassNode node, ClassHierarchy hierarchy)
        throws AnalyzerException {
        for (MethodNode method : node.methods) {
            new Analyzer<>(new HierarchyVerifier(hierarchy, node)).analyze(node.name, method);
        }
    }

    // static void append(StringBuilder sb, String s): sb.append(s) through append(parameter).
    private static MethodNode append(String parameter) {
        return method("append", "(Ljava/lang/StringBuilder;Ljava/lang/String;)V", code -> {
            code.visitVarInsn(Opcodes.ALOAD, 0);
            code.visitVarInsn(Opcodes.ALOAD, 1);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/StringBuilder", "append",
                "(L" + parameter + ";)Ljava/lang/StringBuilder;", false);
            code.visitInsn(Opcodes.POP);
            code.visitInsn(Opcodes.RETURN);
        });
    }

    // static int pick(boolean b): b ? new ArrayList() : new LinkedList(), used as `as`.
    private static MethodNode pick(String as) {
        return method("pick", "(Z)I", code -> {
            Label other = new Label();
            Label join = new Label();
            code.visitVarInsn(Opcodes.ILOAD, 0);
            code.visitJumpInsn(Opcodes.IFEQ, other);
            code.visitTypeInsn(Opcodes.NEW, "java/util/ArrayList");
            code.visitInsn(Opcodes.DUP);
            code.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V",
                false);
            code.visitJumpInsn(Opcodes.GOTO, join);
            code.visitLabel(other);
            code.visitTypeInsn(Opcodes.NEW, "java/util/LinkedList");
            code.visitInsn(Opcodes.DUP);
            code.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/LinkedList", "<init>", "()V",
                false);
            code.visitLabel(join);
            code.visitVarInsn(Opcodes.ASTORE, 1);
            code.visitVarInsn(Opcodes.ALOAD, 1);
            code.visitMethodInsn(Opcodes.INVOKEVIRTUAL, as, "size", "()I", false);
            code.visitVarInsn(Opcodes.ALOAD, 1);
            code.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/List", "hashCode", "()I",
                true);
            code.visitInsn(Opcodes.IADD);
            code.visitInsn(Opcodes.IRETURN);
        });
    }

    private static MethodNode method(String name, String desc, Consumer<MethodNode> body) {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, desc,
            null, null);
        body.accept(method);
        method.maxStack = 4;
        method.maxLocals = 2;
        return method;
    }

    private static ClassNode owner(MethodNode... methods) {
        ClassNode node = node(OWNER, "java/lang/Object");
        node.methods.addAll(List.of(methods));
        return node;
    }

    private static ClassNode node(String name, String superName) {
        ClassNode node = new ClassNode();
        node.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName,
            null);
        return node;
    }

    private static void load(ClassNode node) throws ClassNotFoundException {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        byte[] bytes = writer.toByteArray();
        String name = node.name.replace('/', '.');
        ClassLoader loader = new ClassLoader(CLASSPATH) {
            @Override
            protected Class<?> findClass(String binaryName) throws ClassNotFoundException {
                if (!binaryName.equals(name)) {
                    throw new ClassNotFoundException(binaryName);
                }
                return this.defineClass(binaryName, bytes, 0, bytes.length);
            }
        };
        Class.forName(name, true, loader);
    }
}
