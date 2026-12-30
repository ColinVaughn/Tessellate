package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a compat mixin against a mod release's class files, as Mixin and MixinExtras will apply
 * it: its target classes are there, every {@code @Shadow} field is in the target (or added to it by
 * one of the mod's own mixins that applies first) with matching modifiers, every injector finds
 * its methods and at least one injection point, handler signatures fit, each {@code @Local} finds
 * exactly one local, and a final field the mixin writes is {@code @Mutable}.
 *
 * Only the Mixin features Tessellate's compat mixins use are modelled. Any other feature is
 * reported as a problem, so a mixin that uses one cannot pass the audit unchecked.
 */
final class MixinAudit {

    static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String UNIQUE = "Lorg/spongepowered/asm/mixin/Unique;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";
    private static final String WRAP_OPERATION =
        "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    private static final String WRAP_METHOD =
        "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;";
    private static final String LOCAL = "Lcom/llamalad7/mixinextras/sugar/Local;";
    private static final Type OPERATION =
        Type.getType("Lcom/llamalad7/mixinextras/injector/wrapoperation/Operation;");
    private static final Type CALLBACK_INFO =
        Type.getType("Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;");
    private static final Type CALLBACK_INFO_RETURNABLE =
        Type.getType("Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;");
    private static final String[] MIXIN_PACKAGES = {
        "Lorg/spongepowered/asm/mixin/", "Lcom/llamalad7/mixinextras/"
    };
    private static final Set<String> CLASS_ANNOTATIONS = Set.of(MIXIN, PSEUDO);
    private static final Set<String> MEMBER_ANNOTATIONS =
        Set.of(SHADOW, FINAL, MUTABLE, UNIQUE, INJECT, WRAP_OPERATION, WRAP_METHOD, COERCE);
    private static final Set<String> PARAMETER_ANNOTATIONS = Set.of(LOCAL, COERCE);
    private static final String SHADOW_PREFIX = "shadow$";
    private static final int DEFAULT_PRIORITY = 1000;
    // An @At target: Lowner;name, with the method descriptor optional.
    private static final Pattern MEMBER = Pattern.compile("L([^;]+);([^(;]+)(\\(.*)?");
    // A method selector: a name, with the descriptor optional.
    private static final Pattern SELECTOR = Pattern.compile("([\\w$<>]+)(\\(.*)?");

    /**
     * A mod release, as the audit sees it.
     *
     * @param classes          class files by internal name, nested jars' included
     * @param configPriorities the priority each of the release's mixin configs gives the mixin
     *                         classes it lists, by internal name
     */
    record Release(Map<String, byte[]> classes, Map<String, Integer> configPriorities) {
    }

    /** One way a mixin class sees a target: as the loader runs it, or with Mojang names. */
    private record Target(ClassNode node, ClassNode view, String runtimeName, boolean vanilla) {
    }

    private MixinAudit() {
    }

    /**
     * What stops the mixin from applying to the release as intended; empty if nothing does.
     *
     * @param named     the mixin as compiled, with Mojang names. Its annotation strings name
     *                  Minecraft members this way on every loader, so a target that is a
     *                  Minecraft class is checked against {@code vanilla} with this view.
     * @param runtime   the mixin as the loader runs it: for Fabric, from Tessellate's remapped
     *                  jar, whose descriptors use the names the release was built with
     * @param vanilla   Minecraft's class files by Mojang name, or null for a class it lacks
     * @param isSubtype whether the first internal name is a subtype of the second
     */
    static List<String> problems(ClassNode named, ClassNode runtime, Release release,
                                 Function<String, byte[]> vanilla,
                                 BiPredicate<String, String> isSubtype) {
        List<String> problems = new ArrayList<>();
        AnnotationNode mixin = annotation(runtime.visibleAnnotations, runtime.invisibleAnnotations,
            MIXIN);
        if (mixin == null) {
            problems.add(runtime.name + " is not a mixin");
            return problems;
        }
        unsupportedAnnotations(runtime, problems);
        keys(mixin, "@Mixin", Set.of("value", "targets", "priority", "remap"), problems);
        if (!problems.isEmpty()) {
            return problems;
        }
        int priority = intValue(mixin, "priority", DEFAULT_PRIORITY);
        List<String> runtimeTargets = targets(mixin);
        List<String> namedTargets = targets(annotation(named.visibleAnnotations,
            named.invisibleAnnotations, MIXIN));
        boolean hasMembers = runtime.methods.stream().anyMatch(MixinAudit::isInjector)
            || runtime.fields.stream().anyMatch(field -> has(field.visibleAnnotations,
                field.invisibleAnnotations, SHADOW))
            || runtime.methods.stream().anyMatch(method -> has(method.visibleAnnotations,
                method.invisibleAnnotations, SHADOW));
        for (int i = 0; i < runtimeTargets.size(); i++) {
            Target target = resolve(runtimeTargets.get(i), namedTargets.get(i), named, runtime,
                release, vanilla);
            if (target == null) {
                // An empty @Pseudo anchor needs none of its targets; Mixin skips a missing one.
                if (hasMembers) {
                    problems.add("target class " + runtimeTargets.get(i)
                        + " is not in the release");
                }
                continue;
            }
            shadows(target, runtime, priority, release, problems);
            injectors(target, runtime, priority, release, isSubtype, problems);
        }
        return problems;
    }

    // A target in the release is checked as the loader runs the mixin; a Minecraft class with the
    // mixin's Mojang names, since the release does not change it.
    private static Target resolve(String runtimeName, String namedName, ClassNode named,
                                  ClassNode runtime, Release release,
                                  Function<String, byte[]> vanilla) {
        byte[] bytes = release.classes().get(runtimeName);
        if (bytes != null) {
            return new Target(read(bytes), runtime, runtimeName, false);
        }
        byte[] minecraft = vanilla.apply(namedName);
        return minecraft == null ? null : new Target(read(minecraft), named, runtimeName, true);
    }

    private static void shadows(Target target, ClassNode runtime, int priority, Release release,
                                List<String> problems) {
        ClassNode view = target.view();
        for (FieldNode field : view.fields) {
            AnnotationNode shadow = annotation(field.visibleAnnotations, field.invisibleAnnotations,
                SHADOW);
            if (shadow == null) {
                continue;
            }
            keys(shadow, "@Shadow on " + field.name, Set.of("remap"), problems);
            String name = field.name.startsWith(SHADOW_PREFIX)
                ? field.name.substring(SHADOW_PREFIX.length()) : field.name;
            String where = "@Shadow " + name;
            FieldNode found = field(target.node(), name, field.desc);
            if (found == null && target.vanilla()) {
                // Another mixin of the mod adds it. Compare it as the loader runs both mixins.
                FieldNode ours = field(runtime, field.name, null);
                found = addedField(target.runtimeName(), name, ours == null ? field.desc
                    : ours.desc, priority, release, where, problems);
            }
            if (found == null) {
                problems.add(where + " " + field.desc + ": no such field in "
                    + target.runtimeName());
                continue;
            }
            boolean targetStatic = (found.access & Opcodes.ACC_STATIC) != 0;
            if (targetStatic != ((field.access & Opcodes.ACC_STATIC) != 0)) {
                problems.add(where + ": static does not match the target");
            }
            boolean targetFinal = (found.access & Opcodes.ACC_FINAL) != 0;
            boolean declaredFinal = has(field.visibleAnnotations, field.invisibleAnnotations,
                FINAL);
            if (targetFinal != declaredFinal) {
                problems.add(where + (targetFinal ? ": final in the target, but not @Final"
                    : ": @Final, but not final in the target"));
            }
            boolean mutable = has(field.visibleAnnotations, field.invisibleAnnotations, MUTABLE);
            if (targetFinal && !mutable && writes(view, field)) {
                problems.add(where + ": written, but final in the target and not @Mutable,"
                    + " so the write throws IllegalAccessError");
            }
        }
        for (MethodNode method : view.methods) {
            if (has(method.visibleAnnotations, method.invisibleAnnotations, SHADOW)) {
                keys(annotation(method.visibleAnnotations, method.invisibleAnnotations, SHADOW),
                    "@Shadow on " + method.name, Set.of("remap"), problems);
                String name = method.name.startsWith(SHADOW_PREFIX)
                    ? method.name.substring(SHADOW_PREFIX.length()) : method.name;
                MethodNode found = target.node().methods.stream()
                    .filter(m -> m.name.equals(name) && m.desc.equals(method.desc))
                    .findFirst().orElse(null);
                if (found == null) {
                    problems.add("@Shadow " + name + method.desc + ": no such method in "
                        + target.runtimeName());
                } else if (((found.access ^ method.access) & Opcodes.ACC_STATIC) != 0) {
                    problems.add("@Shadow " + name + method.desc + ": static does not match");
                }
            }
        }
    }

    // A field one of the release's own mixins adds to a Minecraft class. Mixin applies the
    // mixins on a class in priority order, so the mod's must come before this one.
    private static FieldNode addedField(String targetName, String name, String desc, int priority,
                                        Release release, String where, List<String> problems) {
        for (Map.Entry<String, byte[]> entry : release.classes().entrySet()) {
            ClassNode candidate = new ClassNode();
            new ClassReader(entry.getValue()).accept(candidate,
                ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            AnnotationNode mixin = annotation(candidate.visibleAnnotations,
                candidate.invisibleAnnotations, MIXIN);
            if (mixin == null || !targets(mixin).contains(targetName)) {
                continue;
            }
            FieldNode added = field(candidate, name, desc);
            if (added == null || has(added.visibleAnnotations, added.invisibleAnnotations,
                SHADOW)) {
                continue;
            }
            int theirs = intValue(mixin, "priority",
                release.configPriorities().getOrDefault(candidate.name, DEFAULT_PRIORITY));
            if (theirs >= priority) {
                problems.add(where + ": " + candidate.name + " adds it at priority " + theirs
                    + ", which does not apply before this mixin's " + priority);
            }
            return added;
        }
        return null;
    }

    // As addedField, for the methods a selector names.
    private static List<MethodNode> addedMethods(String targetName, String name, String desc,
                                                 int priority, Release release, String where,
                                                 List<String> problems) {
        List<MethodNode> methods = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : release.classes().entrySet()) {
            ClassNode candidate = new ClassNode();
            new ClassReader(entry.getValue()).accept(candidate, 0);
            AnnotationNode mixin = annotation(candidate.visibleAnnotations,
                candidate.invisibleAnnotations, MIXIN);
            if (mixin == null || !targets(mixin).contains(targetName)) {
                continue;
            }
            List<MethodNode> added = candidate.methods.stream()
                .filter(method -> method.name.equals(name) && (desc == null
                    || method.desc.equals(desc)) && !has(method.visibleAnnotations,
                    method.invisibleAnnotations, SHADOW)).toList();
            int theirs = intValue(mixin, "priority",
                release.configPriorities().getOrDefault(candidate.name, DEFAULT_PRIORITY));
            if (!added.isEmpty() && theirs >= priority) {
                problems.add(where + ": " + candidate.name + " adds it at priority " + theirs
                    + ", which does not apply before this mixin's " + priority);
            }
            methods.addAll(added);
        }
        return methods;
    }

    private static void injectors(Target target, ClassNode runtime, int priority, Release release,
                                  BiPredicate<String, String> isSubtype, List<String> problems) {
        for (MethodNode handler : target.view().methods) {
            AnnotationNode inject = annotation(handler.visibleAnnotations,
                handler.invisibleAnnotations, INJECT);
            AnnotationNode wrap = annotation(handler.visibleAnnotations,
                handler.invisibleAnnotations, WRAP_OPERATION);
            AnnotationNode wrapMethod = annotation(handler.visibleAnnotations,
                handler.invisibleAnnotations, WRAP_METHOD);
            if (inject == null && wrap == null && wrapMethod == null) {
                continue;
            }
            AnnotationNode injector = inject != null ? inject : wrap != null ? wrap : wrapMethod;
            String where = (inject != null ? "@Inject " : wrap != null ? "@WrapOperation "
                : "@WrapMethod ") + handler.name;
            keys(injector, where, inject != null
                ? Set.of("method", "at", "cancellable", "remap", "require")
                : wrap != null ? Set.of("method", "at", "remap", "require")
                : Set.of("method", "remap", "require"), problems);
            List<MethodNode> methods = new ArrayList<>();
            Set<MethodNode> added = new LinkedHashSet<>();
            for (String selector : strings(injector, "method")) {
                int before = methods.size();
                Matcher parsed = SELECTOR.matcher(selector);
                if (!parsed.matches()) {
                    problems.add(where + ": the audit does not model the selector " + selector);
                    continue;
                }
                for (MethodNode method : target.node().methods) {
                    if (method.name.equals(parsed.group(1)) && (parsed.group(2) == null
                        || method.desc.equals(parsed.group(2))) && !methods.contains(method)) {
                        methods.add(method);
                    }
                }
                if (wrapMethod != null && methods.size() == before) {
                    problems.add(where + ": no method " + selector + " in "
                        + target.runtimeName());
                }
                if (methods.isEmpty() && target.vanilla()) {
                    // Another mixin of the mod adds it. Compare it as the loader runs both mixins.
                    added.addAll(addedMethods(target.runtimeName(), parsed.group(1),
                        parsed.group(2), priority, release, where, problems));
                }
            }
            methods.addAll(added);
            if (methods.isEmpty()) {
                problems.add(where + ": no method " + strings(injector, "method") + " in "
                    + target.runtimeName());
                continue;
            }
            if (wrapMethod != null) {
                for (MethodNode method : methods) {
                    handler(handler, false, method, null, where, isSubtype, problems);
                }
                continue;
            }
            int points = 0;
            for (AnnotationNode at : annotations(injector, "at")) {
                int before = points;
                for (MethodNode method : methods) {
                    List<AbstractInsnNode> found = points(method, at, where, target, problems);
                    points += found.size();
                    // Handlers keep their place in the class when the mixin is remapped.
                    MethodNode checked = !added.contains(method) ? handler
                        : runtime.methods.get(target.view().methods.indexOf(handler));
                    for (AbstractInsnNode insn : found) {
                        handler(checked, inject != null, method, insn, where, isSubtype,
                            problems);
                    }
                }
                // Mixin allows some of several injection points to match nothing. With require = 0,
                // so do we.
                if (points == before && annotations(injector, "at").size() > 1
                    && intValue(injector, "require", 1) != 0) {
                    problems.add(where + ": nothing at " + value(at, "target"));
                }
            }
            int require = Math.max(1, intValue(injector, "require", 1));
            if (points < require) {
                problems.add(where + ": " + points + " injection points in "
                    + methods.stream().map(m -> m.name).toList() + ", needs " + require);
            }
        }
    }

    private static List<AbstractInsnNode> points(MethodNode method, AnnotationNode at, String where,
                                                 Target target, List<String> problems) {
        keys(at, where + " @At", "FIELD".equals(value(at, "value"))
            ? Set.of("value", "target", "ordinal", "remap", "opcode")
            : Set.of("value", "target", "ordinal", "remap"), problems);
        if (!target.vanilla() && Boolean.TRUE.equals(value(at, "remap"))) {
            problems.add(where
                + ": the audit does not model refmap lookups in another mod's class");
            return List.of();
        }
        String kind = String.valueOf(value(at, "value"));
        List<AbstractInsnNode> found = new ArrayList<>();
        switch (kind) {
            case "HEAD" -> {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn.getOpcode() >= 0) {
                        found.add(insn);
                        break;
                    }
                }
            }
            case "RETURN", "TAIL" -> {
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn.getOpcode() >= Opcodes.IRETURN && insn.getOpcode() <= Opcodes.RETURN) {
                        found.add(insn);
                    }
                }
                if ("TAIL".equals(kind) && found.size() > 1) {
                    found = List.of(found.get(found.size() - 1));
                }
            }
            case "INVOKE" -> {
                Matcher member = MEMBER.matcher(String.valueOf(value(at, "target")));
                if (!member.matches()) {
                    problems.add(where + ": the audit does not model the @At target "
                        + value(at, "target"));
                    return List.of();
                }
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof MethodInsnNode call && call.owner.equals(member.group(1))
                        && call.name.equals(member.group(2))
                        && (member.group(3) == null || call.desc.equals(member.group(3)))) {
                        found.add(insn);
                    }
                }
            }
            case "FIELD" -> {
                String field = String.valueOf(value(at, "target"));
                // Without an opcode, every read and write.
                int opcode = intValue(at, "opcode", -1);
                for (AbstractInsnNode insn : method.instructions) {
                    if (insn instanceof FieldInsnNode access
                        && (opcode < 0 || access.getOpcode() == opcode) && field.equals(
                            "L" + access.owner + ";" + access.name + ":" + access.desc)) {
                        found.add(insn);
                    }
                }
            }
            default -> {
                problems.add(where + ": the audit does not model @At(\"" + kind + "\")");
                return List.of();
            }
        }
        Object ordinal = value(at, "ordinal");
        if (ordinal instanceof Integer index && index >= 0) {
            return index < found.size() ? List.of(found.get(index)) : List.of();
        }
        return found;
    }

    // As Mixin checks a handler against each injection point: its arguments, its return type and
    // that a static target gets a static handler. Without an instruction, it wraps the whole method.
    private static void handler(MethodNode handler, boolean inject, MethodNode method,
                                AbstractInsnNode insn, String where,
                                BiPredicate<String, String> isSubtype, List<String> problems) {
        String at = " at " + method.name + method.desc;
        boolean targetStatic = (method.access & Opcodes.ACC_STATIC) != 0;
        boolean handlerStatic = (handler.access & Opcodes.ACC_STATIC) != 0;
        // Mixin's callback injector wants the same modifier; other injectors only refuse an
        // instance handler in a static method.
        if (inject || insn == null ? targetStatic != handlerStatic : targetStatic && !handlerStatic) {
            problems.add(where + (handlerStatic ? ": static, but its target" + at + " is not"
                : ": not static, but its target" + at + " is"));
        }
        Type[] params = Type.getArgumentTypes(handler.desc);
        int sugar = params.length;
        for (int i = 0; i < params.length; i++) {
            if (parameterAnnotation(handler, i, LOCAL) != null) {
                sugar = Math.min(sugar, i);
            } else if (sugar < params.length) {
                problems.add(where + ": a parameter follows a @Local; MixinExtras needs them last");
            }
        }
        List<Type> expected = new ArrayList<>();
        Type returns;
        if (inject) {
            // The target's arguments, all or none, then the callback.
            if (sugar > 1) {
                expected.addAll(List.of(Type.getArgumentTypes(method.desc)));
            }
            expected.add(Type.getReturnType(method.desc).getSort() == Type.VOID
                ? CALLBACK_INFO : CALLBACK_INFO_RETURNABLE);
            returns = Type.VOID_TYPE;
        } else if (insn == null) {
            expected.addAll(List.of(Type.getArgumentTypes(method.desc)));
            expected.add(OPERATION);
            returns = Type.getReturnType(method.desc);
        } else if (insn instanceof FieldInsnNode access) {
            int opcode = access.getOpcode();
            boolean writes = opcode == Opcodes.PUTFIELD || opcode == Opcodes.PUTSTATIC;
            if (opcode == Opcodes.GETFIELD || opcode == Opcodes.PUTFIELD) {
                expected.add(Type.getObjectType(access.owner));
            }
            if (writes) {
                expected.add(Type.getType(access.desc));
            }
            expected.add(OPERATION);
            returns = writes ? Type.VOID_TYPE : Type.getType(access.desc);
        } else {
            if (!(insn instanceof MethodInsnNode call)) {
                problems.add(where + ": wraps something other than a call or a field" + at);
                return;
            }
            if (call.getOpcode() != Opcodes.INVOKESTATIC) {
                expected.add(Type.getObjectType(call.owner));
            }
            expected.addAll(List.of(Type.getArgumentTypes(call.desc)));
            expected.add(OPERATION);
            returns = Type.getReturnType(call.desc);
        }
        List<Type> declared = List.of(params).subList(0, sugar);
        if (declared.size() != expected.size()) {
            problems.add(where + ": takes " + declared + " before its @Locals, but" + at
                + " needs " + expected);
        } else {
            for (int i = 0; i < declared.size(); i++) {
                if (!fits(declared.get(i), expected.get(i),
                    parameterAnnotation(handler, i, COERCE) != null, isSubtype)) {
                    problems.add(where + ": parameter " + i + " is " + declared.get(i)
                        + ", but" + at + " passes " + expected.get(i));
                }
            }
        }
        if (!fits(Type.getReturnType(handler.desc), returns, has(handler.visibleAnnotations,
            handler.invisibleAnnotations, COERCE), isSubtype)) {
            problems.add(where + ": returns " + Type.getReturnType(handler.desc) + ", but" + at
                + " needs " + returns);
        }
        for (int i = sugar; i < params.length; i++) {
            local(handler, i, params[i], method, insn, where, problems);
        }
    }

    private static boolean fits(Type declared, Type expected, boolean coerce,
                                BiPredicate<String, String> isSubtype) {
        if (declared.equals(expected)) {
            return true;
        }
        if (!coerce || expected.getSort() != Type.OBJECT && expected.getSort() != Type.ARRAY
            || declared.getSort() != Type.OBJECT) {
            return false;
        }
        return "java/lang/Object".equals(declared.getInternalName())
            || isSubtype.test(expected.getInternalName(), declared.getInternalName());
    }

    // MixinExtras finds an implicit @Local by type: exactly one local of that type must be in
    // scope at the injection point. With an ordinal, there must be that many and one more.
    private static void local(MethodNode handler, int index, Type type, MethodNode method,
                              AbstractInsnNode insn, String where, List<String> problems) {
        AnnotationNode local = parameterAnnotation(handler, index, LOCAL);
        keys(local, where + " @Local " + type.getClassName(), Set.of("ordinal"), problems);
        if (method.localVariables == null || method.localVariables.isEmpty()) {
            problems.add(where + ": " + method.name + " has no local variable table to find @Local "
                + type.getClassName() + " in");
            return;
        }
        int at = method.instructions.indexOf(insn);
        int first = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        List<String> matching = new ArrayList<>();
        for (LocalVariableNode variable : method.localVariables) {
            // The method's parameters count, as in MixinExtras; this does not.
            if (variable.index >= first && variable.desc.equals(type.getDescriptor())
                && method.instructions.indexOf(variable.start) <= at
                && at < method.instructions.indexOf(variable.end)) {
                matching.add(variable.name);
            }
        }
        int ordinal = intValue(local, "ordinal", -1);
        if (ordinal < 0 ? matching.size() != 1 : matching.size() <= ordinal) {
            problems.add(where + ": @Local " + type.getClassName()
                + (ordinal < 0 ? "" : " ordinal " + ordinal) + " needs "
                + (ordinal < 0 ? "exactly one local" : "more locals") + " of that type at "
                + method.name + ", found " + matching);
        }
    }

    private static boolean writes(ClassNode mixin, FieldNode field) {
        for (MethodNode method : mixin.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof FieldInsnNode put && put.owner.equals(mixin.name)
                    && put.name.equals(field.name)
                    && (put.getOpcode() == Opcodes.PUTFIELD
                        || put.getOpcode() == Opcodes.PUTSTATIC)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void unsupportedAnnotations(ClassNode mixin, List<String> problems) {
        Set<String> unsupported = new LinkedHashSet<>();
        collect(mixin.visibleAnnotations, CLASS_ANNOTATIONS, unsupported);
        collect(mixin.invisibleAnnotations, CLASS_ANNOTATIONS, unsupported);
        for (FieldNode field : mixin.fields) {
            collect(field.visibleAnnotations, MEMBER_ANNOTATIONS, unsupported);
            collect(field.invisibleAnnotations, MEMBER_ANNOTATIONS, unsupported);
        }
        for (MethodNode method : mixin.methods) {
            collect(method.visibleAnnotations, MEMBER_ANNOTATIONS, unsupported);
            collect(method.invisibleAnnotations, MEMBER_ANNOTATIONS, unsupported);
            for (List<AnnotationNode>[] parameters : List.of(
                nonNull(method.visibleParameterAnnotations),
                nonNull(method.invisibleParameterAnnotations))) {
                for (List<AnnotationNode> annotations : parameters) {
                    collect(annotations, PARAMETER_ANNOTATIONS, unsupported);
                }
            }
        }
        for (String desc : unsupported) {
            problems.add("the audit does not model " + desc);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<AnnotationNode>[] nonNull(List<AnnotationNode>[] annotations) {
        return annotations == null ? new List[0] : annotations;
    }

    private static void collect(List<AnnotationNode> annotations, Set<String> supported,
                                Set<String> unsupported) {
        if (annotations == null) {
            return;
        }
        for (AnnotationNode annotation : annotations) {
            for (String pkg : MIXIN_PACKAGES) {
                if (annotation.desc.startsWith(pkg) && !supported.contains(annotation.desc)) {
                    unsupported.add(annotation.desc);
                }
            }
        }
    }

    private static boolean isInjector(MethodNode method) {
        return has(method.visibleAnnotations, method.invisibleAnnotations, INJECT)
            || has(method.visibleAnnotations, method.invisibleAnnotations, WRAP_OPERATION)
            || has(method.visibleAnnotations, method.invisibleAnnotations, WRAP_METHOD);
    }

    // The @Mixin value classes, then its targets, in the order Mixin lists them.
    static List<String> targets(AnnotationNode mixin) {
        List<String> targets = new ArrayList<>();
        if (mixin == null) {
            return targets;
        }
        if (value(mixin, "value") instanceof List<?> types) {
            for (Object type : types) {
                targets.add(((Type) type).getInternalName());
            }
        }
        if (value(mixin, "targets") instanceof List<?> names) {
            for (Object name : names) {
                targets.add(String.valueOf(name).replace('.', '/'));
            }
        }
        return targets;
    }

    private static FieldNode field(ClassNode owner, String name, String desc) {
        return owner.fields.stream()
            .filter(field -> field.name.equals(name) && (desc == null || field.desc.equals(desc)))
            .findFirst().orElse(null);
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static void keys(AnnotationNode annotation, String where, Set<String> supported,
                             List<String> problems) {
        if (annotation == null || annotation.values == null) {
            return;
        }
        for (int i = 0; i < annotation.values.size(); i += 2) {
            String key = String.valueOf(annotation.values.get(i));
            if (!supported.contains(key)) {
                problems.add(where + ": the audit does not model " + key);
            }
        }
    }

    private static AnnotationNode parameterAnnotation(MethodNode method, int index, String desc) {
        int arguments = Type.getArgumentTypes(method.desc).length;
        for (boolean visible : new boolean[] {true, false}) {
            List<AnnotationNode>[] parameters = nonNull(visible
                ? method.visibleParameterAnnotations : method.invisibleParameterAnnotations);
            // javac can leave out leading synthetic parameters; then the annotated ones are last.
            int annotable = visible ? method.visibleAnnotableParameterCount
                : method.invisibleAnnotableParameterCount;
            int i = index - (annotable == 0 ? 0 : arguments - annotable);
            if (i >= 0 && i < parameters.length && parameters[i] != null) {
                for (AnnotationNode annotation : parameters[i]) {
                    if (desc.equals(annotation.desc)) {
                        return annotation;
                    }
                }
            }
        }
        return null;
    }

    private static AnnotationNode annotation(List<AnnotationNode> visible,
                                             List<AnnotationNode> invisible, String desc) {
        for (List<AnnotationNode> annotations : List.of(nonNullList(visible),
            nonNullList(invisible))) {
            for (AnnotationNode annotation : annotations) {
                if (desc.equals(annotation.desc)) {
                    return annotation;
                }
            }
        }
        return null;
    }

    private static List<AnnotationNode> nonNullList(List<AnnotationNode> annotations) {
        return annotations == null ? List.of() : annotations;
    }

    private static boolean has(List<AnnotationNode> visible, List<AnnotationNode> invisible,
                               String desc) {
        return annotation(visible, invisible, desc) != null;
    }

    private static Object value(AnnotationNode annotation, String key) {
        if (annotation == null || annotation.values == null) {
            return null;
        }
        for (int i = 0; i < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) {
                Object value = annotation.values.get(i + 1);
                // Enum values are {descriptor, name}.
                return value instanceof String[] pair ? pair[1] : value;
            }
        }
        return null;
    }

    private static int intValue(AnnotationNode annotation, String key, int fallback) {
        return value(annotation, key) instanceof Integer number ? number : fallback;
    }

    private static List<String> strings(AnnotationNode annotation, String key) {
        Object value = value(annotation, key);
        List<String> strings = new ArrayList<>();
        if (value instanceof List<?> list) {
            list.forEach(item -> strings.add(String.valueOf(item)));
        } else if (value != null) {
            strings.add(String.valueOf(value));
        }
        return strings;
    }

    private static List<AnnotationNode> annotations(AnnotationNode annotation, String key) {
        Object value = value(annotation, key);
        List<AnnotationNode> nodes = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                nodes.add((AnnotationNode) item);
            }
        } else if (value instanceof AnnotationNode node) {
            nodes.add(node);
        }
        return nodes;
    }

    /** The priority each mixin config in a jar gives its mixins, by internal class name. */
    static Map<String, Integer> configPriorities(com.google.gson.JsonObject config) {
        Map<String, Integer> priorities = new HashMap<>();
        if (!config.has("package") || !config.get("package").isJsonPrimitive()) {
            return priorities;
        }
        String pkg = config.get("package").getAsString().replace('.', '/');
        int priority = config.has("priority") && config.get("priority").isJsonPrimitive()
            ? config.get("priority").getAsInt() : DEFAULT_PRIORITY;
        for (String list : List.of("mixins", "client", "server")) {
            if (config.has(list) && config.get(list).isJsonArray()) {
                config.getAsJsonArray(list).forEach(name -> priorities.put(
                    pkg + "/" + name.getAsString().replace('.', '/'), priority));
            }
        }
        return priorities;
    }
}
