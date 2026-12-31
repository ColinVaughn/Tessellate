package org.texboobcat.tessellate.compat.create;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.util.CheckClassAdapter;
import org.texboobcat.tessellate.compat.patch.LateWraps;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.invoke.CallSite;
import java.lang.invoke.LambdaMetafactory;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reproduces the {@link VerifyError} in {@code KineticNetwork.calculateCapacity} (and
 * {@code calculateStress}) when another mod's Mixin {@code @Redirect} replaces
 * {@code Level.getBlockEntity(BlockPos)} with an instance method on {@code KineticNetwork},
 * Tessellate patches {@code KineticNetwork}, and a third mod's MixinExtras {@code @WrapOperation}
 * (plus {@code @ModifyExpressionValue}) wraps that same redirected call afterwards.
 */
class KineticNetworkPatchTest {

    private static final String NETWORK = CreatePatches.KINETIC_NETWORK.replace('.', '/');
    private static final String KBE = CreatePatches.KINETIC_BLOCK_ENTITY.replace('.', '/');
    private static final String LEVEL = "net/minecraft/world/level/Level";
    private static final String BLOCK_POS = "net/minecraft/core/BlockPos";
    private static final String BLOCK_ENTITY = "net/minecraft/world/level/block/entity/BlockEntity";
    private static final String GET_BE_DESC = "(L" + BLOCK_POS + ";)L" + BLOCK_ENTITY + ";";
    private static final String REDIRECT_DESC = "(L" + LEVEL + ";L" + BLOCK_POS + ";)L"
        + BLOCK_ENTITY + ";";
    private static final String OPERATION = Type.getInternalName(TestOperation.class);
    private static final String LOCAL_REF = Type.getInternalName(TestLocalRef.class);
    private static final String RECORDER = Type.getInternalName(Recorder.class);

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @BeforeEach
    void resetRecorder() {
        Recorder.EVENTS.clear();
    }

    @ParameterizedTest
    @ValueSource(ints = {Opcodes.INVOKEVIRTUAL, Opcodes.INVOKESPECIAL})
    void redirectedLookupWrappedByMixinExtrasVerifiesAndRuns(int redirectOpcode) throws Throwable {
        ClassNode network = kineticNetwork();
        Map<String, MethodInsnNode> redirectedCalls = applySimulatedRedirect(network,
            redirectOpcode);
        LateWraps lateWraps = LateWraps.pick(network);

        PatchRecord record = PatchTestKit.patch("create.kinetic-network.shared-members")
            .apply(network);

        PatchTestKit.assertApplied(record);
        assertNull(lateWraps.problem());
        for (MethodInsnNode call : redirectedCalls.values()) {
            assertEquals(redirectOpcode, call.getOpcode(),
                "redirected call must stay non-static so MixinExtras keeps shouldPassThis=true");
            assertEquals(NETWORK, call.owner);
            assertEquals(REDIRECT_DESC, call.desc);
        }

        // Apply late MixinExtras @WrapOperation (with @Local LocalRef) + @ModifyExpressionValue
        // on the exact MethodInsnNode references picked before Tessellate's patch ran.
        for (String name : List.of("calculateCapacity", "calculateStress")) {
            applyMixinExtrasWrapOperation(network, PatchTestKit.method(network, name),
                redirectedCalls.get(name), true);
            applyMixinExtrasModifyExpressionValue(network, PatchTestKit.method(network, name),
                name);
        }

        byte[] bytes = writeWithFrames(network);
        PatchTestKit.StandInLoader loader = loaderWith(bytes);
        verify(bytes, loader);

        Class<?> loadedNetwork = loader.load(NETWORK);
        Class<?> loadedKbe = loader.load(KBE);
        Object instance = PatchTestKit.construct(loadedNetwork);
        Object present = PatchTestKit.construct(loadedKbe, BlockPos.ZERO, false);
        Object removed = PatchTestKit.construct(loadedKbe, new BlockPos(1, 2, 3), true);

        @SuppressWarnings("unchecked")
        Map<Object, Float> sources = (Map<Object, Float>) loadedNetwork.getField("sources")
            .get(instance);
        @SuppressWarnings("unchecked")
        Map<Object, Float> members = (Map<Object, Float>) loadedNetwork.getField("members")
            .get(instance);
        sources.put(present, 16.0F);
        sources.put(removed, 32.0F);
        members.put(present, 4.0F);
        members.put(removed, 8.0F);

        float capacity = (float) PatchTestKit.invoke(loadedNetwork, "calculateCapacity", instance);
        float stress = (float) PatchTestKit.invoke(loadedNetwork, "calculateStress", instance);

        assertEquals(16.0F, capacity);
        assertEquals(4.0F, stress);
        assertTrue(sources.containsKey(present));
        assertFalse(sources.containsKey(removed));
        assertTrue(members.containsKey(present));
        assertFalse(members.containsKey(removed));
        // Both calculateCapacity and calculateStress ran the @WrapOperation handler with valid
        // (Level, BlockPos, Operation, LocalRef) arguments, and original.call returned null
        // through CreateHooks.noBlockEntity without touching Level.getBlockEntity.
        assertEquals(4, Recorder.EVENTS.stream().filter("wrap:null"::equals).count(),
            Recorder.EVENTS.toString());
        assertEquals(4, Recorder.EVENTS.stream().filter("modify"::equals).count(),
            Recorder.EVENTS.toString());
    }

