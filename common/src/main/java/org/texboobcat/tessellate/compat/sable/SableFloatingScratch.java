package org.texboobcat.tessellate.compat.sable;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.texboobcat.tessellate.compat.patch.PatchOp;

/**
 * Passes every read of the static matrix and vector in {@code FloatingBlockData.addData} through
 * {@link SableHooks#scratchMatrix} and {@link SableHooks#scratchVector}. All sub-levels and
 * contraptions add up their floating blocks in those two.
 */
final class SableFloatingScratch {

    private static final String MATRIX = "Lorg/joml/Matrix3d;";
    private static final String VECTOR = "Lorg/joml/Vector3d;";
    private static final String HOOKS = "org/texboobcat/tessellate/compat/sable/SableHooks";

    static final PatchOp OP = PatchOp.custom("scratch values per worker", (node, context) -> {
        int matrices = 0;
        int vectors = 0;
        for (MethodNode method : node.methods) {
            if (!method.name.equals("addData")) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn.getOpcode() != Opcodes.GETSTATIC
                    || !(insn instanceof FieldInsnNode field) || !field.owner.equals(node.name)) {
                    continue;
                }
                String hook;
                if (field.desc.equals(MATRIX)) {
                    hook = "scratchMatrix";
                    matrices++;
                } else if (field.desc.equals(VECTOR)) {
                    hook = "scratchVector";
                    vectors++;
                } else {
                    continue;
                }
                context.stage(() -> method.instructions.insert(insn, new MethodInsnNode(
                    Opcodes.INVOKESTATIC, HOOKS, hook, "(" + field.desc + ")" + field.desc,
                    false)));
            }
        }
        if (matrices == 0 || vectors == 0) {
            context.fail("addData does not read a static matrix and vector");
            return;
        }
        context.note("a worker's own matrix and vector at " + (matrices + vectors) + " reads");
    });

    private SableFloatingScratch() {
    }
}
