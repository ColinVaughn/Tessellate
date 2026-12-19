package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.util.Arrays;

/**
 * How the patched mod calls one of its own methods, for
 * {@link PatchOp#redirectModCalls(MethodQuery, CallKind, String, String, Sym, Expect)}. The mod
 * isn't on Tessellate's compile classpath, so the call's descriptor is taken from the hook's.
 */
public enum CallKind {

    /** An instance method of a class ({@code invokevirtual}); the hook takes the receiver first. */
    VIRTUAL(Opcodes.INVOKEVIRTUAL, true),
    /** An interface method ({@code invokeinterface}); the hook takes the receiver first. */
    INTERFACE(Opcodes.INVOKEINTERFACE, true),
    /**
     * A static method of a class or an interface ({@code invokestatic}). The hook's descriptor is
     * the method's, exactly.
     */
    STATIC(Opcodes.INVOKESTATIC, false);

    private final int opcode;
    private final boolean receiver;

    CallKind(int opcode, boolean receiver) {
        this.opcode = opcode;
        this.receiver = receiver;
    }

    /**
     * The call as it appears in the mod's bytecode, or null if the hook cannot describe it (an
     * instance call needs a hook that takes the receiver).
     */
    MemberRef call(String owner, String name, MemberRef hook) {
        if (!this.receiver) {
            // An interface's static methods are called with itf set; MemberRef.matches ignores it.
            return new MemberRef(this.opcode, owner, name, hook.desc(), false);
        }
        Type[] arguments = hook.argumentTypes();
        if (arguments.length == 0) {
            return null;
        }
        String desc = Type.getMethodDescriptor(hook.returnType(),
            Arrays.copyOfRange(arguments, 1, arguments.length));
        return new MemberRef(this.opcode, owner, name, desc, this == INTERFACE);
    }
}
