package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turns a call into one of a static hook, in place.
 *
 * MixinExtras applies other mods' {@code @WrapOperation}s and the like after the patches, to
 * instructions it picked before them. So a patch must never remove or replace an instruction, or
 * change the types it takes and leaves: the game would crash. Drop an unwanted result with a
 * {@code pop} after it instead.
 *
 * When an earlier {@code @Redirect} replaced a call with an instance method on {@code node},
 * MixinExtras also checks whether the call is still non-static to know that its receiver is the
 * target's {@code this} rather than a parameter of the wrapped operation. An instance call on
 * {@code node} therefore stays an instance call on {@code node}, through a private synthetic
 * instance bridge that forwards {@code this} and the arguments to the static hook.
 */
public final class CallEdit {

    private CallEdit() {
    }

    /**
     * {@code hook} takes the call's receiver, if any, and arguments. If its types are wider than
     * the call's, or if the call is an instance call on {@code node}, a synthetic method in
     * {@code node} with the call's own types goes between.
     */
    public static void retarget(ClassNode node, MethodInsnNode call, MemberRef hook) {
        MemberRef target = exact(node, MemberRef.of(call), hook);
        call.setOpcode(target.opcode());
        call.owner = target.owner();
        call.name = target.name();
        call.desc = target.desc();
        call.itf = target.itf();
    }

    private static MemberRef exact(ClassNode node, MemberRef original, MemberRef hook) {
        if (keepInstance(node, original)) {
            String name = bridgeName(node, original.desc(), hook, true);
            return new MemberRef(original.opcode(), node.name, name, original.desc(),
                (node.access & Opcodes.ACC_INTERFACE) != 0);
        }
        List<Type> arguments = new ArrayList<>(Arrays.asList(original.argumentTypes()));
        if (!original.isStatic()) {
            arguments.add(0, Type.getObjectType(original.owner()));
        }
        String desc = Type.getMethodDescriptor(original.returnType(),
            arguments.toArray(Type[]::new));
        if (desc.equals(hook.desc())) {
            return hook;
        }
        String name = bridgeName(node, desc, hook, false);
        return new MemberRef(Opcodes.INVOKESTATIC, node.name, name, desc,
            (node.access & Opcodes.ACC_INTERFACE) != 0);
    }

    private static boolean keepInstance(ClassNode node, MemberRef original) {
        return !original.isStatic() && original.owner().equals(node.name)
            && !"<init>".equals(original.name())
            && ((node.access & Opcodes.ACC_INTERFACE) == 0
                || (node.version & 0xFFFF) >= Opcodes.V11);
    }

    private static String bridgeName(ClassNode node, String desc, MemberRef hook,
                                     boolean instance) {
        String base = "tessellate$redirect$" + hook.name();
        String name = base;
        for (int i = 2; ; i++) {
            MethodNode existing = method(node, name, desc);
            if (existing == null) {
                node.methods.add(bridge(name, desc, hook, instance));
                return name;
            }
            if (((existing.access & Opcodes.ACC_STATIC) == 0) == instance
                && calls(existing, hook)) {
                return name;
            }
            name = base + "$" + i;
        }
    }

    private static MethodNode method(ClassNode node, String name, String desc) {
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) {
                return method;
            }
        }
        return null;
    }

    private static boolean calls(MethodNode method, MemberRef hook) {
        for (AbstractInsnNode insn : method.instructions) {
            if (hook.matches(insn)) {
                return true;
            }
        }
        return false;
    }

    // Synthetic, so that method queries skip it.
    private static MethodNode bridge(String name, String desc, MemberRef hook, boolean instance) {
        int access = Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC
            | (instance ? 0 : Opcodes.ACC_STATIC);
        MethodNode bridge = new MethodNode(access, name, desc, null, null);
        int local = 0;
        if (instance) {
            bridge.visitVarInsn(Opcodes.ALOAD, local++);
        }
        for (Type argument : Type.getArgumentTypes(desc)) {
            bridge.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), local);
            local += argument.getSize();
        }
        bridge.instructions.add(hook.toInsn());
        Type result = Type.getReturnType(desc);
        if (!result.equals(hook.returnType())) {
            bridge.instructions.add(new TypeInsnNode(Opcodes.CHECKCAST, result.getInternalName()));
        }
        bridge.visitInsn(result.getOpcode(Opcodes.IRETURN));
        bridge.visitMaxs(Math.max(local, result.getSize()), local);
        return bridge;
    }
}