    @Test
    void unredirectedLookupWrappedByMixinExtrasStillVerifiesAndRuns() throws Throwable {
        ClassNode network = kineticNetwork();
        MethodInsnNode capCall = findGetBlockEntity(PatchTestKit.method(network,
            "calculateCapacity"));
        MethodInsnNode stressCall = findGetBlockEntity(PatchTestKit.method(network,
            "calculateStress"));
        LateWraps lateWraps = LateWraps.pick(network);

        PatchRecord record = PatchTestKit.patch("create.kinetic-network.shared-members")
            .apply(network);

        PatchTestKit.assertApplied(record);
        assertNull(lateWraps.problem());

        applyMixinExtrasWrapOperation(network, PatchTestKit.method(network, "calculateCapacity"),
            capCall, false);
        applyMixinExtrasWrapOperation(network, PatchTestKit.method(network, "calculateStress"),
            stressCall, false);

        byte[] bytes = writeWithFrames(network);
        PatchTestKit.StandInLoader loader = loaderWith(bytes);
        verify(bytes, loader);

        Class<?> loadedNetwork = loader.load(NETWORK);
        Class<?> loadedKbe = loader.load(KBE);
        Object instance = PatchTestKit.construct(loadedNetwork);
        Object present = PatchTestKit.construct(loadedKbe, BlockPos.ZERO, false);
        @SuppressWarnings("unchecked")
        Map<Object, Float> sources = (Map<Object, Float>) loadedNetwork.getField("sources")
            .get(instance);
        sources.put(present, 24.0F);

        assertEquals(24.0F, (float) PatchTestKit.invoke(loadedNetwork, "calculateCapacity",
            instance));
        assertEquals(List.of("wrap:null"), Recorder.EVENTS);
    }

    /**
     * Proves the {@code @WrapOperation} model faithfully reproduces the JVM {@link VerifyError}
     * from issue #54 when a redirected instance call is turned into {@code INVOKESTATIC}.
     */
    @Test
    void turningRedirectedCallIntoInvokestaticReproducesExactVerifyError() {
        ClassNode network = kineticNetwork();
        Map<String, MethodInsnNode> redirectedCalls = applySimulatedRedirect(network,
            Opcodes.INVOKEVIRTUAL);
        MethodNode calculateCapacity = PatchTestKit.method(network, "calculateCapacity");
        MethodInsnNode call = redirectedCalls.get("calculateCapacity");

        // Simulate the pre-fix CallEdit behavior: mutate the redirected virtual call into static.
        call.setOpcode(Opcodes.INVOKESTATIC);
        call.desc = "(L" + NETWORK + ";L" + LEVEL + ";L" + BLOCK_POS + ";)L" + BLOCK_ENTITY + ";";
        MethodNode staticBridge = new MethodNode(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, call.name, call.desc,
            null, null);
        staticBridge.visitInsn(Opcodes.ACONST_NULL);
        staticBridge.visitInsn(Opcodes.ARETURN);
        staticBridge.visitMaxs(1, 3);
        network.methods.add(staticBridge);

        applyMixinExtrasWrapOperation(network, calculateCapacity, call, true);

        byte[] bytes = writeWithFrames(network);
        PatchTestKit.StandInLoader loader = loaderWith(bytes);
        VerifyError error = assertThrows(VerifyError.class, () -> loader.load(NETWORK));
        assertTrue(error.getMessage().contains("Bad type on operand stack"), error.getMessage());
        assertTrue(error.getMessage().contains("Level")
            && error.getMessage().contains("BlockPos"), error.getMessage());
    }

