package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link PatchOp#synchronizeBetween}: makes each selected instance method a wrapper that calls
 * {@code before(this)}, then the original body as a private {@code synchronized} method, then
 * {@code after(this)}, even if the body throws. The hooks run outside the monitor, which a
 * synchronized method cannot do: its monitor is taken before its first instruction.
 */
final class SynchronizeBetween implements PatchOp {

    static final String PREFIX = "tessellate$";
    private static final String HOOK_DESC = "(Ljava/lang/Object;)V";

    private final MethodQuery methods;
    private final Sym before;
    private final Sym after;
    private final Expect expect;

    SynchronizeBetween(MethodQuery methods, Sym before, Sym after, Expect expect) {
        this.methods = methods;
        this.before = before;
        this.after = after;
        this.expect = expect;
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef enter = context.resolve(this.before);
        MemberRef exit = context.resolve(this.after);
        String problem = problemWithTarget(node, enter, exit);
        if (problem != null) {
            context.fail(this + ": " + problem);
            return;
        }
        List<MethodNode> selected = this.methods.select(node, context);
        if (!this.expect.accepts(selected.size())) {
            context.fail(this + ": expected " + this.expect + " method(s), found "
                + selected.size());
            return;
        }
        boolean expanded = Frames.expanded(node);
        for (MethodNode method : selected) {
            String inner = PREFIX + method.name;
            problem = problemWithMethod(node, method, inner, context);
            if (problem != null) {
                context.fail(this + ": " + problem);
                return;
            }
            context.stage(() -> wrap(node, method, inner, enter, exit, expanded));
            context.note("synchronized " + method.name + method.desc + " between "
                + enter.name() + " and " + exit.name());
        }
    }

    // Why the hooks or the class rule this patch out, or null.
    private static String problemWithTarget(ClassNode node, MemberRef enter, MemberRef exit) {
        for (MemberRef hook : List.of(enter, exit)) {
            if (hook.opcode() != Opcodes.INVOKESTATIC || !hook.desc().equals(HOOK_DESC)) {
                return "hook " + hook + " must be static and take only the receiver as an Object";
            }
        }
        if ((node.access & Opcodes.ACC_INTERFACE) != 0) {
            return "interface methods cannot be synchronized";
        }
        return null;
    }

    // Why the method cannot be wrapped as inner, or null; claims the instance monitor if it can.
    private static String problemWithMethod(ClassNode node, MethodNode method, String inner,
                                            PatchContext context) {
        int unwrappable = Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE;
        if ((method.access & unwrappable) != 0 || method.name.startsWith("<")) {
            return method.name + " is static, abstract, native or an initializer";
        }
        for (MethodNode other : node.methods) {
            if (other.name.equals(inner) && other.desc.equals(method.desc)) {
                return node.name + " already has " + inner;
            }
        }
        if (!context.lockOn(false)) {
            return method.name + " mixes static and instance methods in one patch; they would "
                + "lock different monitors";
        }
        return null;
    }

    private static void wrap(ClassNode node, MethodNode method, String inner, MemberRef enter,
                             MemberRef exit, boolean expanded) {
        String[] exceptions = method.exceptions.toArray(new String[0]);
        MethodNode wrapper = new MethodNode(Opcodes.ASM9,
            method.access & ~(Opcodes.ACC_SYNCHRONIZED | Opcodes.ACC_BRIDGE),
            method.name, method.desc, method.signature, exceptions);
        method.name = inner;
        method.access = method.access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)
            | Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNCHRONIZED;

        Type[] args = Type.getArgumentTypes(wrapper.desc);
        Type result = Type.getReturnType(wrapper.desc);
        LabelNode start = new LabelNode();
        LabelNode end = new LabelNode();
        LabelNode handler = new LabelNode();
        InsnList code = wrapper.instructions;

        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(enter.toInsn());
        code.add(start);
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        int slot = 1;
        for (Type arg : args) {
            code.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot));
            slot += arg.getSize();
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, node.name, inner, wrapper.desc, false));
        code.add(end);
        // The result, if any, stays on the stack under the receiver while exit runs.
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(exit.toInsn());
        code.add(new InsnNode(result.getOpcode(Opcodes.IRETURN)));

        code.add(handler);
        List<Object> locals = new ArrayList<>();
        locals.add(node.name);
        for (Type arg : args) {
            locals.add(Frames.value(arg));
        }
        Object[] stack = {"java/lang/Throwable"};
        code.add(new FrameNode(expanded ? Opcodes.F_NEW : Opcodes.F_FULL, locals.size(),
            locals.toArray(), stack.length, stack));
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        code.add(exit.toInsn());
        code.add(new InsnNode(Opcodes.ATHROW));
        wrapper.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, null));

        wrapper.maxLocals = slot;
        wrapper.maxStack = Math.max(slot, Math.max(result.getSize() + 1, 2));
        node.methods.add(node.methods.indexOf(method) + 1, wrapper);
    }

    @Override
    public String toString() {
        return "synchronize " + this.methods + " between " + this.before + " and " + this.after;
    }
}
