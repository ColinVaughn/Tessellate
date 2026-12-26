package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * One step of a {@link ClassPatch}. An operation inspects the class, stages its edits on the
 * {@link PatchContext} and fails the context if the class does not look as expected.
 */
@FunctionalInterface
public interface PatchOp {

    void stage(ClassNode node, PatchContext context);

    /** Adds {@code synchronized} to the selected methods. */
    static PatchOp synchronize(MethodQuery methods, Expect expect) {
        return (node, context) -> {
            List<MethodNode> selected = methods.select(node, context);
            if (!expect.accepts(selected.size())) {
                context.fail("synchronize " + methods + ": expected " + expect + " method(s), found "
                    + selected.size());
                return;
            }
            if ((node.access & Opcodes.ACC_INTERFACE) != 0) {
                context.fail("synchronize " + methods + ": interface methods cannot be "
                    + "synchronized");
                return;
            }
            for (MethodNode method : selected) {
                // The JVM rejects a synchronized initializer when the class loads.
                if ((method.access & Opcodes.ACC_ABSTRACT) != 0 || method.name.startsWith("<")) {
                    context.fail("synchronize " + methods + ": " + method.name
                        + " is abstract or an initializer");
                    return;
                }
                if (!context.lockOn((method.access & Opcodes.ACC_STATIC) != 0)) {
                    context.fail("synchronize " + methods + ": " + method.name
                        + " mixes static and instance methods in one patch; they would lock "
                        + "different monitors");
                    return;
                }
                context.stage(() -> method.access |= Opcodes.ACC_SYNCHRONIZED);
                context.note("synchronized " + method.name + method.desc);
            }
        };
    }

    /**
     * Like {@link #synchronize}, for instance methods, but calls the static {@code before} before
     * the monitor is taken and {@code after} once it is let go, even if the method throws. Each
     * hook takes the receiver as an {@code Object}. The body moves to a private synchronized
     * method named {@code tessellate$<name>}, and a wrapper with the original name and access
     * calls the hooks around it.
     */
    static PatchOp synchronizeBetween(MethodQuery methods, Sym before, Sym after, Expect expect) {
        return new SynchronizeBetween(methods, before, after, expect);
    }

    /**
     * Calls the static {@code hook} with the receiver, as an {@code Object}, when each selected
     * instance method starts.
     */
    static PatchOp callOnEntry(MethodQuery methods, Sym hook, Expect expect) {
        return new CallHook(methods, hook, true, expect);
    }

    /**
     * As {@link #callOnEntry}, when each selected {@code void} method returns, and not when it
     * throws.
     */
    static PatchOp callOnReturn(MethodQuery methods, Sym hook, Expect expect) {
        return new CallHook(methods, hook, false, expect);
    }

    /**
     * Starts each selected {@code void} method with a call to the static {@code hook}, returning at
     * once if it returns true. The hook takes the receiver (for an instance method) and the
     * method's arguments; {@code Object} may stand in for any reference type, so the mod's own
     * types never need naming.
     */
    static PatchOp guard(MethodQuery methods, Sym hook, Expect expect) {
        return new GuardMethods(methods, hook, expect);
    }

    /**
     * Lets a hook answer for methods that return an object. It takes the receiver, for an instance
     * method, and the arguments, as for {@link #guard}, and returns {@code Object[]}: null to let
     * the method run, or an array with the value to return instead, which may be null.
     */
    static PatchOp answer(MethodQuery methods, Sym hook, Expect expect) {
        return new AnswerMethods(methods, hook, expect);
    }

    /**
     * Replaces calls to any of {@code calls} inside the selected methods with a static call to
     * {@code hook}. The hook takes the call's receiver (for an instance call) followed by the
     * call's arguments, and returns the same type, so the stack is unchanged.
     */
    static PatchOp redirectCalls(MethodQuery in, List<Sym> calls, Sym hook, Expect expect) {
        return new RedirectCalls(in, calls.stream().<RedirectCalls.Call>map(
            RedirectCalls.Call.Symbol::new).toList(), hook, expect);
    }

    /**
     * Replaces calls to the patched mod's own instance method {@code owner.name} of a class
     * ({@code invokevirtual}) inside the selected methods with a static call to {@code hook}. The
     * call's descriptor is the hook's minus the receiver, and must match the mod's exactly. Same
     * as {@link #redirectModCalls(MethodQuery, CallKind, String, String, Sym, Expect)} with
     * {@link CallKind#VIRTUAL}.
     */
    static PatchOp redirectModCalls(MethodQuery in, String owner, String name, Sym hook,
                                    Expect expect) {
        return redirectModCalls(in, CallKind.VIRTUAL, owner, name, hook, expect);
    }

    /**
     * Replaces calls to the patched mod's own method {@code owner.name}, made as {@code kind},
     * inside the selected methods with a static call to {@code hook}. For an instance call the
     * hook takes the receiver (or a supertype of it, such as {@code Object}) followed by the
     * call's arguments; for a static call it takes the call's arguments. Either way the call's
     * descriptor is the hook's without the receiver and must match the mod's exactly, so the
     * mod's own types can appear only as the receiver.
     */
    static PatchOp redirectModCalls(MethodQuery in, CallKind kind, String owner, String name,
                                    Sym hook, Expect expect) {
        return new RedirectCalls(in, List.of(new RedirectCalls.Call.ModMethod(kind, owner, name)),
            hook, expect);
    }

    /**
     * Replaces each {@code new type(args)} inside the selected methods with a call to the static
     * {@code factory}, which takes the constructor's arguments and returns {@code type}, a subtype
     * of it, or a supertype the very next instruction takes the new object as: a field store, a
     * return, a call's last argument, a {@code throw}, a {@code pop}, or a cast the result fits.
     * A local variable store does not count. Only constructors whose arguments match the
     * factory's are replaced. Arguments may branch: the stack map frames inside them are
     * rewritten too. A construction this cannot rewrite safely, such as one with no {@code dup},
     * an ambiguous constructor call, or its uninitialized object in a local or in a frame outside
     * its arguments, fails the patch.
     *
     * {@code type} is matched by name as written, not remapped, so it must be a JDK class or
     * one of the patched mod's own, never a Minecraft class.
     */
    static PatchOp redirectConstructions(MethodQuery in, String type, Sym factory, Expect expect) {
        return new RedirectConstructions(in, List.of(type), factory, expect);
    }

    /**
     * As {@link #redirectConstructions(MethodQuery, String, Sym, Expect)}, for constructions of
     * any of {@code types}, counted together: for a value that different releases construct as
     * different classes.
     */
    static PatchOp redirectConstructions(MethodQuery in, List<String> types, Sym factory,
                                         Expect expect) {
        return new RedirectConstructions(in, types, factory, expect);
    }

    /**
     * A hand-written step. Stage every edit with {@link PatchContext#stage} and do all checks
     * while staging, so staged edits cannot throw and the patch stays all or nothing.
     */
    static PatchOp custom(String description, BiConsumer<ClassNode, PatchContext> step) {
        return new PatchOp() {
            @Override
            public void stage(ClassNode node, PatchContext context) {
                step.accept(node, context);
            }

            @Override
            public String toString() {
                return description;
            }
        };
    }
}
