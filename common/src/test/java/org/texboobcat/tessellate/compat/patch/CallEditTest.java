package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class CallEditTest {

    private static final String SUBJECT = "testmod/Network";
    private static final String HANDLER = "redirect$zza000$othermod$lookUp";
    private static final String LOOK_UP = "(Ljava/lang/String;J)Ljava/lang/String;";
    private static final MemberRef HOOK = new MemberRef(Opcodes.INVOKESTATIC,
        Type.getInternalName(Hooks.class), "lookUp",
        "(Ljava/lang/Object;Ljava/lang/String;J)Ljava/lang/String;", false);

    public static final class Hooks {

        public static String lookUp(Object network, String level, long pos) {
            return network.getClass().getSimpleName() + " " + level + " " + pos;
        }
    }

    // Mixin calls private handlers with invokespecial and others with invokevirtual.
    @ParameterizedTest
    @ValueSource(ints = {Opcodes.INVOKEVIRTUAL, Opcodes.INVOKESPECIAL})
    void aRedirectedCallReachesTheHook(int opcode) throws Exception {
        ClassNode node = redirected(opcode);

        CallEdit.retarget(node, call(node), HOOK);

        assertEquals("Network level 7", run(node));
    }

    @ParameterizedTest
    @ValueSource(ints = {Opcodes.INVOKEVIRTUAL, Opcodes.INVOKESPECIAL})
    void anotherModCanStillWrapARedirectedCall(int opcode) throws Exception {
        ClassNode node = redirected(opcode);
        LateWraps wraps = LateWraps.pick(node);

        CallEdit.retarget(node, call(node), HOOK);

        assertNull(wraps.problem());
        wraps.apply();
        assertEquals("Network level 7", run(node));
    }

    private static ClassNode redirected(int opcode) {
        ClassNode node = PatchTestKit.newClass(SUBJECT);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, opcode == Opcodes.INVOKESPECIAL ? Opcodes.ACC_PRIVATE
            : Opcodes.ACC_PUBLIC, HANDLER, LOOK_UP).aload(1).op(Opcodes.ARETURN);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "total", "()Ljava/lang/String;")
            .aload(0).ldc("level").ldc(7L)
            .insn(new MethodInsnNode(opcode, SUBJECT, HANDLER, LOOK_UP, false))
            .op(Opcodes.ARETURN);
        return PatchTestKit.finish(node);
    }

    private static MethodInsnNode call(ClassNode node) {
        MethodNode total = node.methods.stream().filter(method -> method.name.equals("total"))
            .findFirst().orElseThrow();
        for (var insn : total.instructions) {
            if (insn instanceof MethodInsnNode call) {
                return call;
            }
        }
        throw new AssertionError("no call in total");
    }

    private static Object run(ClassNode node) throws Exception {
        PatchTestKit.StandInLoader loader = PatchTestKit.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(SUBJECT);
        return type.getMethod("total").invoke(type.getConstructor().newInstance());
    }
}
