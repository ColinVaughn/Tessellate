package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link PatchOp#callOnEntry} and {@link PatchOp#callOnReturn}: calls a static hook with the
 * receiver when each selected instance method starts, or when it returns normally.
 */
final class CallHook implements PatchOp {

    private static final String HOOK_DESC = "(Ljava/lang/Object;)V";

    private final MethodQuery methods;
    private final Sym hook;
    private final boolean onEntry;
    private final Expect expect;

    CallHook(MethodQuery methods, Sym hook, boolean onEntry, Expect expect) {
        this.methods = methods;
        this.hook = hook;
        this.onEntry = onEntry;
        this.expect = expect;
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef target = context.resolve(this.hook);
        if (target.opcode() != Opcodes.INVOKESTATIC || !target.desc().equals(HOOK_DESC)) {
            context.fail(this + ": hook " + target + " must be static and take only the receiver "
                + "as an Object");
            return;
        }
        List<MethodNode> selected = this.methods.select(node, context);
        if (!this.expect.accepts(selected.size())) {
            context.fail(this + ": expected " + this.expect + " method(s), found "
                + selected.size());
            return;
        }
        for (MethodNode method : selected) {
            String problem = problemWith(method);
            if (problem != null) {
                context.fail(this + ": " + method.name + method.desc + problem);
                return;
            }
            context.stage(() -> this.insert(method, target));
            context.note("called " + target.name() + (this.onEntry ? " on entry to "
                : " on return from ") + method.name + method.desc);
        }
    }

    @Nullable
    private String problemWith(MethodNode method) {
        int without = Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE;
        if ((method.access & without) != 0 || method.name.startsWith("<")) {
            return " is static, abstract, native or an initializer";
        }
        return !this.onEntry && Type.getReturnType(method.desc).getSort() != Type.VOID
            ? " does not return void" : null;
    }

    private void insert(MethodNode method, MemberRef target) {
        if (this.onEntry) {
            method.instructions.insert(call(target));
            method.maxStack = Math.max(method.maxStack, 1);
            return;
        }
        List<AbstractInsnNode> returns = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() == Opcodes.RETURN) {
                returns.add(insn);
            }
        }
        for (AbstractInsnNode insn : returns) {
            method.instructions.insertBefore(insn, call(target));
        }
        // A return may leave values on the stack.
        method.maxStack++;
    }

    private static InsnList call(MemberRef target) {
        InsnList code = new InsnList();
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(target.toInsn());
        return code;
    }

    @Override
    public String toString() {
        return "call " + this.hook + (this.onEntry ? " on entry to " : " on return from ")
            + this.methods;
    }
}