    // Mimics Create Aeronautics' @Redirect on Level.getBlockEntity(BlockPos) inside
    // calculateCapacity and calculateStress.
    private static Map<String, MethodInsnNode> applySimulatedRedirect(ClassNode node,
                                                                      int redirectOpcode) {
        Map<String, MethodInsnNode> replaced = new java.util.LinkedHashMap<>();
        int access = redirectOpcode == Opcodes.INVOKESPECIAL
            ? Opcodes.ACC_PRIVATE : Opcodes.ACC_PUBLIC;
        for (String name : List.of("calculateCapacity", "calculateStress")) {
            MethodNode method = PatchTestKit.method(node, name);
            MethodInsnNode call = findGetBlockEntity(method);
            String handlerName = "redirect$zza000$simulated$" + name;
            MethodNode handler = new MethodNode(access, handlerName, REDIRECT_DESC, null, null);
            handler.visitVarInsn(Opcodes.ALOAD, 1);
            handler.visitVarInsn(Opcodes.ALOAD, 2);
            handler.visitMethodInsn(Opcodes.INVOKEVIRTUAL, LEVEL, "getBlockEntity", GET_BE_DESC,
                false);
            handler.visitInsn(Opcodes.ARETURN);
            handler.visitMaxs(2, 3);
            node.methods.add(handler);

            int posLocal = method.maxLocals++;
            int levelLocal = method.maxLocals++;
            InsnList before = new InsnList();
            before.add(new VarInsnNode(Opcodes.ASTORE, posLocal));
            before.add(new VarInsnNode(Opcodes.ASTORE, levelLocal));
            before.add(new VarInsnNode(Opcodes.ALOAD, 0));
            before.add(new VarInsnNode(Opcodes.ALOAD, levelLocal));
            before.add(new VarInsnNode(Opcodes.ALOAD, posLocal));
            method.instructions.insertBefore(call, before);
            MethodInsnNode replacement = new MethodInsnNode(redirectOpcode, node.name, handlerName,
                REDIRECT_DESC, false);
            method.instructions.set(call, replacement);
            method.maxStack += 1;
            replaced.put(name, replacement);
        }
        return replaced;
    }

