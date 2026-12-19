package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.MethodNode;

/** Stack map frame helpers for operations that add frames of their own. */
final class Frames {

    private Frames() {
    }

    /**
     * Whether the class was read with expanded frames ({@code F_NEW}). A method's frames must be
     * all expanded or all compressed, so new frames follow the class.
     */
    static boolean expanded(ClassNode node) {
        for (MethodNode method : node.methods) {
            if (expanded(method)) {
                return true;
            }
        }
        return false;
    }

    static boolean expanded(MethodNode method) {
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FrameNode frame) {
                return frame.type == Opcodes.F_NEW;
            }
        }
        return false;
    }

    /** The frame entry for a local or stack value of {@code type}. */
    static Object value(Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> Opcodes.INTEGER;
            case Type.FLOAT -> Opcodes.FLOAT;
            case Type.LONG -> Opcodes.LONG;
            case Type.DOUBLE -> Opcodes.DOUBLE;
            default -> type.getInternalName();
        };
    }
}
