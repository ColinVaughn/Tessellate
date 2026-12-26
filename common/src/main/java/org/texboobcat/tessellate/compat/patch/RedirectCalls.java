package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.service.ServiceNotAvailableError;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

/**
 * {@link PatchOp#redirectCalls}: turns matching calls into calls of a static hook with the same
 * stack.
 *
 * Calls are edited in place. MixinExtras applies other mods' {@code @WrapOperation},
 * {@code @WrapWithCondition} and {@code @ModifyExpressionValue} after the patches, to instructions
 * it picked before them: replacing one it holds cuts the method's instruction list, and a call
 * taking other types than the original fails its handler checks.
 */
final class RedirectCalls implements PatchOp {

    // (sub, super) internal names -> is subtype, or null if unknown, which every caller treats as
    // "no". Uses Mixin's ClassInfo, which loads no classes. Replaced in tests and by the audit.
    static BiFunction<String, String, Boolean> hierarchy = RedirectCalls::mixinHierarchy;

    private final MethodQuery in;
    private final List<Call> calls;
    private final Sym hook;
    private final Expect expect;

    /** A call to redirect: one named by a symbol table, or a method of the patched mod's own. */
    sealed interface Call {

        MemberRef resolve(PatchContext context, MemberRef hook);

        record Symbol(Sym sym) implements Call {
            @Override
            public MemberRef resolve(PatchContext context, MemberRef hook) {
                return context.resolve(this.sym);
            }

            @Override
            public String toString() {
                return this.sym.toString();
            }
        }

        // No symbol table can name the mod's methods (see CallKind); the descriptor comes from
        // the hook, which is already remapped for this loader.
        record ModMethod(CallKind kind, String owner, String name) implements Call {
            @Override
            public MemberRef resolve(PatchContext context, MemberRef hook) {
                MemberRef call = this.kind.call(this.owner.replace('.', '/'), this.name, hook);
                if (call == null) {
                    context.fail("redirect " + this + ": the hook must take the receiver first");
                }
                return call;
            }

            @Override
            public String toString() {
                return this.owner.substring(this.owner.lastIndexOf('.') + 1) + "." + this.name;
            }
        }
    }

    RedirectCalls(MethodQuery in, List<Call> calls, Sym hook, Expect expect) {
        this.in = in;
        this.calls = calls;
        this.hook = hook;
        this.expect = expect;
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef target = context.resolve(this.hook);
        List<MemberRef> originals = this.originals(target, context);
        if (originals == null) {
            return;
        }
        List<MethodNode> scope = this.in.select(node, context);
        if (scope.isEmpty() && this.expect.min() > 0) {
            context.fail("redirect " + this.calls + ": no method matches " + this.in);
            return;
        }
        int found = 0;
        for (MethodNode method : scope) {
            found += stageMethod(node, method, originals, target, context);
        }
        if (!this.expect.accepts(found)) {
            context.fail("redirect " + this.calls + " in " + this.in + ": expected " + this.expect
                + " call(s), found " + found);
            return;
        }
        String missed = this.unreachable(node, scope, originals, context);
        if (missed != null) {
            context.fail("redirect " + this.calls + ": " + missed);
        }
    }

    // A call this op would leave in place while reporting success, or null. A method reference
    // makes the call from a class the JDK generates; a lambda body is skipped as synthetic unless
    // the query includes those. Lambdas another mod's mixin merged in are that mod's business.
    private String unreachable(ClassNode node, List<MethodNode> scope, List<MemberRef> originals,
                               PatchContext context) {
        String reference = methodReference(scope, originals);
        return reference != null ? reference
            : this.unselectedLambda(node, scope, originals, context);
    }

    private static String methodReference(List<MethodNode> scope, List<MemberRef> originals) {
        for (MethodNode method : scope) {
            for (AbstractInsnNode insn : method.instructions) {
                Handle handle = referenced(insn, originals);
                if (handle != null) {
                    return "a method reference to " + handle.getName() + " in " + method.name
                        + " cannot be redirected";
                }
            }
        }
        return null;
    }

    private String unselectedLambda(ClassNode node, List<MethodNode> scope,
                                    List<MemberRef> originals, PatchContext context) {
        Set<MethodNode> selected = Collections.newSetFromMap(new IdentityHashMap<>());
        selected.addAll(scope);
        for (MethodNode method : this.lambdas(node, scope, context)) {
            if (selected.contains(method)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                Handle handle = referenced(insn, originals);
                if (handle != null || matchesAny(originals, insn)) {
                    String called = handle != null ? handle.getName() : MemberRef.of(insn).name();
                    return "lambda body " + method.name + " calls " + called
                        + " but is not selected; use includingSynthetic()";
                }
            }
        }
        return null;
    }

