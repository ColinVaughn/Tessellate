package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import org.texboobcat.tessellate.compat.sable.SablePatches;

import java.util.List;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClassPatchTest {

    private static final String LEVEL = "net/minecraft/world/level/Level";
    private static final String LEVEL_CHUNK = "net/minecraft/world/level/chunk/LevelChunk";
    private static final String TABLE = "org.texboobcat.tessellate.compat.sable.SableSymbols";
    private static final String BLOCK_CHANGE = "(Lnet/minecraft/core/SectionPos;"
        + "Lnet/minecraft/world/level/chunk/LevelChunkSection;III"
        + "Lnet/minecraft/world/level/block/state/BlockState;"
        + "Lnet/minecraft/world/level/block/state/BlockState;)V";

    @Test
    void sableAcceleratorPatchesRedirectTheLoadAndLockTheCache() throws AnalyzerException {
        ClassNode node = accelerator(true);

        for (ClassPatch patch : patchesFor(SablePatches.LEVEL_ACCELERATOR)) {
            PatchRecord record = patch.apply(node);
            assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        }

        MethodNode getChunk = method(node, "getChunk");
        MethodInsnNode call = calls(getChunk).get(0);
        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals("org/texboobcat/tessellate/compat/sable/SableHooks", call.owner);
        assertEquals("(L" + LEVEL + ";II)L" + LEVEL_CHUNK + ";", call.desc);
        assertTrue((getChunk.access & Opcodes.ACC_SYNCHRONIZED) != 0);
        assertTrue((method(node, "clearCache").access & Opcodes.ACC_SYNCHRONIZED) != 0);
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    @Test
    void aPatchThatDoesNotFitChangesNothing() {
        ClassNode node = accelerator(false);
        ClassPatch cache = patchesFor(SablePatches.LEVEL_ACCELERATOR).stream()
            .filter(patch -> patch.id().endsWith("synchronized-cache")).findFirst().orElseThrow();

        PatchRecord record = cache.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("clearCache"), record.detail());
        // getChunk(II) matched on its own, but a failed patch applies nothing.
        assertEquals(0, method(node, "getChunk").access & Opcodes.ACC_SYNCHRONIZED);
    }

    @Test
    void redirectRejectsAHookWithTheWrongShape() {
        ClassNode node = accelerator(true);
        ClassPatch wrong = ClassPatch.builder("test.wrong.hook")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(Sym.of(TABLE, "levelGetChunk")),
                Sym.of(TABLE, "hookGetBlockState"), Expect.atLeast(1)))
            .build();

        PatchRecord record = wrong.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("hook takes 2 argument(s), the call needs 3"),
            record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(method(node, "getChunk")).get(0).getOpcode());
    }

    @Test
    void expectedCountsAreEnforced() {
        ClassNode node = accelerator(true);
        ClassPatch twice = ClassPatch.builder("test.count.redirect")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.redirectCalls(MethodQuery.named("getChunk"),
                List.of(Sym.of(TABLE, "levelGetChunk")), Sym.of(TABLE, "hookGetChunk"),
                Expect.exactly(2)))
            .build();

        PatchRecord record = twice.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("expected exactly 2 call(s), found 1"),
            record.detail());
    }

    @Test
    void queriesMatchArgumentShapes() {
        ClassNode node = accelerator(true);
        PatchContext context = new PatchContext("test.Accelerator");
        assertEquals(1, MethodQuery.named("getChunk").args(Type.INT_TYPE, Type.INT_TYPE)
            .select(node, context).size());
        assertEquals(0, MethodQuery.named("getChunk").args(Type.INT_TYPE).select(node, context)
            .size());
        assertEquals(1, MethodQuery.named("clearCache").args().select(node, context).size());
    }

    @Test
    void sableBlockChangesAreRedirectedToTheBatchingHook() throws AnalyzerException {
        ClassNode node = commonEvents(BLOCK_CHANGE);
        ClassPatch batch = patchesFor(SablePatches.COMMON_EVENTS).get(0);

        PatchRecord record = batch.apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        MethodInsnNode call = calls(method(node, "handleBlockChange")).get(0);
        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals("org/texboobcat/tessellate/compat/sable/SableHooks", call.owner);
        assertEquals("physicsBlockChange", call.name);
        assertEquals("(Ljava/lang/Object;" + BLOCK_CHANGE.substring(1), call.desc);
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    @Test
    void aModCallWithADifferentSignatureIsLeftAlone() {
        // As if a Sable update dropped a parameter.
        String changed = BLOCK_CHANGE.replace("III", "II");
        ClassNode node = commonEvents(changed);
        ClassPatch batch = patchesFor(SablePatches.COMMON_EVENTS).get(0);

        PatchRecord record = batch.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("expected exactly 1 call(s), found 0"),
            record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL,
            calls(method(node, "handleBlockChange")).get(0).getOpcode());
    }

    @Test
    void overridingSelectsTheOverrideAndNotItsOverloads() {
        ClassNode node = emptyClass("test/Accelerator", "java/lang/Object");
        String pos = "Lnet/minecraft/core/BlockPos;";
        String state = "Lnet/minecraft/world/level/block/state/BlockState;";
        node.methods.add(stub("getBlockState", "(" + pos + ")" + state));
        node.methods.add(stub("getBlockState", "(L" + LEVEL_CHUNK + ";" + pos + ")" + state));

        List<MethodNode> selected = MethodQuery.overriding(Sym.of(TABLE, "levelGetBlockState"))
            .select(node, new PatchContext("test.Accelerator"));

        assertEquals(1, selected.size());
        assertEquals("(" + pos + ")" + state, selected.get(0).desc);
    }

    @Test
    void superCallsAreNotRedirected() {
        // A hook making the call again would dispatch straight back into the override.
        ClassNode node = emptyClass("test/MyLevel", LEVEL);
        MethodNode getChunk = new MethodNode(Opcodes.ACC_PUBLIC, "getChunk",
            "(II)L" + LEVEL_CHUNK + ";", null, null);
        getChunk.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        getChunk.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        getChunk.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        getChunk.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, LEVEL, "getChunk",
            "(II)L" + LEVEL_CHUNK + ";", false));
        getChunk.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(getChunk);

        PatchRecord record = redirectGetChunk(MethodQuery.any(), Expect.atLeast(1)).apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertEquals(Opcodes.INVOKESPECIAL, calls(getChunk).get(0).getOpcode());
    }

    @Test
    void synchronizeRefusesConstructorsAndInterfaces() {
        ClassNode node = accelerator(true);
        node.methods.add(stub("<init>", "()V"));
        ClassPatch all = synchronizeAll();

        assertEquals(PatchRecord.Status.FAILED, all.apply(node).status());
        assertEquals(0, method(node, "<init>").access & Opcodes.ACC_SYNCHRONIZED);
        assertEquals(0, method(node, "getChunk").access & Opcodes.ACC_SYNCHRONIZED);

        ClassNode itf = emptyClass("test/Solid", "java/lang/Object");
        itf.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT;
        itf.methods.add(stub("isSolid", "()V"));
        assertEquals(PatchRecord.Status.FAILED, all.apply(itf).status());
        assertEquals(0, method(itf, "isSolid").access & Opcodes.ACC_SYNCHRONIZED);
    }

    @Test
    void twoOperationsOnOneCallFailTheWholePatch() throws AnalyzerException {
        ClassNode node = accelerator(true);
        ClassPatch twice = ClassPatch.builder("test.twice.redirect")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(redirectOp(MethodQuery.any(), Expect.exactly(1)))
            .op(redirectOp(MethodQuery.named("getChunk"), Expect.exactly(1)))
            .build();

        PatchRecord record = twice.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("already"), record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(method(node, "getChunk")).get(0).getOpcode());
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    @Test
    void anOptionalRedirectToleratesAMissingMethod() {
        PatchRecord record = redirectGetChunk(MethodQuery.named("removedInThisVersion"),
            Expect.optional()).apply(accelerator(true));

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
    }

    @Test
    void anEditThatThrowsIsReportedAndDoesNotEscape() {
        ClassNode node = accelerator(true);
        ClassPatch broken = ClassPatch.builder("test.broken.edit")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.custom("throws", (target, context) -> context.stage(() -> {
                throw new IllegalStateException("edit failed");
            })))
            .build();

        PatchRecord record = broken.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("edit failed"), record.detail());
    }

    @Test
    void anEditThatThrowsUndoesTheEditsBeforeIt() throws AnalyzerException {
        ClassNode node = accelerator(true);
        int methods = node.methods.size();
        ClassPatch broken = ClassPatch.builder("test.broken.later-edit")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.synchronize(MethodQuery.named("getChunk"), Expect.exactly(1)))
            .op(redirectOp(MethodQuery.any(), Expect.exactly(1)))
            .op(PatchOp.custom("throws", (target, context) -> context.stage(() -> {
                throw new IllegalStateException("edit failed");
            })))
            .build();

        PatchRecord record = broken.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertEquals(0, method(node, "getChunk").access & Opcodes.ACC_SYNCHRONIZED,
            "the synchronize staged before the failing edit was undone");
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(method(node, "getChunk")).get(0).getOpcode(),
            "the redirect staged before the failing edit was undone");
        assertEquals(methods, node.methods.size());
        for (MethodNode method : node.methods) {
            new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
        }
    }

    @Test
    void anErrorFromAPatchIsReportedAndDoesNotEscape() {
        ClassPatch whileStaging = ClassPatch.builder("test.broken.staging-error")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.custom("throws", (target, context) -> {
                throw new NoClassDefFoundError("demo/Missing");
            }))
            .build();
        ClassPatch whileEditing = ClassPatch.builder("test.broken.edit-error")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.synchronize(MethodQuery.named("getChunk"), Expect.exactly(1)))
            .op(PatchOp.custom("throws", (target, context) -> context.stage(() -> {
                throw new NoClassDefFoundError("demo/Missing");
            })))
            .build();

        ClassNode node = accelerator(true);
        PatchRecord staging = whileStaging.apply(node);
        PatchRecord editing = whileEditing.apply(node);

        assertEquals(PatchRecord.Status.FAILED, staging.status());
        assertTrue(staging.detail().contains("demo/Missing"), staging.detail());
        assertEquals(PatchRecord.Status.FAILED, editing.status());
        assertTrue(editing.detail().contains("demo/Missing"), editing.detail());
        assertEquals(0, method(node, "getChunk").access & Opcodes.ACC_SYNCHRONIZED);
    }

    @Test
    void synchronizeRefusesAMixOfStaticAndInstanceMethods() {
        // A static synchronized method locks the class, an instance one the object: together they
        // would not exclude each other.
        ClassNode node = accelerator(true);
        method(node, "clearCache").access |= Opcodes.ACC_STATIC;
        ClassPatch cache = ClassPatch.builder("test.synchronize.cache")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.synchronize(MethodQuery.named("getChunk"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("clearCache"), Expect.exactly(1)))
            .build();

        PatchRecord record = cache.apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("static and instance"), record.detail());
        assertEquals(0, method(node, "getChunk").access & Opcodes.ACC_SYNCHRONIZED);

        ClassNode mixed = accelerator(true);
        method(mixed, "clearCache").access |= Opcodes.ACC_STATIC;
        PatchRecord oneOp = synchronizeAll().apply(mixed);
        assertEquals(PatchRecord.Status.FAILED, oneOp.status());
        assertTrue(oneOp.detail().contains("static and instance"), oneOp.detail());
    }

    @Test
    void aMethodReferenceToARedirectedCallFailsThePatch() {
        // The call would happen inside the class the JDK generates, out of the redirect's reach.
        ClassNode node = accelerator(true);
        MethodNode getter = new MethodNode(Opcodes.ACC_PUBLIC, "chunkGetter",
            "()Ljava/util/function/BiFunction;", null, null);
        getter.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        getter.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "level",
            "L" + LEVEL + ";"));
        getter.instructions.add(new InvokeDynamicInsnNode("apply",
            "(L" + LEVEL + ";)Ljava/util/function/BiFunction;", METAFACTORY,
            Type.getType("(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"),
            new Handle(Opcodes.H_INVOKEVIRTUAL, LEVEL, "getChunk", "(II)L" + LEVEL_CHUNK + ";",
                false),
            Type.getType("(Ljava/lang/Integer;Ljava/lang/Integer;)L" + LEVEL_CHUNK + ";")));
        getter.instructions.add(new InsnNode(Opcodes.ARETURN));
        node.methods.add(getter);

        PatchRecord record = redirectGetChunk(MethodQuery.any(), Expect.atLeast(1)).apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("method reference"), record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(method(node, "getChunk")).get(0).getOpcode());
    }

    @Test
    void aCallInALambdaBodyTheQuerySkipsFailsThePatch() {
        ClassNode node = accelerator(true);
        node.methods.add(levelGetChunkCaller(node.name, "lambda$prefetch$0",
            Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC));

        PatchRecord record = redirectGetChunk(MethodQuery.any(), Expect.atLeast(1)).apply(node);

        assertEquals(PatchRecord.Status.FAILED, record.status());
        assertTrue(record.detail().contains("lambda$prefetch$0"), record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(method(node, "getChunk")).get(0).getOpcode());

        PatchRecord included = redirectGetChunk(MethodQuery.any().includingSynthetic(),
            Expect.atLeast(1)).apply(node);
        assertEquals(PatchRecord.Status.APPLIED, included.status(), included.detail());
        assertEquals(Opcodes.INVOKESTATIC,
            calls(method(node, "lambda$prefetch$0")).get(0).getOpcode());
    }

    @Test
    void aLambdaAnotherModsMixinMergedInIsLeftAlone() {
        ClassNode node = accelerator(true);
        MethodNode merged = levelGetChunkCaller(node.name, "lambda$handler$zza000$0",
            Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC);
        merged.visibleAnnotations = new java.util.ArrayList<>(List.of(new AnnotationNode(
            "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;")));
        node.methods.add(merged);

        PatchRecord record = redirectGetChunk(MethodQuery.any(), Expect.atLeast(1)).apply(node);

        assertEquals(PatchRecord.Status.APPLIED, record.status(), record.detail());
        assertEquals(Opcodes.INVOKEVIRTUAL, calls(merged).get(0).getOpcode());
    }

    private static final Handle METAFACTORY = new Handle(Opcodes.H_INVOKESTATIC,
        "java/lang/invoke/LambdaMetafactory", "metafactory",
        "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;", false);

    // An instance method (int, int) -> LevelChunk returning this.level.getChunk(x, z).
    private static MethodNode levelGetChunkCaller(String owner, String name, int access) {
        MethodNode method = new MethodNode(access, name, "(II)L" + LEVEL_CHUNK + ";", null, null);
        method.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        method.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, owner, "level",
            "L" + LEVEL + ";"));
        method.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        method.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        method.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LEVEL, "getChunk",
            "(II)L" + LEVEL_CHUNK + ";", false));
        method.instructions.add(new InsnNode(Opcodes.ARETURN));
        method.maxStack = 3;
        method.maxLocals = 3;
        return method;
    }

    @Test
    void expectRejectsImpossibleBounds() {
        assertThrows(IllegalArgumentException.class, () -> Expect.between(3, 1));
        assertThrows(IllegalArgumentException.class, () -> Expect.exactly(-1));
        assertEquals("0..2", Expect.between(0, 2).toString());
    }

    @Test
    void aHookWhoseReceiverIsNotASupertypeIsRejected() {
        BiFunction<String, String, Boolean> previous = RedirectCalls.hierarchy;
        try {
            ClassPatch wrong = ClassPatch.builder("test.wrong.receiver")
                .mod("test", "*")
                .target("test.Accelerator")
                .op(PatchOp.redirectCalls(MethodQuery.any(),
                    List.of(Sym.of(TABLE, "levelGetChunk")), Sym.of(TABLE, "hookGetChunk"),
                    Expect.atLeast(1)))
                .build();
            RedirectCalls.hierarchy = (sub, sup) -> false;
            assertEquals(PatchRecord.Status.APPLIED, wrong.apply(accelerator(true)).status(),
                "the receiver equals the owner, so no hierarchy lookup is needed");

            assertEquals("hook argument 0 is net.minecraft.core.BlockPos, the call passes "
                    + "net.minecraft.world.level.Level",
                RedirectCalls.mismatch(Sym.of(TABLE, "levelGetChunk").resolve(),
                    blockPosReceiverHook()));
            // An unknown hierarchy counts as a mismatch: in game the verifier is the JVM loading
            // the class, so a wrong guess would crash with a VerifyError instead of failing the
            // patch.
            RedirectCalls.hierarchy = (sub, sup) -> null;
            assertEquals("hook argument 0 is net.minecraft.core.BlockPos, the call passes "
                    + "net.minecraft.world.level.Level, and the class hierarchy could not be read "
                    + "to show that it is a supertype",
                RedirectCalls.mismatch(Sym.of(TABLE, "levelGetChunk").resolve(),
                    blockPosReceiverHook()));
            assertEquals(PatchRecord.Status.APPLIED, wrong.apply(accelerator(true)).status(),
                "a receiver of the owner's own type still needs no hierarchy");
        } finally {
            RedirectCalls.hierarchy = previous;
        }
    }

    private static MemberRef blockPosReceiverHook() {
        return new MemberRef(Opcodes.INVOKESTATIC, "test/Hooks", "getChunk",
            "(Lnet/minecraft/core/BlockPos;II)L" + LEVEL_CHUNK + ";", false);
    }

    private static PatchOp redirectOp(MethodQuery in, Expect expect) {
        return PatchOp.redirectCalls(in, List.of(Sym.of(TABLE, "levelGetChunk")),
            Sym.of(TABLE, "hookGetChunk"), expect);
    }

    private static ClassPatch redirectGetChunk(MethodQuery in, Expect expect) {
        return ClassPatch.builder("test.redirect.get-chunk")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(redirectOp(in, expect))
            .build();
    }

    private static ClassPatch synchronizeAll() {
        return ClassPatch.builder("test.synchronize.all")
            .mod("test", "*")
            .target("test.Accelerator")
            .op(PatchOp.synchronize(MethodQuery.any(), Expect.atLeast(1)))
            .build();
    }

    private static ClassNode emptyClass(String name, String superName) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V21;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = name;
        node.superName = superName;
        return node;
    }

    private static MethodNode stub(String name, String desc) {
        MethodNode method = new MethodNode(Opcodes.ACC_PUBLIC, name, desc, null, null);
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        return method;
    }

    @Test
    void patchIdsMustBeQualified() {
        assertFalse(isValidId("noperiods"));
        assertFalse(isValidId("Upper.case"));
        assertTrue(isValidId("sable.level-accelerator.worker-chunk-reads"));
        // Fabric mod ids may contain hyphens.
        assertTrue(isValidId("create-fabric.contraption.lock"));
    }

    private static boolean isValidId(String id) {
        try {
            ClassPatch.builder(id);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static List<ClassPatch> patchesFor(String target) {
        return PatchRegistry.all().stream().filter(patch -> patch.target().equals(target))
            .toList();
    }

    // Stand-in for Sable's LevelAccelerator with the members the patches look for.
    static ClassNode accelerator(boolean withClearCache) {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V21;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = "test/Accelerator";
        node.superName = "java/lang/Object";

        MethodNode getChunk = new MethodNode(Opcodes.ACC_PUBLIC, "getChunk",
            "(II)L" + LEVEL_CHUNK + ";", null, null);
        getChunk.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0));
        getChunk.instructions.add(new FieldInsnNode(Opcodes.GETFIELD, node.name, "level",
            "L" + LEVEL + ";"));
        getChunk.instructions.add(new VarInsnNode(Opcodes.ILOAD, 1));
        getChunk.instructions.add(new VarInsnNode(Opcodes.ILOAD, 2));
        getChunk.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LEVEL, "getChunk",
            "(II)L" + LEVEL_CHUNK + ";", false));
        getChunk.instructions.add(new InsnNode(Opcodes.ARETURN));
        getChunk.maxStack = 3;
        getChunk.maxLocals = 3;
        node.methods.add(getChunk);

        if (withClearCache) {
            MethodNode clearCache = new MethodNode(Opcodes.ACC_PUBLIC, "clearCache", "()V", null,
                null);
            clearCache.instructions.add(new InsnNode(Opcodes.RETURN));
            clearCache.maxLocals = 1;
            node.methods.add(clearCache);
        }
        return node;
    }

    // Stand-in for SableCommonEvents: handleBlockChange forwards its arguments to the physics
    // system's method with the given descriptor.
    private static ClassNode commonEvents(String physicsDesc) {
        String system = SablePatches.PHYSICS_SYSTEM.replace('.', '/');
        ClassNode node = new ClassNode();
        node.version = Opcodes.V21;
        node.access = Opcodes.ACC_PUBLIC;
        node.name = "test/CommonEvents";
        node.superName = "java/lang/Object";

        String desc = "(L" + system + ";" + physicsDesc.substring(1);
        MethodNode handle = new MethodNode(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
            "handleBlockChange", desc, null, null);
        int slot = 0;
        for (Type argument : Type.getArgumentTypes(desc)) {
            handle.instructions.add(new VarInsnNode(argument.getOpcode(Opcodes.ILOAD), slot));
            slot += argument.getSize();
        }
        handle.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, system,
            "handleBlockChange", physicsDesc, false));
        handle.instructions.add(new InsnNode(Opcodes.RETURN));
        handle.maxStack = slot;
        handle.maxLocals = slot;
        node.methods.add(handle);
        return node;
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(method -> method.name.equals(name)).findFirst()
            .orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        return java.util.stream.StreamSupport.stream(method.instructions.spliterator(), false)
            .filter(MethodInsnNode.class::isInstance)
            .map(MethodInsnNode.class::cast)
            .toList();
    }
}
