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
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link PatchOp#guard}: starts each selected method with a call to a static hook that takes the
 * receiver (for an instance method) and the method's arguments, and returns at once when the hook
 * returns true. Typically the hook hands the call to another thread, which makes it again. The
 * method is {@code void}, or returns an object of its last argument's type: then that argument is
 * what a skipped call returns, and the hook fills it.
 */
final class GuardMethods implements PatchOp {

    private static final Type OBJECT = Type.getType(Object.class);

    private final MethodQuery methods;
    private final Sym hook;
    private final Expect expect;

    GuardMethods(MethodQuery methods, Sym hook, Expect expect) {
        this.methods = methods;
        this.hook = hook;
        this.expect = expect;
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef target = context.resolve(this.hook);
        if (target.opcode() != Opcodes.INVOKESTATIC
            || target.returnType().getSort() != Type.BOOLEAN) {
            context.fail(this + ": hook " + target + " must be static and return boolean");
            return;
        }
        List<MethodNode> selected = this.methods.select(node, context);
        if (!this.expect.accepts(selected.size())) {
            context.fail(this + ": expected " + this.expect + " method(s), found "
                + selected.size());
            return;
        }
        for (MethodNode method : selected) {
            String problem = problem(node, method, target);
            if (problem != null) {
                context.fail(this + ": " + method.name + method.desc + " " + problem);
                return;
            }
            context.stage(() -> guard(node.name, method, target));
            context.note("guarded " + method.name + method.desc + " with " + target.name());
        }
    }

    private static String problem(ClassNode node, MethodNode method, MemberRef hook) {
        if (Type.getReturnType(method.desc).getSort() != Type.VOID && !returnsLast(method)) {
            return "does not return void or its last argument's type";
        }
        return mismatch(node, method, hook);
    }

    /** Why a call of {@code hook} cannot start this method, or null if it can. */
    static String mismatch(ClassNode node, MethodNode method, MemberRef hook) {
        if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0
            || method.name.startsWith("<")) {
            return "is abstract, native or an initializer";
        }
        List<Type> expected = new ArrayList<>();
        if ((method.access & Opcodes.ACC_STATIC) == 0) {
            expected.add(Type.getObjectType(node.name));
        }
        expected.addAll(List.of(Type.getArgumentTypes(method.desc)));
        Type[] taken = hook.argumentTypes();
        if (taken.length != expected.size()) {
            return "takes " + expected.size() + " value(s) with the receiver; the hook takes "
                + taken.length;
        }
        for (int i = 0; i < taken.length; i++) {
            Type want = expected.get(i);
            boolean widened = taken[i].equals(OBJECT)
                && (want.getSort() == Type.OBJECT || want.getSort() == Type.ARRAY);
            if (!taken[i].equals(want) && !widened) {
                return "passes " + want + " where the hook takes " + taken[i]
                    + " (only Object may stand in for a reference type)";
            }
        }
        return null;
    }

    private static boolean returnsLast(MethodNode method) {
        Type returned = Type.getReturnType(method.desc);
        Type[] arguments = Type.getArgumentTypes(method.desc);
        return returned.getSort() == Type.OBJECT && arguments.length > 0
            && arguments[arguments.length - 1].equals(returned);
    }

    private static void guard(String owner, MethodNode method, MemberRef hook) {
        InsnList head = new InsnList();
        int slot = loadArguments(method, head);
        LabelNode body = new LabelNode();
        head.add(hook.toInsn());
        head.add(new JumpInsnNode(Opcodes.IFEQ, body));
        if (returnsLast(method)) {
            head.add(new VarInsnNode(Opcodes.ALOAD, slot - 1));
            head.add(new InsnNode(Opcodes.ARETURN));
        } else {
            head.add(new InsnNode(Opcodes.RETURN));
        }
        head.add(body);
        // The jump target needs a frame; nothing has changed since entry. The nop keeps a frame
        // the original code may have on its first instruction at a different offset from this one.
        head.add(Frames.expanded(method) ? entryFrame(owner, method)
            : new FrameNode(Opcodes.F_SAME, 0, new Object[0], 0, new Object[0]));
        head.add(new InsnNode(Opcodes.NOP));
        method.instructions.insert(head);
        method.maxStack = Math.max(method.maxStack, Math.max(slot, 1));
    }

    /** Puts the receiver, if any, and the arguments on the stack. Returns how many slots they take. */
    static int loadArguments(MethodNode method, InsnList code) {
        int slot = 0;
        if ((method.access & Opcodes.ACC_STATIC) == 0) {
            code.add(new VarInsnNode(Opcodes.ALOAD, slot++));
        }
        for (Type arg : Type.getArgumentTypes(method.desc)) {
            code.add(new VarInsnNode(arg.getOpcode(Opcodes.ILOAD), slot));
            slot += arg.getSize();
        }
        return slot;
    }

    static FrameNode entryFrame(String owner, MethodNode method) {
        List<Object> locals = new ArrayList<>();
        if ((method.access & Opcodes.ACC_STATIC) == 0) {
            // The receiver of a method that is not a constructor is already initialized.
            locals.add(owner);
        }
        for (Type arg : Type.getArgumentTypes(method.desc)) {
            locals.add(Frames.value(arg));
        }
        return new FrameNode(Opcodes.F_NEW, locals.size(), locals.toArray(), 0, new Object[0]);
    }

    @Override
    public String toString() {
        return "guard " + this.methods + " with " + this.hook;
    }
}
