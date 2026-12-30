package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds compat mixin injectors that did not inject; with {@code require = 0} Mixin skips them
 * silently.
 *
 * Mixin merges each handler into the target (marked {@code @MixinMerged}, usually renamed to end
 * in {@code $<handler name>}) and calls it from every injection point, so a merged handler the
 * target never calls did not inject. Only merged methods count, so a same-named target method or
 * another mixin's handler is not mistaken for it.
 *
 * {@code @WrapOperation} is the exception: MixinExtras wraps the calls only after every mixin has
 * been applied and checked here. It has injected if the calls or field reads it wraps are there, or
 * a call to another mixin's {@code @Redirect} of one, which MixinExtras wraps just the same.
 * Compat mixins target other mods, so the names in the annotation are those in the class.
 * {@code @WrapMethod} is applied as late, and has injected if all its methods are there.
 */
final class InjectorCheck {

    private static final String[] INJECTOR_PACKAGES = {
        "Lorg/spongepowered/asm/mixin/injection/",
        "Lcom/llamalad7/mixinextras/injector/"
    };
    private static final String WRAP_OPERATION =
        "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    // The prefix Mixin gives merged redirect handlers.
    private static final String REDIRECT = "redirect$";
    private static final String WRAP_METHOD =
        "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;";
    private static final String MIXIN_MERGED =
        "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private InjectorCheck() {
    }

    static boolean isMixinMerged(MethodNode method) {
        return method.visibleAnnotations != null && method.visibleAnnotations.stream()
            .anyMatch(annotation -> MIXIN_MERGED.equals(annotation.desc));
    }

    static List<String> missing(ClassNode target, ClassNode mixin) {
        Set<String> called = calledHandlers(target,
            mergedFrom(target, mixin.name.replace('/', '.')));
        List<String> missing = new ArrayList<>();
        for (MethodNode handler : mixin.methods) {
            if (isInjector(handler) && !hasInjected(target, handler, called)) {
                missing.add(handler.name);
            }
        }
        return missing;
    }

    private static Set<String> calledHandlers(ClassNode target, Set<String> merged) {
        Set<String> called = new HashSet<>();
        for (MethodNode method : target.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(target.name)
                    && merged.contains(call.name)) {
                    called.add(call.name);
                }
            }
        }
        return called;
    }

    private static boolean hasInjected(ClassNode target, MethodNode handler, Set<String> called) {
        AnnotationNode wrap = annotation(handler, WRAP_OPERATION);
        if (wrap != null) {
            return hasOperation(target, wrap);
        }
        AnnotationNode wrapMethod = annotation(handler, WRAP_METHOD);
        if (wrapMethod != null) {
            return hasEveryMethod(target, wrapMethod);
        }
        return called.stream().anyMatch(name -> name.equals(handler.name)
            || name.endsWith("$" + handler.name));
    }

    private static boolean hasOperation(ClassNode target, AnnotationNode wrap) {
        List<Operation> operations = new ArrayList<>();
        for (Object each : list(value(wrap, "at"))) {
            AnnotationNode at = (AnnotationNode) each;
            operations.add(new Operation(String.valueOf(value(at, "target")),
                value(at, "opcode") instanceof Integer opcode ? opcode : -1));
        }
        Set<String> merged = merged(target);
        for (MethodNode method : target.methods) {
            if (!isSelected(wrap, method)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (operations.stream().anyMatch(wrapped -> isOperation(insn, wrapped)
                        || isRedirected(insn, wrapped.name(), target, merged))) {
                    return true;
                }
            }
        }
        return false;
    }

    // An opcode of -1 matches both reads and writes of a field.
    private record Operation(String name, int opcode) {
    }

    private static boolean isOperation(AbstractInsnNode insn, Operation wrapped) {
        return insn instanceof MethodInsnNode call
                && matches(wrapped.name(), "L" + call.owner + ";" + call.name, call.desc)
            || insn instanceof FieldInsnNode field
                && (wrapped.opcode() < 0 || wrapped.opcode() == field.getOpcode())
                && wrapped.name().equals("L" + field.owner + ";" + field.name + ":" + field.desc);
    }

    // A redirect handler takes the receiver, the call's arguments and optionally those of the
    // enclosing method. A name without a descriptor only identifies the receiver.
    private static boolean isRedirected(AbstractInsnNode insn, String name, ClassNode target,
                                        Set<String> merged) {
        int arguments = name.indexOf('(');
        if (!(insn instanceof MethodInsnNode call) || !call.name.startsWith(REDIRECT)
            || !call.owner.equals(target.name) || !merged.contains(call.name + call.desc)) {
            return false;
        }
        String owner = name.substring(0, name.indexOf(';') + 1);
        if (arguments < 0) {
            return call.desc.startsWith("(" + owner);
        }
        int result = name.indexOf(')');
        String taken = name.substring(arguments + 1, result);
        return call.desc.endsWith(name.substring(result))
            && (call.desc.startsWith("(" + owner + taken) || call.desc.startsWith("(" + taken));
    }

    private static Set<String> merged(ClassNode target) {
        Set<String> merged = new HashSet<>();
        for (MethodNode method : target.methods) {
            if (isMixinMerged(method)) {
                merged.add(method.name + method.desc);
            }
        }
        return merged;
    }

    private static boolean hasEveryMethod(ClassNode target, AnnotationNode wrap) {
        return list(value(wrap, "method")).stream().allMatch(name -> target.methods.stream()
            .anyMatch(method -> matches((String) name, method.name, method.desc)));
    }

    private static boolean isSelected(AnnotationNode injector, MethodNode method) {
        return list(value(injector, "method")).stream()
            .anyMatch(name -> matches((String) name, method.name, method.desc));
    }

    // A selector may leave the descriptor out.
    private static boolean matches(String selector, String name, String descriptor) {
        return selector.equals(name) || selector.equals(name + descriptor);
    }

    private static List<?> list(Object value) {
        return value == null ? List.of() : value instanceof List<?> list ? list : List.of(value);
    }

    private static AnnotationNode annotation(MethodNode method, String descriptor) {
        return method.visibleAnnotations.stream()
            .filter(annotation -> descriptor.equals(annotation.desc)).findFirst().orElse(null);
    }

    private static Set<String> mergedFrom(ClassNode target, String mixinName) {
        Set<String> names = new HashSet<>();
        for (MethodNode method : target.methods) {
            if (method.visibleAnnotations == null) {
                continue;
            }
            for (AnnotationNode annotation : method.visibleAnnotations) {
                Object mixin = value(annotation, "mixin");
                if (MIXIN_MERGED.equals(annotation.desc) && mixin != null
                    && mixinName.equals(mixin.toString().replace('/', '.'))) {
                    names.add(method.name);
                }
            }
        }
        return names;
    }

    private static Object value(AnnotationNode annotation, String key) {
        if (annotation.values == null) {
            return null;
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) {
                return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    /**
     * One mixin's handlers across its targets, which Mixin hands to {@code postApply} one at a time
     * as each loads. A handler may be written for only some of the targets, so it counts as missing
     * only if it injected into none once all have loaded. A handler meant for every target that
     * misses some is therefore not reported; where that matters, give each target a mixin of its
     * own.
     */
    static final class Progress {
        private final Set<String> seen = new LinkedHashSet<>();
        private final Set<String> handlers = new LinkedHashSet<>();
        private final Set<String> injected = new HashSet<>();

        /**
         * Adds one target, {@code target} by binary name, and returns where the mixin stands.
         * {@code targets} is every target Mixin will apply it to.
         */
        synchronized Verdict add(String target, ClassNode targetClass, ClassNode mixin,
                                 Collection<String> targets) {
            this.seen.add(target);
            List<String> missingHere = hasInjectors(mixin) ? missing(targetClass, mixin)
                : List.of();
            for (MethodNode handler : mixin.methods) {
                if (isInjector(handler)) {
                    this.handlers.add(handler.name);
                    if (!missingHere.contains(handler.name)) {
                        this.injected.add(handler.name);
                    }
                }
            }
            List<String> missing = this.handlers.stream()
                .filter(handler -> !this.injected.contains(handler)).toList();
            List<String> waitingFor = targets.stream()
                .filter(name -> !this.seen.contains(name)).toList();
            return new Verdict(List.copyOf(this.seen), missing, waitingFor);
        }
    }

    /**
     * Where a mixin stands after the targets {@code seen}: handlers injected into none of them,
     * and targets not loaded yet.
     */
    record Verdict(List<String> seen, List<String> missing, List<String> waitingFor) {

        PatchRecord.Status status() {
            if (this.missing.isEmpty()) {
                return PatchRecord.Status.APPLIED;
            }
            return this.waitingFor.isEmpty() ? PatchRecord.Status.FAILED
                : PatchRecord.Status.PENDING;
        }
    }

    static boolean hasInjectors(ClassNode mixin) {
        return mixin.methods.stream().anyMatch(InjectorCheck::isInjector);
    }

    private static boolean isInjector(MethodNode method) {
        if (method.visibleAnnotations == null) {
            return false;
        }
        for (AnnotationNode annotation : method.visibleAnnotations) {
            for (String prefix : INJECTOR_PACKAGES) {
                if (annotation.desc.startsWith(prefix)) {
                    return true;
                }
            }
        }
        return false;
    }
}
