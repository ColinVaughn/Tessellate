package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

/**
 * A method or field reference as it appears in runtime bytecode, in the running game's namespace
 * (Mojang names on NeoForge and in development, intermediary names in Fabric production).
 */
public record MemberRef(int opcode, String owner, String name, String desc, boolean itf) {

    static MemberRef of(AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode method) {
            return new MemberRef(method.getOpcode(), method.owner, method.name, method.desc,
                method.itf);
        }
        if (insn instanceof FieldInsnNode field) {
            return new MemberRef(field.getOpcode(), field.owner, field.name, field.desc, false);
        }
        throw new IllegalArgumentException("not a member instruction: " + insn);
    }

    public boolean isMethod() {
        return this.opcode >= Opcodes.INVOKEVIRTUAL && this.opcode <= Opcodes.INVOKEINTERFACE;
    }

    public boolean isStatic() {
        return this.opcode == Opcodes.INVOKESTATIC || this.opcode == Opcodes.GETSTATIC
            || this.opcode == Opcodes.PUTSTATIC;
    }

    /**
     * True when the instruction is the same call. Owner and opcode must match too, so a
     * {@code super} or static call of the same name never matches an instance call.
     */
    public boolean matches(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode method && method.getOpcode() == this.opcode
            && method.owner.equals(this.owner) && method.name.equals(this.name)
            && method.desc.equals(this.desc);
    }

    /** True when a method handle, such as a method reference's, names this method. */
    public boolean matches(Handle handle) {
        return this.isMethod() && handle.getOwner().equals(this.owner)
            && handle.getName().equals(this.name) && handle.getDesc().equals(this.desc);
    }

    /** True when the instruction calls a method with this name and descriptor on any owner. */
    public boolean matchesIgnoringOwner(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode method && method.name.equals(this.name)
            && method.desc.equals(this.desc);
    }

    public Type[] argumentTypes() {
        return Type.getArgumentTypes(this.desc);
    }

    public Type returnType() {
        return Type.getReturnType(this.desc);
    }

    public MethodInsnNode toInsn() {
        return new MethodInsnNode(this.opcode, this.owner, this.name, this.desc, this.itf);
    }

    @Override
    public String toString() {
        return this.owner + "." + this.name + this.desc;
    }
}
