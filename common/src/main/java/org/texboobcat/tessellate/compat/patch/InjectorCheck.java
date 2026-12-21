package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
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
 */
final class InjectorCheck {

    private static final String[] INJECTOR_PACKAGES = {
        "Lorg/spongepowered/asm/mixin/injection/",
        "Lcom/llamalad7/mixinextras/injector/"
    };
    private static final String MIXIN_MERGED =
        "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    private InjectorCheck() {
    }

    static boolean isMixinMerged(MethodNode method) {
        return method.visibleAnnotations != null && method.visibleAnnotations.stream()
            .anyMatch(annotation -> MIXIN_MERGED.equals(annotation.desc));
    }

    /** Names of the mixin's handlers that the target class never calls. */
    static List<String> missing(ClassNode target, ClassNode mixin) {
        Set<String> merged = mergedFrom(target, mixin.name.replace('/', '.'));
        Set<String> called = new HashSet<>();
        for (MethodNode method : target.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(target.name)
                    && merged.contains(call.name)) {
                    called.add(call.name);
                }
            }
        }
        List<String> missing = new ArrayList<>();
        for (MethodNode handler : mixin.methods) {
            if (!isInjector(handler)) {
                continue;
            }
            boolean injected = called.stream().anyMatch(name -> name.equals(handler.name)
                || name.endsWith("$" + handler.name));
            if (!injected) {
                missing.add(handler.name);
            }
        }
        return missing;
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
     * One mixin's handlers across its targets, which Mixin hands to {@code postApply} one at a
     * time as each loads. A handler may be written for one target or for several, and nothing in
     * the mixin says which, so one that injected into any target counts as injected and one that
     * injected into none is a miss. That is known only once every target has loaded; until then
     * the mixin is pending. The price: a handler meant for every target that misses only some of
     * them is not reported. Where that matters, give each target a mixin of its own.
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
