package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/**
 * Imitates how MixinExtras applies other mods' {@code @WrapOperation}s: picks instructions before
 * the patches, and wraps those same instructions after them.
 */
public final class LateWraps {

    private final ClassNode node;
    private final List<Pick> picks = new ArrayList<>();

    /** {@code created} is the {@code new} of a constructor call, otherwise null. */
    private record Pick(MethodNode method, AbstractInsnNode insn, AbstractInsnNode created,
                        String types, boolean redirected) {
    }

    private LateWraps(ClassNode node) {
        this.node = node;
    }

    public static LateWraps pick(ClassNode node) {
        LateWraps wraps = new LateWraps(node);
        for (MethodNode method : node.methods) {
            Deque<AbstractInsnNode> created = new ArrayDeque<>();
            for (AbstractInsnNode insn : method.instructions) {
                if (insn.getOpcode() == Opcodes.NEW) {
                    created.push(insn);
                } else if (isConstructor(insn)) {
                    // In code from javac, constructor calls match the latest open new, but for
                    // this(..) and super(..).
                    if (!created.isEmpty() && ((TypeInsnNode) created.peek()).desc
                        .equals(((MethodInsnNode) insn).owner)) {
                        wraps.picks.add(new Pick(method, insn, created.pop(), types(insn),
                            false));
                    }
                } else if (types(insn) != null) {
                    wraps.picks.add(new Pick(method, insn, null, types(insn),
                        isRedirected(node, insn)));
                }
            }
        }
        return wraps;
    }

    public String problem() {
        for (Pick pick : this.picks) {
            String where = " in " + pick.method.name + pick.method.desc + " was " + pick.types;
            if (!pick.method.instructions.contains(pick.insn) || pick.created != null
                && !pick.method.instructions.contains(pick.created)) {
                return "an instruction is gone:" + where;
            }
            if (!pick.types.equals(types(pick.insn))) {
                return "an instruction has the types " + types(pick.insn) + ":" + where;
            }
            // @WrapOperation, @ModifyReceiver and @WrapWithCondition all go by the opcode.
            if (pick.redirected && pick.insn.getOpcode() == Opcodes.INVOKESTATIC) {
                return "a call of another mod's redirect became static:" + where;
            }
        }
        return null;
    }

    public int apply() {
        int wrapped = 0;
        for (Pick pick : this.picks) {
            boolean initializer = pick.method.name.startsWith("<");
            int opcode = pick.insn.getOpcode();
            // super.method() and stores to final fields work only where they are.
            if (pick.created == null && (opcode == Opcodes.INVOKESPECIAL
                || initializer && opcode != Opcodes.INVOKESTATIC
                && opcode != Opcodes.INVOKEINTERFACE)) {
                continue;
            }
            this.wrap(pick, "wrapOperation$" + wrapped++);
        }
        return wrapped;
    }