    // The class's own lambda bodies the selected code can run: those the query selects with
    // synthetic methods included, which for a named query are none, and every one an
    // invokedynamic in the selected methods or in those lambdas names.
    private Collection<MethodNode> lambdas(ClassNode node, List<MethodNode> scope,
                                           PatchContext context) {
        Map<String, MethodNode> own = ownLambdas(node);
        Set<MethodNode> found = Collections.newSetFromMap(new IdentityHashMap<>());
        if (own.isEmpty()) {
            return found;
        }
        for (MethodNode method : this.in.includingSynthetic().select(node, context)) {
            if (isOwnLambda(method)) {
                found.add(method);
            }
        }
        Deque<MethodNode> work = new ArrayDeque<>(scope);
        work.addAll(found);
        while (!work.isEmpty()) {
            for (MethodNode body : lambdasNamedIn(work.pop(), node.name, own)) {
                if (found.add(body)) {
                    work.push(body);
                }
            }
        }
        return found;
    }

    private static Map<String, MethodNode> ownLambdas(ClassNode node) {
        Map<String, MethodNode> own = new HashMap<>();
        for (MethodNode method : node.methods) {
            if (isOwnLambda(method)) {
                own.put(method.name + method.desc, method);
            }
        }
        return own;
    }

    private static List<MethodNode> lambdasNamedIn(MethodNode method, String owner,
                                                   Map<String, MethodNode> own) {
        List<MethodNode> named = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof InvokeDynamicInsnNode indy) {
                for (Object arg : indy.bsmArgs) {
                    if (arg instanceof Handle handle && handle.getOwner().equals(owner)
                        && own.containsKey(handle.getName() + handle.getDesc())) {
                        named.add(own.get(handle.getName() + handle.getDesc()));
                    }
                }
            }
        }
        return named;
    }

    // The method handle among an invokedynamic's arguments that names one of the calls, or null.
    private static Handle referenced(AbstractInsnNode insn, List<MemberRef> originals) {
        if (!(insn instanceof InvokeDynamicInsnNode indy)) {
            return null;
        }
        for (Object arg : indy.bsmArgs) {
            if (arg instanceof Handle handle
                && originals.stream().anyMatch(original -> original.matches(handle))) {
                return handle;
            }
        }
        return null;
    }

    private static boolean isOwnLambda(MethodNode method) {
        return method.name.startsWith("lambda$") && !InjectorCheck.isMixinMerged(method);
    }

    private static boolean matchesAny(List<MemberRef> originals, AbstractInsnNode insn) {
        return originals.stream().anyMatch(original -> original.matches(insn));
    }

    // Null if the hook can't replace one of the calls; the context is already failed.
    private List<MemberRef> originals(MemberRef target, PatchContext context) {
        if (target.opcode() != Opcodes.INVOKESTATIC) {
            context.fail("redirect hook " + this.hook + " must be a static method");
            return null;
        }
        List<MemberRef> originals = new ArrayList<>();
        for (Call call : this.calls) {
            MemberRef original = call.resolve(context, target);
            if (original == null) {
                return null;
            }
            String mismatch = mismatch(original, target);
            if (mismatch != null) {
                context.fail("redirect " + call + " -> " + this.hook + ": " + mismatch);
                return null;
            }
            originals.add(original);
        }
        return originals;
    }

    private static int stageMethod(ClassNode node, MethodNode method, List<MemberRef> originals,
                                   MemberRef target, PatchContext context) {
        int found = 0;
        for (AbstractInsnNode insn : method.instructions) {
            if (originals.stream().noneMatch(original -> original.matches(insn))) {
                continue;
            }
            if (!context.claim(insn)) {
                context.fail("redirect in " + method.name + ": a call to "
                    + MemberRef.of(insn).name() + " is already changed by another operation");
                return found;
            }
            found++;
            MemberRef replaced = MemberRef.of(insn);
            context.stage(() -> retarget((MethodInsnNode) insn, exact(node, replaced, target)));
            context.note("redirected " + replaced.name() + " in " + method.name + " to "
                + simpleOwner(target) + "." + target.name());
        }
        return found;
    }

    private static void retarget(MethodInsnNode insn, MemberRef target) {
        insn.setOpcode(target.opcode());
        insn.owner = target.owner();
        insn.name = target.name();
        insn.desc = target.desc();
        insn.itf = target.itf();
    }

    // The hook, or a bridge to it in the patched class if the hook widens the call's receiver.
    private static MemberRef exact(ClassNode node, MemberRef original, MemberRef hook) {
        List<Type> arguments = new ArrayList<>(Arrays.asList(original.argumentTypes()));
        if (!original.isStatic()) {
            arguments.add(0, Type.getObjectType(original.owner()));
        }
        String desc = Type.getMethodDescriptor(original.returnType(),
            arguments.toArray(Type[]::new));
        if (desc.equals(hook.desc())) {
            return hook;
        }
        String base = "tessellate$redirect$" + hook.name();
        String name = base;
        for (int i = 2; ; i++) {
            MethodNode existing = method(node, name, desc);
            if (existing == null) {
                node.methods.add(bridge(name, desc, hook));
                break;
            }
            if (calls(existing, hook)) {
                break;
            }
            name = base + "$" + i;
        }
        return new MemberRef(Opcodes.INVOKESTATIC, node.name, name, desc,
            (node.access & Opcodes.ACC_INTERFACE) != 0);
    }

    private static MethodNode method(ClassNode node, String name, String desc) {
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && method.desc.equals(desc)) {
                return method;
            }
        }
        return null;
    }

    private static boolean calls(MethodNode method, MemberRef hook) {
        for (AbstractInsnNode insn : method.instructions) {
            if (hook.matches(insn)) {
                return true;
            }
        }
        return false;
    }

    // Synthetic, so that method queries skip it.
    private static MethodNode bridge(String name, String desc, MemberRef hook) {
        MethodNode bridge = new MethodNode(
            Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, name, desc, null,
            null);
        int local = 0;
        for (Type argument : Type.getArgumentTypes(desc)) {
            bridge.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), local);
            local += argument.getSize();
        }
        bridge.instructions.add(hook.toInsn());
        Type result = Type.getReturnType(desc);
        bridge.visitInsn(result.getOpcode(Opcodes.IRETURN));
        bridge.visitMaxs(Math.max(local, result.getSize()), local);
        return bridge;
    }

    // Why the hook can't replace the call, or null if it can without changing the stack.
    static String mismatch(MemberRef original, MemberRef hook) {
        if (!original.isMethod()) {
            return "only method calls can be redirected";
        }
        if (original.opcode() == Opcodes.INVOKESPECIAL) {
            return "constructor and super calls cannot be redirected";
        }
        List<Type> expected = new ArrayList<>();
        if (!original.isStatic()) {
            expected.add(Type.getObjectType(original.owner()));
        }
        expected.addAll(Arrays.asList(original.argumentTypes()));
        Type[] actual = hook.argumentTypes();
        if (actual.length != expected.size()) {
            return "hook takes " + actual.length + " argument(s), the call needs "
                + expected.size();
        }
        for (int i = 0; i < actual.length; i++) {
            String misfit = argumentMisfit(actual[i], expected.get(i),
                i == 0 && !original.isStatic());
            if (misfit != null) {
                return "hook argument " + i + " " + misfit;
            }
        }
        if (!hook.returnType().equals(original.returnType())) {
            return "hook returns " + hook.returnType().getClassName() + ", the call returns "
                + original.returnType().getClassName();
        }
        return null;
    }

    // Why the hook's argument can't take what the call passes, or null if it can. The receiver may
    // be widened to a supertype (ServerLevel call -> Level hook). A non-supertype fails
    // verification when the class loads, which crashes the game, so the widening must be shown
    // to be safe: a hierarchy that can't tell is a mismatch, and the patch fails and is reported.
    private static String argumentMisfit(Type hookArgument, Type passed, boolean receiver) {
        if (hookArgument.equals(passed)) {
            return null;
        }
        String misfit = "is " + hookArgument.getClassName() + ", the call passes "
            + passed.getClassName();
        if (!receiver || hookArgument.getSort() != Type.OBJECT) {
            return misfit;
        }
        if ("java/lang/Object".equals(hookArgument.getInternalName())) {
            return null;
        }
        Boolean subtype = hierarchy.apply(passed.getInternalName(),
            hookArgument.getInternalName());
        if (subtype == null) {
            return misfit + ", and the class hierarchy could not be read to show that it is a "
                + "supertype";
        }
        return subtype ? null : misfit;
    }

    // Not hasSuperClass(sup, traversal, true): Mixin ignores its includeInterfaces flag, so it
    // never finds an interface. findSuperClass honours the flag but never finds Object.
    static Boolean mixinHierarchy(String sub, String sup) {
        if ("java/lang/Object".equals(sup)) {
            return true;
        }
        try {
            ClassInfo info = ClassInfo.forName(sub);
            return info == null ? null
                : info.findSuperClass(sup, ClassInfo.Traversal.ALL, true) != null;
        } catch (RuntimeException | LinkageError | ServiceNotAvailableError e) {
            // Mixin can't look the class up here (no Mixin environment). JDK classes usually
            // resolve even then; a class that doesn't is an unknown hierarchy.
            return null;
        }
    }

    private static String simpleOwner(MemberRef ref) {
        return ref.owner().substring(ref.owner().lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        return "redirect " + this.calls + " -> " + this.hook;
    }
}