    // Reproduces MixinExtras WrapOperationInjector.invokeHandler + OperationUtils.makeOperation
    // for a @WrapOperation on Level.getBlockEntity(BlockPos) with @Local LocalRef<KineticBlockEntity>.
    private static void applyMixinExtrasWrapOperation(ClassNode node, MethodNode method,
                                                      MethodInsnNode currentTarget,
                                                      boolean isReplaced) {
        Type[] originalArgTypes = new Type[] {
            Type.getObjectType(LEVEL),
            Type.getObjectType(BLOCK_POS)
        };
        Type returnType = Type.getObjectType(BLOCK_ENTITY);

        // Mirrors WrapOperationInjector.getEffectiveArgTypes + invokeHandler:
        Type[] currentArgTypes = effectiveArgTypes(node.name, currentTarget);
        boolean shouldPassThis = isReplaced && currentTarget.getOpcode() != Opcodes.INVOKESTATIC;
        if (shouldPassThis) {
            Type[] trimmed = new Type[currentArgTypes.length - 1];
            System.arraycopy(currentArgTypes, 1, trimmed, 0, trimmed.length);
            currentArgTypes = trimmed;
        }

        // Extra args beyond originalArgTypes (empty when shouldPassThis is right; [BlockPos]
        // when shouldPassThis wrongly became false after turning an instance @Redirect static!).
        int extraCount = currentArgTypes.length - originalArgTypes.length;
        Type[] boundParams = new Type[extraCount];
        System.arraycopy(currentArgTypes, originalArgTypes.length, boundParams, 0, extraCount);

        // Bridge method invoked by the Operation lambda via LambdaMetafactory.
        String bridgeName = "mixinextras$bridge$" + method.name + "$" + currentTarget.name;
        Type[] bridgeParams = new Type[extraCount + 1];
        System.arraycopy(boundParams, 0, bridgeParams, 0, extraCount);
        bridgeParams[extraCount] = Type.getType(Object[].class);
        String bridgeDesc = Type.getMethodDescriptor(returnType, bridgeParams);
        MethodNode bridge = new MethodNode(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC | (shouldPassThis ? 0 : Opcodes.ACC_STATIC),
            bridgeName, bridgeDesc, null, null);
        int arrayLocal = (shouldPassThis ? 1 : 0) + extraCount;
        if (shouldPassThis) {
            bridge.visitVarInsn(Opcodes.ALOAD, 0);
        }
        for (int i = 0; i < originalArgTypes.length; i++) {
            bridge.visitVarInsn(Opcodes.ALOAD, arrayLocal);
            bridge.visitIntInsn(Opcodes.BIPUSH, i);
            bridge.visitInsn(Opcodes.AALOAD);
            bridge.visitTypeInsn(Opcodes.CHECKCAST, originalArgTypes[i].getInternalName());
        }
        for (int i = 0; i < extraCount; i++) {
            bridge.visitVarInsn(Opcodes.ALOAD, (shouldPassThis ? 1 : 0) + i);
        }
        bridge.instructions.add(currentTarget.clone(Map.of()));
        bridge.visitInsn(Opcodes.ARETURN);
        bridge.visitMaxs(arrayLocal + originalArgTypes.length + 2, arrayLocal + 1);
        node.methods.add(bridge);

        // @WrapOperation handler: (Level, BlockPos, TestOperation, TestLocalRef) -> BlockEntity
        String handlerName = "wrapOperation$zzb000$" + method.name;
        String handlerDesc = "(L" + LEVEL + ";L" + BLOCK_POS + ";L" + OPERATION + ";L" + LOCAL_REF
            + ";)L" + BLOCK_ENTITY + ";";
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, handlerName, handlerDesc, null,
            null);
        // BlockEntity result = (BlockEntity) original.call(new Object[] { level, pos });
        handler.visitVarInsn(Opcodes.ALOAD, 3);
        handler.visitInsn(Opcodes.ICONST_2);
        handler.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
        handler.visitInsn(Opcodes.DUP);
        handler.visitInsn(Opcodes.ICONST_0);
        handler.visitVarInsn(Opcodes.ALOAD, 1);
        handler.visitInsn(Opcodes.AASTORE);
        handler.visitInsn(Opcodes.DUP);
        handler.visitInsn(Opcodes.ICONST_1);
        handler.visitVarInsn(Opcodes.ALOAD, 2);
        handler.visitInsn(Opcodes.AASTORE);
        handler.visitMethodInsn(Opcodes.INVOKEINTERFACE, OPERATION, "call",
            "([Ljava/lang/Object;)Ljava/lang/Object;", true);
        handler.visitTypeInsn(Opcodes.CHECKCAST, BLOCK_ENTITY);
        handler.visitInsn(Opcodes.DUP);
        handler.visitMethodInsn(Opcodes.INVOKESTATIC, RECORDER, "recordWrap",
            "(L" + BLOCK_ENTITY + ";)V", false);
        handler.visitInsn(Opcodes.ARETURN);
        handler.visitMaxs(5, 5);
        node.methods.add(handler);

