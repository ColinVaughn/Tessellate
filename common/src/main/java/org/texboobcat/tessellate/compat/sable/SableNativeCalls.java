package org.texboobcat.tessellate.compat.sable;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.MethodNode;
import org.texboobcat.tessellate.compat.patch.PatchOp;

import java.util.List;

/**
 * Makes the native methods of {@code Rapier3D} synchronized. Before Sable 2.0 the physics library
 * keeps the scenes of all levels in one place without a lock. Since 2.0 each scene has two, and
 * some methods, such as for impulses and joints, take them in one order and others, such as for
 * new sub-levels, boxes and ropes, in the other. Two threads would then wait for each other.
 *
 * Not {@code step}: its collision callbacks can wait for a region, whose worker would wait for
 * this lock. Workers are kept out of the library during it by {@link SableHooks#enterPhysicsStep},
 * {@link SableVelocities} and {@link SableHooks#handleAdded}. The other methods never wait for
 * anything.
 */
final class SableNativeCalls {

    private static final String STEP = "step";
    private static final String STEP_BY_ID = "(ID)V";
    private static final String STEP_BY_HANDLE = "(JD)V";

    static final PatchOp OP = PatchOp.custom("one native call at a time", (node, context) -> {
        List<MethodNode> natives = node.methods.stream()
            .filter(method -> (method.access & Opcodes.ACC_NATIVE) != 0).toList();
        List<String> steps = natives.stream().filter(method -> method.name.equals(STEP))
            .map(method -> method.desc).toList();
        if (!steps.equals(List.of(STEP_BY_ID)) && !steps.equals(List.of(STEP_BY_HANDLE))) {
            context.fail("expected one native step" + STEP_BY_ID + " or " + STEP_BY_HANDLE
                + ", found " + steps);
            return;
        }
        for (MethodNode method : natives) {
            if ((method.access & Opcodes.ACC_STATIC) == 0) {
                context.fail(method.name + method.desc + " is not static, so it would lock an "
                    + "object of its own");
                return;
            }
            if (!method.name.equals(STEP)) {
                context.stage(() -> method.access |= Opcodes.ACC_SYNCHRONIZED);
            }
        }
        context.note("synchronized " + (natives.size() - 1) + " native methods");
    });

    private SableNativeCalls() {
    }
}
