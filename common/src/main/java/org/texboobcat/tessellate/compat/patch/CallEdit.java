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
 */
public final class CallEdit {

    private CallEdit() {
    }

    /**
     * {@code hook} takes the call's receiver, if any, and arguments. If its types are wider than
     * the call's, a synthetic method in {@code node} with the call's own types goes between.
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
        List<Type> arguments = new ArrayList<>(Arrays.asList(original.argumentTypes()));
        if (!original.isStatic()) {
            arguments.add(0, Type.getObjectType(original.owner()));
        }
        String desc = Type.getMethodDescriptor(original.returnType(),
            arguments.toArray(Type[]::new));
        if (desc.equals(hook.desc())) {
            return hook;
        }
        String base = "tessellate$redirect$" + hook.name();
        String name = base;
        for (int i = 2; ; i++) {
            MethodNode existing = method(node, name, desc);
            if (existing == null) {
                node.methods.add(bridge(name, desc, hook));
                break;
            }
            if (calls(existing, hook)) {
                break;
            }
            name = base + "$" + i;
        }
        return new MemberRef(Opcodes.INVOKESTATIC, node.name, name, desc,
            (node.access & Opcodes.ACC_INTERFACE) != 0);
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
    private static MethodNode bridge(String name, String desc, MemberRef hook) {
        MethodNode bridge = new MethodNode(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, name, desc, null,
            null);
        int local = 0;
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