        // Call-site wrapper instructions, matching WrapOperationInjector.invokeHandler.
        InsnList insns = new InsnList();
        int[] argLocals = new int[currentArgTypes.length];
        for (int i = 0; i < currentArgTypes.length; i++) {
            argLocals[i] = method.maxLocals++;
        }
        for (int i = currentArgTypes.length - 1; i >= 0; i--) {
            insns.add(new VarInsnNode(Opcodes.ASTORE, argLocals[i]));
        }
        if (shouldPassThis) {
            insns.add(new InsnNode(Opcodes.POP));
        }
        // Receiver for non-static wrap handler.
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        // Push first originalArgTypes.length stored args (this shifts everything by 1 if
        // shouldPassThis wrongly became false!).
        for (int i = 0; i < originalArgTypes.length; i++) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, argLocals[i]));
        }
        // Push captured Operation lambda args.
        List<Type> factoryArgs = new java.util.ArrayList<>();
        if (shouldPassThis) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
            factoryArgs.add(Type.getObjectType(node.name));
        }
        for (int i = originalArgTypes.length; i < currentArgTypes.length; i++) {
            insns.add(new VarInsnNode(Opcodes.ALOAD, argLocals[i]));
            factoryArgs.add(currentArgTypes[i]);
        }
        Handle bsm = new Handle(Opcodes.H_INVOKESTATIC, Type.getInternalName(LambdaMetafactory.class),
            "metafactory",
            Type.getMethodDescriptor(Type.getType(CallSite.class),
                Type.getType(MethodHandles.Lookup.class), Type.getType(String.class),
                Type.getType(MethodType.class), Type.getType(MethodType.class),
                Type.getType(MethodHandle.class), Type.getType(MethodType.class)),
            false);
        Handle impl = new Handle(shouldPassThis ? Opcodes.H_INVOKESPECIAL : Opcodes.H_INVOKESTATIC,
            node.name, bridgeName, bridgeDesc, false);
        String samDesc = "([Ljava/lang/Object;)Ljava/lang/Object;";
        insns.add(new InvokeDynamicInsnNode("call",
            Type.getMethodDescriptor(Type.getObjectType(OPERATION),
                factoryArgs.toArray(Type[]::new)),
            bsm, Type.getMethodType(samDesc), impl, Type.getMethodType(samDesc)));

        // @Local LocalRef<KineticBlockEntity> sugar wrapping local 3 (be).
        int refLocal = method.maxLocals++;
        insns.add(new TypeInsnNode(Opcodes.NEW, LOCAL_REF));
        insns.add(new InsnNode(Opcodes.DUP));
        insns.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, LOCAL_REF, "<init>", "()V", false));
        insns.add(new VarInsnNode(Opcodes.ASTORE, refLocal));
        insns.add(new VarInsnNode(Opcodes.ALOAD, refLocal));
        insns.add(new VarInsnNode(Opcodes.ALOAD, refLocal));
        insns.add(new VarInsnNode(Opcodes.ALOAD, 3));
        insns.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LOCAL_REF, "init",
            "(Ljava/lang/Object;)V", false));

        MethodInsnNode callHandler = new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name,
            handlerName, handlerDesc, false);
        insns.add(callHandler);

        // Write LocalRef back into local 3.
        insns.add(new VarInsnNode(Opcodes.ALOAD, refLocal));
        insns.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LOCAL_REF, "get",
            "()Ljava/lang/Object;", false));
        insns.add(new TypeInsnNode(Opcodes.CHECKCAST, KBE));
        insns.add(new VarInsnNode(Opcodes.ASTORE, 3));

        method.instructions.insertBefore(currentTarget, insns);
        method.instructions.remove(currentTarget);
        method.maxStack += 6;
    }

    // Mimics @ModifyExpressionValue inserted immediately after @WrapOperation (before Tessellate's
    // POP / ALOAD 3 / present), matching bci @100..@105 of issue #54's crash report.
    private static void applyMixinExtrasModifyExpressionValue(ClassNode node, MethodNode method,
                                                              String suffix) {
        String handlerName = "modifyExpressionValue$zzc000$" + suffix;
        String handlerDesc = "(L" + BLOCK_ENTITY + ";L" + KBE + ";)L" + BLOCK_ENTITY + ";";
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, handlerName, handlerDesc, null,
            null);
        handler.visitMethodInsn(Opcodes.INVOKESTATIC, RECORDER, "recordModify", "()V", false);
        handler.visitVarInsn(Opcodes.ALOAD, 1);
        handler.visitInsn(Opcodes.ARETURN);
        handler.visitMaxs(1, 3);
        node.methods.add(handler);

        // Insert right before Tessellate's POP that follows the wrapped expression.
        AbstractInsnNode pop = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() == Opcodes.POP
                && insn.getNext() instanceof VarInsnNode load && load.var == 3
                && load.getNext() instanceof MethodInsnNode present
                && present.name.equals("present")) {
                pop = insn;
                break;
            }
        }
        assertTrue(pop != null, "expected Tessellate's POP after lookup in " + method.name);
        InsnList insns = new InsnList();
        insns.add(new VarInsnNode(Opcodes.ALOAD, 0));
        insns.add(new InsnNode(Opcodes.SWAP));
        insns.add(new VarInsnNode(Opcodes.ALOAD, 3));
        insns.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.name, handlerName, handlerDesc,
            false));
        method.instructions.insertBefore(pop, insns);
    }

    private static Type[] effectiveArgTypes(String owner, MethodInsnNode call) {
        Type[] args = Type.getArgumentTypes(call.desc);
        if (call.getOpcode() == Opcodes.INVOKESTATIC) {
            return args;
        }
        Type receiver = Type.getObjectType(call.getOpcode() == Opcodes.INVOKESPECIAL
            ? owner : call.owner);
        Type[] all = new Type[args.length + 1];
        all[0] = receiver;
        System.arraycopy(args, 0, all, 1, args.length);
        return all;
    }

    private static MethodInsnNode findGetBlockEntity(MethodNode method) {
        return PatchTestKit.calls(method).stream()
            .filter(call -> call.owner.equals(LEVEL) && call.name.equals("getBlockEntity")
                && call.desc.equals(GET_BE_DESC))
            .findFirst()
            .orElseThrow();
    }

    private static ClassNode kineticNetwork() {
        ClassNode node = PatchTestKit.newClass(NETWORK);
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "id", "Ljava/lang/Long;");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "initialized", "Z");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "sources", "Ljava/util/Map;");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "members", "Ljava/util/Map;");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "currentCapacity", "F");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "currentStress", "F");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "unloadedCapacity", "F");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "unloadedStress", "F");
        PatchTestKit.field(node, Opcodes.ACC_PUBLIC, "unloadedMembers", "I");

        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "<init>", "()V")
            .superInit()
            .aload(0).newObject("java/util/HashMap").putfield(NETWORK, "sources", "Ljava/util/Map;")
            .aload(0).newObject("java/util/HashMap").putfield(NETWORK, "members", "Ljava/util/Map;")
            .ret();

        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "add", "(L" + KBE + ";)V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "addSilently", "(L" + KBE + ";FF)V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "remove", "(L" + KBE + ";)V")
            .aload(0).getfield(NETWORK, "sources", "Ljava/util/Map;").aload(1)
            .invokeinterface("java/util/Map", "remove", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .op(Opcodes.POP)
            .aload(0).getfield(NETWORK, "members", "Ljava/util/Map;").aload(1)
            .invokeinterface("java/util/Map", "remove", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .op(Opcodes.POP)
            .aload(0).getfield(NETWORK, "members", "Ljava/util/Map;").aload(0)
            .getfield(NETWORK, "id", "Ljava/lang/Long;")
            .invokeinterface("java/util/Map", "remove", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .op(Opcodes.POP)
            .ret();

        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getActualCapacityOf", "(L" + KBE + ";)F")
            .aload(0).getfield(NETWORK, "sources", "Ljava/util/Map;").aload(1)
            .invokeinterface("java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .typeInsn(Opcodes.CHECKCAST, "java/lang/Float")
            .invokevirtual("java/lang/Float", "floatValue", "()F")
            .returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getActualStressOf", "(L" + KBE + ";)F")
            .aload(0).getfield(NETWORK, "members", "Ljava/util/Map;").aload(1)
            .invokeinterface("java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .typeInsn(Opcodes.CHECKCAST, "java/lang/Float")
            .invokevirtual("java/lang/Float", "floatValue", "()F")
            .returnTop();

        addCalculation(node, "calculateCapacity", "sources", "getActualCapacityOf",
            "unloadedCapacity");
        addCalculation(node, "calculateStress", "members", "getActualStressOf",
            "unloadedStress");

        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "initFromTE", "(FFI)V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "updateNetwork", "()V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "updateCapacity", "()V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "updateStress", "()V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "updateFromNetwork", "(L" + KBE + ";)V")
            .ret();
        PatchTestKit.method(node, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC,
                "lambda$remove$0", "(L" + KBE + ";)Ljava/lang/Boolean;")
            .iconst(1)
            .invokestatic("java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;")
            .returnTop();

        return PatchTestKit.finish(node);
    }

    private static void addCalculation(ClassNode node, String name, String mapField,
                                       String getter, String unloadedField) {
        LabelNode loop = new LabelNode();
        LabelNode keep = new LabelNode();
        LabelNode end = new LabelNode();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, name, "()F")
            .op(Opcodes.FCONST_0).insn(new VarInsnNode(Opcodes.FSTORE, 1))
            .aload(0).getfield(NETWORK, mapField, "Ljava/util/Map;")
            .invokeinterface("java/util/Map", "keySet", "()Ljava/util/Set;")
            .invokeinterface("java/util/Set", "iterator", "()Ljava/util/Iterator;")
            .astore(2)
            .label(loop)
            .aload(2).invokeinterface("java/util/Iterator", "hasNext", "()Z")
            .jump(Opcodes.IFEQ, end)
            .aload(2).invokeinterface("java/util/Iterator", "next", "()Ljava/lang/Object;")
            .typeInsn(Opcodes.CHECKCAST, KBE).astore(3)
            .aload(3).invokevirtual(KBE, "getLevel", "()L" + LEVEL + ";")
            .aload(3).invokevirtual(KBE, "getBlockPos", "()L" + BLOCK_POS + ";")
            .invokevirtual(LEVEL, "getBlockEntity", GET_BE_DESC)
            .aload(3).jump(Opcodes.IF_ACMPEQ, keep)
            .aload(2).invokeinterface("java/util/Iterator", "remove", "()V")
            .jump(Opcodes.GOTO, loop)
            .label(keep)
            .insn(new VarInsnNode(Opcodes.FLOAD, 1))
            .aload(0).aload(3).invokevirtual(NETWORK, getter, "(L" + KBE + ";)F")
            .op(Opcodes.FADD).insn(new VarInsnNode(Opcodes.FSTORE, 1))
            .jump(Opcodes.GOTO, loop)
            .label(end)
            .insn(new VarInsnNode(Opcodes.FLOAD, 1))
            .aload(0).getfield(NETWORK, unloadedField, "F")
            .op(Opcodes.FADD).returnTop();
    }

    private static ClassNode kineticBlockEntity() {
        ClassNode node = PatchTestKit.newClass(Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, KBE,
            BLOCK_ENTITY);
        LabelNode done = new LabelNode();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "<init>", "(L" + BLOCK_POS + ";Z)V")
            .aload(0)
            .getstatic("net/minecraft/world/level/block/entity/BlockEntityType", "CHEST",
                "Lnet/minecraft/world/level/block/entity/BlockEntityType;")
            .aload(1)
            .getstatic("net/minecraft/world/level/block/Blocks", "CHEST",
                "Lnet/minecraft/world/level/block/Block;")
            .invokevirtual("net/minecraft/world/level/block/Block", "defaultBlockState",
                "()Lnet/minecraft/world/level/block/state/BlockState;")
            .invokespecial(BLOCK_ENTITY, "<init>",
                "(Lnet/minecraft/world/level/block/entity/BlockEntityType;L" + BLOCK_POS
                    + ";Lnet/minecraft/world/level/block/state/BlockState;)V")
            .iload(2).jump(Opcodes.IFEQ, done)
            .aload(0).invokevirtual(BLOCK_ENTITY, "setRemoved", "()V")
            .label(done)
            .ret();
        return PatchTestKit.finish(node);
    }

    private static byte[] writeWithFrames(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                if (KBE.equals(type1) && BLOCK_ENTITY.equals(type2)
                    || BLOCK_ENTITY.equals(type1) && KBE.equals(type2)) {
                    return BLOCK_ENTITY;
                }
                try {
                    return super.getCommonSuperClass(type1, type2);
                } catch (RuntimeException | LinkageError e) {
                    return "java/lang/Object";
                }
            }
        };
        node.accept(writer);
        return writer.toByteArray();
    }

    private static PatchTestKit.StandInLoader loaderWith(byte[] networkBytes) {
        PatchTestKit.StandInLoader loader = PatchTestKit.loader(kineticBlockEntity());
        loader.add(NETWORK.replace('/', '.'), networkBytes);
        return loader;
    }

    private static void verify(byte[] bytes, ClassLoader loader) {
        StringWriter errors = new StringWriter();
        try (PrintWriter writer = new PrintWriter(errors)) {
            CheckClassAdapter.verify(new ClassReader(bytes), loader, false, writer);
        }
        assertEquals("", errors.toString(), "bytecode did not verify");
    }

    @FunctionalInterface
    public interface TestOperation {
        Object call(Object... args);
    }

    public static final class TestLocalRef {
        private Object value;

        public void init(Object value) {
            this.value = value;
        }

        public Object get() {
            return this.value;
        }
    }

    public static final class Recorder {
        public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

        private Recorder() {
        }

        public static void recordWrap(BlockEntity result) {
            EVENTS.add("wrap:" + result);
        }

        public static void recordModify() {
            EVENTS.add("modify");
        }
    }
}
