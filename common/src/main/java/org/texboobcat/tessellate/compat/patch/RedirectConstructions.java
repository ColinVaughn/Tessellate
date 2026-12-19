package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TableSwitchInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.AnalyzerException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * {@link PatchOp#redirectConstructions}: turns {@code new T(args)} into {@code factory(args)}.
 *
 * javac compiles {@code new T(a, b)} to {@code new T; dup; <a>; <b>; invokespecial
 * T.<init>(A, B)V}, leaving one initialized {@code T} on the stack. Removing the {@code new} and
 * {@code dup} and making the constructor call {@code invokestatic factory(A, B)R} leaves an
 * {@code R} there instead, so the code after it is unchanged. What can go wrong, and how each
 * case is refused rather than written out:
 *
 * - Pairing. The constructor call is found by data flow ({@link ConstructionFlow}), not by
 *   position, so {@code new T(new T())} pairs each {@code new} with its own call and both are
 *   rewritten. A {@code new} whose call cannot be found exactly once fails the patch.
 * - Stack shape. While the arguments are computed the two uninitialized entries sit under them.
 *   Removing them is only safe if nothing between touches them: no {@code dup} missing, no copy in
 *   a local, no stack shuffling reaching below the arguments. The data flow checks that too.
 * - Stack map frames. A frame inside the arguments (a ternary or switch expression in them) lists
 *   the two uninitialized entries under the arguments, naming the removed {@code new}. Mixin
 *   recomputes frames when it writes the class, but anything that reads the patched tree as it
 *   stands (a later transformer, the {@code -Dtessellate.patches.dump} output, the compatibility
 *   audit) sees them as they are, so the rewrite drops the two entries from each such frame
 *   ({@link ConstructionFrames}). A frame naming the object anywhere else (in dead code, in a
 *   local, after the call), or a frame right after the {@code dup}, fails the patch.
 * - Result type. Frames after the call may name {@code T} for the result, so {@code R} must be
 *   {@code T} or a subtype. A supertype is allowed only when the very next instruction consumes the
 *   result as that type (a field store, a return, a call taking it last, a {@code throw}, a cast
 *   the result fits, or {@code pop}), so it never reaches a frame. Subtypes are checked with
 *   Mixin's class hierarchy, which loads no classes; an unknown hierarchy is a mismatch.
 */
final class RedirectConstructions implements PatchOp {

    private final MethodQuery in;
    // Internal names; different releases may construct different classes at the same site.
    private final List<String> types;
    private final Sym factory;
    private final Expect expect;

    RedirectConstructions(MethodQuery in, List<String> types, Sym factory, Expect expect) {
        if (types.isEmpty()) {
            throw new IllegalArgumentException("no type to redirect constructions of");
        }
        this.in = in;
        this.types = types.stream().map(type -> type.replace('.', '/')).toList();
        this.factory = factory;
        this.expect = expect;
    }

    /** One {@code new T(args)} to rewrite, and the edit dropping it from frames. */
    private record Site(TypeInsnNode created, AbstractInsnNode dup, MethodInsnNode init,
                        Runnable frames) {
    }

    @Override
    public void stage(ClassNode node, PatchContext context) {
        MemberRef target = context.resolve(this.factory);
        String unfit = factoryProblem(target);
        if (unfit != null) {
            context.fail(this + ": " + unfit);
            return;
        }
        List<MethodNode> scope = this.in.select(node, context);
        if (scope.isEmpty() && this.expect.min() > 0) {
            context.fail(this + ": no method matches " + this.in);
            return;
        }
        int found = 0;
        for (MethodNode method : scope) {
            List<Site> sites = this.sites(node, method, target, context);
            if (sites == null) {
                return;
            }
            for (Site site : sites) {
                if (!claim(site, method, context)) {
                    return;
                }
                stageEdit(site, method, target, context);
            }
            found += sites.size();
        }
        if (!this.expect.accepts(found)) {
            context.fail(this + " in " + this.in + ": expected " + this.expect
                + " construction(s), found " + found);
        }
    }

    private static String factoryProblem(MemberRef factory) {
        if (factory.opcode() != Opcodes.INVOKESTATIC) {
            return "the factory must be a static method";
        }
        return factory.returnType().getSort() == Type.OBJECT ? null
            : "the factory must return an object";
    }

    // Constructions in the method using the factory's arguments, or null with the context failed.
    private List<Site> sites(ClassNode node, MethodNode method, MemberRef target,
                             PatchContext context) {
        List<TypeInsnNode> news = this.news(method);
        if (news.isEmpty()) {
            return List.of();
        }
        ConstructionFlow flow;
        try {
            flow = ConstructionFlow.analyze(node.name, method);
        } catch (AnalyzerException e) {
            context.fail(this + ": could not analyze " + method.name + ": " + e.getMessage());
            return null;
        }
        ConstructionFrames frames = ConstructionFrames.of(method);
        Joins joins = new Joins(method);
        String constructor = Type.getMethodDescriptor(Type.VOID_TYPE, target.argumentTypes());
        List<Site> sites = new ArrayList<>();
        for (TypeInsnNode created : news) {
            // Dead code never runs, so leaving it alone loses nothing.
            if (!flow.reachable(created)) {
                continue;
            }
            List<MethodInsnNode> inits = flow.constructors(created);
            if (inits.size() != 1) {
                context.fail(this + ": in " + method.name + ", found " + inits.size()
                    + " constructor calls for one new " + simple(created.desc) + "; expected 1");
                return null;
            }
            MethodInsnNode init = inits.get(0);
            if (!init.desc.equals(constructor)) {
                // Another constructor of the type; not what this op replaces.
                continue;
            }
            String problem = this.problem(method, flow, frames, joins, created, init, target);
            if (problem != null) {
                context.fail(this + ": in " + method.name + ", " + problem);
                return null;
            }
            sites.add(new Site(created, next(created), init, frames.removal(created)));
        }
        return sites;
    }

    private List<TypeInsnNode> news(MethodNode method) {
        List<TypeInsnNode> news = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn.getOpcode() == Opcodes.NEW
                && this.types.contains(((TypeInsnNode) insn).desc)) {
                news.add((TypeInsnNode) insn);
            }
        }
        return news;
    }

    // Why the construction can't be rewritten, or null if it can.
    private String problem(MethodNode method, ConstructionFlow flow, ConstructionFrames frames,
                           Joins joins, TypeInsnNode created, MethodInsnNode init,
                           MemberRef target) {
        String what = "new " + simple(created.desc) + init.desc;
        AbstractInsnNode dup = next(created);
        if (dup == null || dup.getOpcode() != Opcodes.DUP) {
            return what + " is not followed by dup, so its result is not kept the usual way";
        }
        if (!init.owner.equals(created.desc)) {
            return what + " is initialized as " + init.owner;
        }
        if (!flow.confined(created, dup, init)) {
            return "the uninitialized object of " + what + " is stored or moved before its "
                + "constructor runs";
        }
        String framed = frames.problem(created, dup, init, flow.depth(created), what,
            flow::reachable);
        if (framed != null) {
            return framed;
        }
        if (!fits(target.returnType(), Type.getObjectType(created.desc),
            consumer(method, joins, init))) {
            return "the factory returns " + target.returnType().getClassName()
                + ", which is not known to fit where " + what + " is used";
        }
        return null;
    }

    // The next instruction, skipping line numbers; null at a frame or label, where control flow
    // may join and the stack map's types would apply.
    private static AbstractInsnNode next(AbstractInsnNode insn) {
        AbstractInsnNode next = insn.getNext();
        while (next instanceof LineNumberNode) {
            next = next.getNext();
        }
        return next == null || next.getOpcode() < 0 ? null : next;
    }

    // Like next, but also steps over labels nothing can reach except by falling through, such as
    // the one javac puts before a line number when a call continues on the next line.
    private static AbstractInsnNode nextInFlow(Joins joins, AbstractInsnNode insn) {
        AbstractInsnNode next = insn.getNext();
        while (next instanceof LineNumberNode || next instanceof LabelNode) {
            if (next instanceof LabelNode label && joins.contains(label)) {
                return null;
            }
            next = next.getNext();
        }
        return next == null || next.getOpcode() < 0 ? null : next;
    }

    /**
     * Labels where control flow can arrive other than by falling through, plus try block bounds.
     * Found once per method, on first use: a scan per construction would make a method with
     * thousands of them quadratic.
     */
    private static final class Joins {
        private final MethodNode method;
        private Set<LabelNode> labels;

        Joins(MethodNode method) {
            this.method = method;
        }

        boolean contains(LabelNode label) {
            if (this.labels == null) {
                this.labels = find(this.method);
            }
            return this.labels.contains(label);
        }

        private static Set<LabelNode> find(MethodNode method) {
            Set<LabelNode> joins = Collections.newSetFromMap(new IdentityHashMap<>());
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof JumpInsnNode jump) {
                    joins.add(jump.label);
                } else if (insn instanceof TableSwitchInsnNode table) {
                    joins.add(table.dflt);
                    joins.addAll(table.labels);
                } else if (insn instanceof LookupSwitchInsnNode lookup) {
                    joins.add(lookup.dflt);
                    joins.addAll(lookup.labels);
                }
            }
            for (TryCatchBlockNode block : method.tryCatchBlocks) {
                joins.add(block.start);
                joins.add(block.end);
                joins.add(block.handler);
            }
            return joins;
        }
    }

    // The type the instruction right after the constructor call takes the new object as, or null
    // if unknown. A discarded object fits as anything.
    private static Type consumer(MethodNode method, Joins joins, MethodInsnNode init) {
        AbstractInsnNode next = nextInFlow(joins, init);
        if (next instanceof MethodInsnNode call) {
            return lastOperand(call);
        }
        if (next instanceof FieldInsnNode field) {
            return fieldOperand(field);
        }
        return next == null ? null : simpleOperand(method, next);
    }

    // A cast passes the verifier with anything, but must still succeed at run time, so the
    // result has to fit the cast's type, not just Object.
    private static Type simpleOperand(MethodNode method, AbstractInsnNode next) {
        return switch (next.getOpcode()) {
            case Opcodes.CHECKCAST -> Type.getObjectType(((TypeInsnNode) next).desc);
            case Opcodes.POP -> Type.getObjectType("java/lang/Object");
            case Opcodes.ATHROW -> Type.getObjectType("java/lang/Throwable");
            case Opcodes.ARETURN -> Type.getReturnType(method.desc);
            default -> null;
        };
    }

    // A field store takes the object as the field's type, a field read as the field's owner.
    private static Type fieldOperand(FieldInsnNode field) {
        return switch (field.getOpcode()) {
            case Opcodes.PUTFIELD, Opcodes.PUTSTATIC -> Type.getType(field.desc);
            case Opcodes.GETFIELD -> Type.getObjectType(field.owner);
            default -> null;
        };
    }

    // The top of the stack is a call's last argument, or its receiver if it takes none.
    private static Type lastOperand(MethodInsnNode call) {
        Type[] arguments = Type.getArgumentTypes(call.desc);
        if (arguments.length > 0) {
            return arguments[arguments.length - 1];
        }
        return call.getOpcode() == Opcodes.INVOKESTATIC ? null : Type.getObjectType(call.owner);
    }

    // T itself or a subtype fits wherever T did. A supertype fits only the immediate consumer;
    // an unknown hierarchy never counts as a fit, since a wrong guess fails verification.
    private static boolean fits(Type result, Type constructed, Type consumer) {
        if (result.equals(constructed) || subtype(result, constructed)) {
            return true;
        }
        return consumer != null && (consumer.equals(result)
            || "java/lang/Object".equals(consumer.getInternalName()) || subtype(result, consumer));
    }

    private static boolean subtype(Type sub, Type sup) {
        return sub.getSort() == Type.OBJECT && sup.getSort() == Type.OBJECT
            && Boolean.TRUE.equals(RedirectCalls.hierarchy.apply(sub.getInternalName(),
            sup.getInternalName()));
    }

    private boolean claim(Site site, MethodNode method, PatchContext context) {
        boolean free = context.claim(site.created());
        free &= context.claim(site.dup());
        free &= context.claim(site.init());
        if (!free) {
            context.fail(this + ": in " + method.name + ", new " + simple(site.created().desc)
                + " is already changed by another operation");
        }
        return free;
    }

    private void stageEdit(Site site, MethodNode method, MemberRef target, PatchContext context) {
        context.stage(() -> {
            site.frames().run();
            method.instructions.remove(site.created());
            method.instructions.remove(site.dup());
            method.instructions.set(site.init(), target.toInsn());
        });
        context.note("constructed " + simple(site.created().desc) + " in " + method.name + " with "
            + simple(target.owner()) + "." + target.name());
    }

    private static String simple(String internalName) {
        return internalName.substring(internalName.lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        List<String> names = this.types.stream().map(RedirectConstructions::simple).toList();
        return "redirect new " + String.join("|", names) + " -> " + this.factory;
    }
}