    private void wrap(Pick pick, String name) {
        if (pick.redirected) {
            this.wrapRedirected(pick, name);
            return;
        }
        Type result = Type.getReturnType(pick.types);
        MethodNode handler = new MethodNode(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, name, pick.types,
            null, null);
        if (pick.created != null) {
            handler.visitTypeInsn(Opcodes.NEW, result.getInternalName());
            handler.visitInsn(Opcodes.DUP);
        }
        int local = 0;
        for (Type argument : Type.getArgumentTypes(pick.types)) {
            handler.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), local);
            local += argument.getSize();
        }
        handler.instructions.add(pick.insn.clone(null));
        handler.visitInsn(result.getOpcode(Opcodes.IRETURN));
        handler.visitMaxs(local + 2, local);
        this.node.methods.add(handler);

        InsnList code = new InsnList();
        code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, this.node.name, name, pick.types,
            (this.node.access & Opcodes.ACC_INTERFACE) != 0));
        if (pick.created != null) {
            code.add(new InsnNode(Opcodes.DUP_X2));
            code.add(new InsnNode(Opcodes.POP));
            code.add(new InsnNode(Opcodes.POP));
            code.add(new InsnNode(Opcodes.POP));
            pick.method.instructions.set(pick.created, new InsnNode(Opcodes.ACONST_NULL));
        }
        pick.method.maxStack += 2;
        pick.method.instructions.insertBefore(pick.insn, code);
        pick.method.instructions.remove(pick.insn);
    }

    // As MixinExtras does: the redirect's receiver is left out only if the call is not static.
    private void wrapRedirected(Pick pick, String name) {
        boolean dropsReceiver = pick.insn.getOpcode() != Opcodes.INVOKESTATIC;
        Type[] current = Type.getArgumentTypes(((MethodInsnNode) pick.insn).desc);
        Type[] picked = Type.getArgumentTypes(pick.types);
        Type[] original = Arrays.copyOfRange(picked, 1, picked.length);
        Type result = Type.getReturnType(pick.types);
        String desc = Type.getMethodDescriptor(result, original);
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, name,
            desc, null, null);
        handler.visitVarInsn(Opcodes.ALOAD, 0);
        int local = 1;
        for (Type argument : original) {
            handler.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), local);
            local += argument.getSize();
        }
        handler.instructions.add(pick.insn.clone(null));
        handler.visitInsn(result.getOpcode(Opcodes.IRETURN));
        handler.visitMaxs(local + 2, local);
        this.node.methods.add(handler);

        InsnList code = new InsnList();
        int[] locals = new int[current.length];
        for (int i = current.length - 1; i >= 0; i--) {
            locals[i] = pick.method.maxLocals;
            pick.method.maxLocals += current[i].getSize();
            code.add(new VarInsnNode(current[i].getOpcode(Opcodes.ISTORE), locals[i]));
        }
        if (dropsReceiver) {
            code.add(new InsnNode(Opcodes.POP));
        }
        code.add(new VarInsnNode(Opcodes.ALOAD, 0));
        for (int i = 0; i < original.length; i++) {
            code.add(new VarInsnNode(current[i].getOpcode(Opcodes.ILOAD), locals[i]));
        }
        code.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, this.node.name, name, desc,
            (this.node.access & Opcodes.ACC_INTERFACE) != 0));
        pick.method.instructions.insertBefore(pick.insn, code);
        pick.method.instructions.remove(pick.insn);
    }

    private static boolean isRedirected(ClassNode node, AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode call && call.getOpcode() != Opcodes.INVOKESTATIC
            && call.owner.equals(node.name) && call.name.startsWith("redirect$");
    }

    private static boolean isConstructor(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode call && call.name.equals("<init>");
    }

    // The descriptor of a handler: what the instruction takes, receiver first, and leaves.
    private static String types(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode call) {
            List<Type> arguments = new ArrayList<>(Arrays.asList(Type.getArgumentTypes(call.desc)));
            Type owner = Type.getObjectType(call.owner);
            if (isConstructor(insn)) {
                return Type.getMethodDescriptor(owner, arguments.toArray(Type[]::new));
            }
            if (call.getOpcode() != Opcodes.INVOKESTATIC) {
                arguments.add(0, owner);
            }
            return Type.getMethodDescriptor(Type.getReturnType(call.desc),
                arguments.toArray(Type[]::new));
        }
        if (insn instanceof FieldInsnNode field) {
            Type owner = Type.getObjectType(field.owner);
            Type type = Type.getType(field.desc);
            return switch (field.getOpcode()) {
                case Opcodes.GETFIELD -> Type.getMethodDescriptor(type, owner);
                case Opcodes.PUTFIELD -> Type.getMethodDescriptor(Type.VOID_TYPE, owner, type);
                case Opcodes.GETSTATIC -> Type.getMethodDescriptor(type);
                default -> Type.getMethodDescriptor(Type.VOID_TYPE, type);
            };
        }
        return null;
    }
}
