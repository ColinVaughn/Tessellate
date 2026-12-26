package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.List;

/**
 * {@link PatchOp#answer}: starts each selected method, which returns an object, with a call to a
 * static hook that takes the same values as one of {@link GuardMethods}. The hook returns null to
 * let the method run, or an array whose first element is what the method returns instead.
 */
final class AnswerMethods implements PatchOp {

    private static final String ARRAY = "[Ljava/lang/Object;";

    private final MethodQuery methods;
    private final Sym hook;
    private final Expect expect;

    AnswerMethods(MethodQuery methods, Sym hook, Expect expect) {
        this.methods = methods;
        this.hook = hook;
        this.expect = expect;
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef target = context.resolve(this.hook);
        if (target.opcode() != Opcodes.INVOKESTATIC
            || !target.returnType().getDescriptor().equals(ARRAY)) {
            context.fail(this + ": hook " + target + " must be static and return Object[]");
            return;
        }
        List<MethodNode> selected = this.methods.select(node, context);
        if (!this.expect.accepts(selected.size())) {
            context.fail(this + ": expected " + this.expect + " method(s), found "
                + selected.size());
            return;
        }
        for (MethodNode method : selected) {
            String problem = Type.getReturnType(method.desc).getSort() != Type.OBJECT
                ? "does not return an object" : GuardMethods.mismatch(node, method, target);
            if (problem != null) {
                context.fail(this + ": " + method.name + method.desc + " " + problem);
                return;
            }
            context.stage(() -> answer(node.name, method, target));
            context.note("answered " + method.name + method.desc + " with " + target.name());
        }
    }

    private static void answer(String owner, MethodNode method, MemberRef hook) {
        InsnList head = new InsnList();
        int slots = GuardMethods.loadArguments(method, head);
        LabelNode body = new LabelNode();
        head.add(hook.toInsn());
        head.add(new InsnNode(Opcodes.DUP));
        head.add(new JumpInsnNode(Opcodes.IFNULL, body));
        head.add(new InsnNode(Opcodes.ICONST_0));
        head.add(new InsnNode(Opcodes.AALOAD));
        head.add(new TypeInsnNode(Opcodes.CHECKCAST,
            Type.getReturnType(method.desc).getInternalName()));
        head.add(new InsnNode(Opcodes.ARETURN));
        head.add(body);
        head.add(frame(owner, method));
        // Ends in an instruction, so that a frame of the original code keeps its own offset.
        head.add(new InsnNode(Opcodes.POP));
        method.instructions.insert(head);
        method.maxStack = Math.max(method.maxStack, Math.max(slots, 2));
    }

    private static FrameNode frame(String owner, MethodNode method) {
        if (!Frames.expanded(method)) {
            return new FrameNode(Opcodes.F_SAME1, 0, null, 1, new Object[] {ARRAY});
        }
        FrameNode entry = GuardMethods.entryFrame(owner, method);
        entry.stack = List.of(ARRAY);
        return entry;
    }

    @Override
    public String toString() {
        return "answer " + this.methods + " with " + this.hook;
    }
}
