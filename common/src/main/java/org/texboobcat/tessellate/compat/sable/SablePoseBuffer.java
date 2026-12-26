package org.texboobcat.tessellate.compat.sable;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.texboobcat.tessellate.compat.patch.PatchOp;

/**
 * Passes every read of {@code RapierPhysicsPipeline}'s one array field through
 * {@link SableHooks#poseBuffer}. Rapier writes a pose or velocity into that array, and the methods
 * then copy it out. It is {@code cache} before Sable 2.0 and {@code poseCache} since.
 */
final class SablePoseBuffer {

    private static final String ARRAY = "[D";
    private static final String HOOKS = "org/texboobcat/tessellate/compat/sable/SableHooks";

    static final PatchOp OP = PatchOp.custom("a pose buffer per worker", (node, context) -> {
        int reads = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn.getOpcode() == Opcodes.GETFIELD && insn instanceof FieldInsnNode field
                    && field.owner.equals(node.name) && field.desc.equals(ARRAY)) {
                    reads++;
                    context.stage(() -> method.instructions.insert(insn, new MethodInsnNode(
                        Opcodes.INVOKESTATIC, HOOKS, "poseBuffer", "([D)[D", false)));
                }
            }
        }
        if (reads == 0) {
            context.fail("no read of a double[] field");
            return;
        }
        context.note("a worker's own buffer at " + reads + " reads");
    });

    private SablePoseBuffer() {
    }
}
