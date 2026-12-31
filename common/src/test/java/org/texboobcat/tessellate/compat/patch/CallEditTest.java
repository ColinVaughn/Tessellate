package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Verifies {@link CallEdit#retarget} preserves instance calls on the target class through a
 * private synthetic instance bridge so MixinExtras {@code @WrapOperation} still sees a non-static
 * target when wrapping an earlier {@code @Redirect}.
 */
class CallEditTest {

    private static final String OWNER = "test/calledit/Target";
    private static final String OTHER = "test/calledit/Other";
    private static final String IFACE = "test/calledit/Iface";
    private static final String HOOKS = Type.getInternalName(Hooks.class);

    @BeforeEach
    void resetHooks() {
        Hooks.CALLS.clear();
    }

    @Test
    void virtualCallOnTargetClassKeepsOpcodeAndDescriptorViaInstanceBridge() throws Throwable {
        ClassNode node = targetClass(Opcodes.INVOKEVIRTUAL);
        LateWraps wraps = LateWraps.pick(node);
        MethodInsnNode first = findCall(PatchTestKit.byKey(node, "callFirst(JLjava/lang/String;)Ljava/lang/String;"),
            "redirect$other");
        MethodInsnNode second = findCall(PatchTestKit.byKey(node, "callSecond(JLjava/lang/String;)Ljava/lang/String;"),
            "redirect$other");
        MemberRef hook = new MemberRef(Opcodes.INVOKESTATIC, HOOKS, "wideHook",
            "(Ljava/lang/Object;JLjava/lang/String;)Ljava/lang/Object;", false);

        CallEdit.retarget(node, first, hook);
        CallEdit.retarget(node, second, hook);

        assertEquals(Opcodes.INVOKEVIRTUAL, first.getOpcode());
        assertEquals(OWNER, first.owner);
        assertEquals("(JLjava/lang/String;)Ljava/lang/String;", first.desc);
        assertEquals(first.name, second.name, "calls to the same hook share one instance bridge");

        MethodNode bridge = PatchTestKit.byKey(node, first.name + first.desc);
        assertEquals(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, bridge.access);
        assertNull(wraps.problem());

        verifyAndComputeFrames(node);
        Class<?> loaded = PatchTestKit.loader(node).load(OWNER);
        Object instance = PatchTestKit.construct(loaded);
        assertEquals("wide:7:hi", PatchTestKit.invoke(loaded, "callFirst", instance, 7L, "hi"));
        assertEquals("wide:9:yo", PatchTestKit.invoke(loaded, "callSecond", instance, 9L, "yo"));
        assertEquals(List.of("wide:7:hi", "wide:9:yo"), Hooks.CALLS);
    }

    @Test
    void invokespecialCallOnTargetClassKeepsInvokespecialViaInstanceBridge() throws Throwable {
        ClassNode node = targetClass(Opcodes.INVOKESPECIAL);
        MethodInsnNode call = findCall(PatchTestKit.byKey(node, "callFirst(JLjava/lang/String;)Ljava/lang/String;"),
            "redirect$other");
        MemberRef hook = new MemberRef(Opcodes.INVOKESTATIC, HOOKS, "wideHook",
            "(Ljava/lang/Object;JLjava/lang/String;)Ljava/lang/Object;", false);

        CallEdit.retarget(node, call, hook);

        assertEquals(Opcodes.INVOKESPECIAL, call.getOpcode());
        assertEquals(OWNER, call.owner);
        assertEquals("(JLjava/lang/String;)Ljava/lang/String;", call.desc);

        verifyAndComputeFrames(node);
        Class<?> loaded = PatchTestKit.loader(node).load(OWNER);
        Object instance = PatchTestKit.construct(loaded);
        assertEquals("wide:3:ok", PatchTestKit.invoke(loaded, "callFirst", instance, 3L, "ok"));
    }

    @Test
    void ownInstanceCallUsesInstanceBridgeEvenWhenHookMatchesExactDescriptor() throws Throwable {
        ClassNode node = PatchTestKit.newClass(OWNER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "selfMethod", "(I)I")
            .iload(1).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "entry", "(I)I")
            .aload(0).iload(1).invokevirtual(OWNER, "selfMethod", "(I)I").returnTop();
        node = PatchTestKit.finish(node);
        LateWraps wraps = LateWraps.pick(node);
        MethodInsnNode call = findCall(PatchTestKit.byKey(node, "entry(I)I"), "selfMethod");

        // Even if the hook takes Object/exact owner and has matching static descriptor,
        // the call on node.name must stay non-static.
        MemberRef hook = new MemberRef(Opcodes.INVOKESTATIC, HOOKS, "exactIntHook",
            "(Ljava/lang/Object;I)I", false);
        CallEdit.retarget(node, call, hook);

        assertEquals(Opcodes.INVOKEVIRTUAL, call.getOpcode());
        assertEquals(OWNER, call.owner);
        assertEquals("(I)I", call.desc);
        assertNull(wraps.problem());

        verifyAndComputeFrames(node);
        Class<?> loaded = PatchTestKit.loader(node).load(OWNER);
        Object instance = PatchTestKit.construct(loaded);
        assertEquals(142, PatchTestKit.invoke(loaded, "entry", instance, 42));
    }

    @Test
    void callOnAnotherOwnerStillRetargetsToStaticHook() throws Throwable {
        ClassNode other = PatchTestKit.newClass(OTHER);
        PatchTestKit.defaultConstructor(other);
        PatchTestKit.method(other, Opcodes.ACC_PUBLIC, "value", "(I)I").iload(1).returnTop();
        other = PatchTestKit.finish(other);

        ClassNode node = PatchTestKit.newClass(OWNER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "entry", "(L" + OTHER + ";I)I")
            .aload(1).iload(2).invokevirtual(OTHER, "value", "(I)I").returnTop();
        node = PatchTestKit.finish(node);
        LateWraps wraps = LateWraps.pick(node);
        MethodInsnNode call = findCall(PatchTestKit.byKey(node, "entry(L" + OTHER + ";I)I"),
            "value");
        MemberRef hook = new MemberRef(Opcodes.INVOKESTATIC, HOOKS, "exactIntHook",
            "(Ljava/lang/Object;I)I", false);

        CallEdit.retarget(node, call, hook);

        assertEquals(Opcodes.INVOKESTATIC, call.getOpcode());
        assertEquals(OWNER, call.owner);
        assertEquals("(L" + OTHER + ";I)I", call.desc);
        assertNull(wraps.problem());

        PatchTestKit.StandInLoader loader = PatchTestKit.loader(other, node);
        PatchTestKit.verify(node, loader);
        Class<?> loadedOther = loader.load(OTHER);
        Class<?> loaded = loader.load(OWNER);
        Object result = PatchTestKit.invoke(loaded, "entry", PatchTestKit.construct(loaded),
            PatchTestKit.construct(loadedOther), 5);
        assertEquals(105, result);
    }

    @Test
    void interfaceInstanceCallOnJava21StaysInstanceAndRuns() throws Throwable {
        ClassNode iface = PatchTestKit.newInterface(IFACE);
        PatchTestKit.method(iface, Opcodes.ACC_PUBLIC, "helper", "(I)I")
            .iload(1).returnTop();
        PatchTestKit.method(iface, Opcodes.ACC_PUBLIC, "entry", "(I)I")
            .aload(0).iload(1)
            .invokeinterface(IFACE, "helper", "(I)I")
            .returnTop();
        iface = PatchTestKit.finish(iface);

        LateWraps wraps = LateWraps.pick(iface);
        MethodInsnNode call = findCall(PatchTestKit.byKey(iface, "entry(I)I"), "helper");
        MemberRef hook = new MemberRef(Opcodes.INVOKESTATIC, HOOKS, "exactIntHook",
            "(Ljava/lang/Object;I)I", false);

        CallEdit.retarget(iface, call, hook);

        assertEquals(Opcodes.INVOKEINTERFACE, call.getOpcode());
        assertEquals(IFACE, call.owner);
        assertTrue(call.itf);
        assertNull(wraps.problem());

        ClassNode impl = PatchTestKit.newClass(OWNER, IFACE);
        PatchTestKit.defaultConstructor(impl);
        impl = PatchTestKit.finish(impl);

        PatchTestKit.StandInLoader loader = PatchTestKit.loader(iface, impl);
        PatchTestKit.verify(iface, loader);
        Class<?> loadedIface = loader.load(IFACE);
        Class<?> loaded = loader.load(OWNER);
        Object instance = PatchTestKit.construct(loaded);
        assertEquals(112, PatchTestKit.invoke(loadedIface, "entry", instance, 12));
    }

    @Test
    void lateWrapsFlagsOwnInstanceCallTurnedStatic() {
        ClassNode node = targetClass(Opcodes.INVOKEVIRTUAL);
        LateWraps wraps = LateWraps.pick(node);
        MethodInsnNode call = findCall(PatchTestKit.byKey(node, "callFirst(JLjava/lang/String;)Ljava/lang/String;"),
            "redirect$other");

        call.setOpcode(Opcodes.INVOKESTATIC);
        call.desc = "(L" + OWNER + ";JLjava/lang/String;)Ljava/lang/String;";

        String problem = wraps.problem();
        assertNotNull(problem);
        assertTrue(problem.contains("became static"), problem);
    }

    private static ClassNode targetClass(int callOpcode) {
        ClassNode node = PatchTestKit.newClass(OWNER);
        PatchTestKit.defaultConstructor(node);
        int handlerAccess = callOpcode == Opcodes.INVOKESPECIAL
            ? Opcodes.ACC_PRIVATE : Opcodes.ACC_PUBLIC;
        PatchTestKit.method(node, handlerAccess, "redirect$other",
                "(JLjava/lang/String;)Ljava/lang/String;")
            .aload(3).returnTop();

        PatchTestKit.Code first = PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "callFirst",
            "(JLjava/lang/String;)Ljava/lang/String;").aload(0).lload(1).aload(3);
        if (callOpcode == Opcodes.INVOKESPECIAL) {
            first.invokespecial(OWNER, "redirect$other", "(JLjava/lang/String;)Ljava/lang/String;");
        } else {
            first.invokevirtual(OWNER, "redirect$other", "(JLjava/lang/String;)Ljava/lang/String;");
        }
        first.returnTop();

        PatchTestKit.Code second = PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "callSecond",
            "(JLjava/lang/String;)Ljava/lang/String;").aload(0).lload(1).aload(3);
        if (callOpcode == Opcodes.INVOKESPECIAL) {
            second.invokespecial(OWNER, "redirect$other", "(JLjava/lang/String;)Ljava/lang/String;");
        } else {
            second.invokevirtual(OWNER, "redirect$other", "(JLjava/lang/String;)Ljava/lang/String;");
        }
        second.returnTop();
        return PatchTestKit.finish(node);
    }

    private static MethodInsnNode findCall(MethodNode method, String name) {
        return PatchTestKit.calls(method).stream()
            .filter(call -> call.name.equals(name))
            .findFirst()
            .orElseThrow();
    }

    private static void verifyAndComputeFrames(ClassNode node) {
        PatchTestKit.StandInLoader loader = PatchTestKit.loader(node);
        PatchTestKit.verify(node, loader);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        node.accept(writer);
        StringWriter errors = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(writer.toByteArray()), loader, false,
            new PrintWriter(errors));
        assertEquals("", errors.toString());
    }

    public static final class Hooks {
        public static final List<String> CALLS = new CopyOnWriteArrayList<>();

        private Hooks() {
        }

        public static Object wideHook(Object target, long count, String label) {
            String value = "wide:" + count + ":" + label;
            CALLS.add(value);
            return value;
        }

        public static int exactIntHook(Object target, int value) {
            return 100 + value;
        }
    }
}
