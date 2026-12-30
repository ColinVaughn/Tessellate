package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link MixinAudit} against stand-in targets: what it accepts, and each problem it reports. */
class MixinAuditTest {

    private static final String MIXIN_NAME = "m/TargetMixin";
    private static final String TARGET = "t/Target";
    private static final String VANILLA = "net/minecraft/Vanilla";
    private static final String MAP = "Ljava/util/Map;";
    private static final String CALLBACK =
        "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String RETURNABLE =
        "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable;";
    private static final String OPERATION =
        "Lcom/llamalad7/mixinextras/injector/wrapoperation/Operation;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String FINAL = "Lorg/spongepowered/asm/mixin/Final;";
    private static final String MUTABLE = "Lorg/spongepowered/asm/mixin/Mutable;";
    private static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String WRAP_OPERATION =
        "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;";
    private static final String WRAP_METHOD =
        "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String LOCAL = "Lcom/llamalad7/mixinextras/sugar/Local;";
    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";

    @Test
    void aMixinThatFitsHasNoProblems() {
        ClassNode mixin = fittingMixin();

        assertEquals(List.of(), problems(mixin, target(false)));
    }

    @Test
    void aFinalFieldWrittenWithoutMutableIsReported() {
        ClassNode mixin = fittingMixin();
        mixin.fields.get(0).visibleAnnotations.removeIf(a -> MUTABLE.equals(a.desc));

        assertReports(problems(mixin, target(false)), "@Shadow CACHE: written, but final");
    }

    @Test
    void shadowModifiersMustMatchTheTarget() {
        ClassNode mixin = fittingMixin();
        FieldNode cache = mixin.fields.get(0);
        cache.visibleAnnotations.removeIf(a -> FINAL.equals(a.desc));
        cache.access &= ~Opcodes.ACC_STATIC;

        List<String> problems = problems(mixin, target(false));

        assertReports(problems, "@Shadow CACHE: static does not match");
        assertReports(problems, "@Shadow CACHE: final in the target, but not @Final");
    }

    @Test
    void aMissingShadowFieldIsReported() {
        ClassNode mixin = fittingMixin();
        mixin.fields.get(0).desc = "Ljava/util/List;";

        assertReports(problems(mixin, target(false)),
            "@Shadow CACHE Ljava/util/List;: no such field in t/Target");
    }

    @Test
    void aMissingMethodOrCallIsReported() {
        ClassNode renamed = fittingMixin();
        setAnnotationValue(handler(renamed, "tessellate$lease"), INJECT, "method",
            List.of("lambda$run$1"));
        ClassNode moved = fittingMixin();
        setAt(handler(moved, "tessellate$lease"), "target", "Lt/Registry;other");

        assertReports(problems(renamed, target(false)), "@Inject tessellate$lease: no method");
        assertReports(problems(moved, target(false)),
            "@Inject tessellate$lease: 0 injection points");
    }

    @Test
    void anAmbiguousLocalIsReportedUnlessItHasAnOrdinal() {
        ClassNode mixin = fittingMixin();

        assertReports(problems(mixin, target(true)),
            "@Local t.Pos needs exactly one local of that type");

        MethodNode lease = handler(mixin, "tessellate$lease");
        lease.invisibleParameterAnnotations[2].get(0).values = List.of("ordinal", 1);
        assertEquals(List.of(), problems(mixin, target(true)));
        lease.invisibleParameterAnnotations[2].get(0).values = List.of("ordinal", 2);
        assertReports(problems(mixin, target(true)), "@Local t.Pos ordinal 2 needs more locals");
    }

    @Test
    void aWrapOperationHandlerMustTakeTheCallsArguments() {
        ClassNode uncoerced = fittingMixin();
        handler(uncoerced, "tessellate$connect").invisibleParameterAnnotations = null;
        ClassNode wrongArgument = fittingMixin();
        handler(wrongArgument, "tessellate$connect").desc =
            "(Ljava/lang/Object;Ljava/lang/String;" + OPERATION + ")V";
        ClassNode wrongReturn = fittingMixin();
        handler(wrongReturn, "tessellate$connect").desc =
            "(Ljava/lang/Object;Lt/Player;" + OPERATION + ")Z";

        assertReports(problems(uncoerced, target(false)),
            "@WrapOperation tessellate$connect: parameter 0 is Ljava/lang/Object;, but at"
                + " run(Lt/Events;Lt/Player;)V passes Lt/Events;");
        assertReports(problems(wrongArgument, target(false)), "parameter 1 is Ljava/lang/String;");
        assertReports(problems(wrongReturn, target(false)), "returns Z, but at run");
    }

    @Test
    void aWrappedReadOfAStaticFieldMustFitIt() {
        String cache = "L" + TARGET + ";CACHE:" + MAP;
        ClassNode fits = mixin(TARGET, false);
        wrapField(fits, "(" + OPERATION + ")" + MAP, cache);
        ClassNode wrong = mixin(TARGET, false);
        wrapField(wrong, "(" + OPERATION + ")V", cache);
        ClassNode misses = mixin(TARGET, false);
        wrapField(misses, "(" + OPERATION + ")" + MAP, "L" + TARGET + ";CACHE:I");

        assertEquals(List.of(), problems(fits, usesCache(Opcodes.GETSTATIC)));
        assertReports(problems(wrong, usesCache(Opcodes.GETSTATIC)), "returns V, but at run");
        assertReports(problems(misses, usesCache(Opcodes.GETSTATIC)),
            "@WrapOperation tessellate$read: 0 injection points in [run]");
        assertReports(problems(fits, usesCache(Opcodes.PUTSTATIC)), "but at run()V needs ");
    }

    @Test
    void aWrappedFieldOfAnObjectMustFitWhatIsDoneWithIt() {
        String count = "L" + TARGET + ";count:I";
        String owner = "(L" + TARGET + ";";
        ClassNode reads = mixin(TARGET, false);
        wrapField(reads, owner + OPERATION + ")I", count);
        ClassNode writes = mixin(TARGET, false);
        wrapField(writes, owner + "I" + OPERATION + ")V", count);
        ClassNode withoutValue = mixin(TARGET, false);
        wrapField(withoutValue, owner + OPERATION + ")V", count);

        // Without an opcode it is both, and no handler fits both.
        assertReports(problems(reads, countsUp()), "but at run()V needs ");
        setAt(handler(reads, "tessellate$read"), "opcode", Opcodes.GETFIELD);
        setAt(handler(writes, "tessellate$read"), "opcode", Opcodes.PUTFIELD);
        setAt(handler(withoutValue, "tessellate$read"), "opcode", Opcodes.PUTFIELD);
        assertEquals(List.of(), problems(reads, countsUp()));
        assertEquals(List.of(), problems(writes, countsUp()));
        assertReports(problems(withoutValue, countsUp()), "but at run()V needs ");

        setAt(handler(writes, "tessellate$read"), "opcode", Opcodes.PUTSTATIC);
        assertReports(problems(writes, countsUp()), "0 injection points in [run]");
    }

    private static Map<String, byte[]> countsUp() {
        return Map.of(TARGET, write(TARGET, node -> {
            MethodNode run = (MethodNode) node.visitMethod(Opcodes.ACC_STATIC, "run", "()V", null,
                null);
            run.visitInsn(Opcodes.ACONST_NULL);
            run.visitInsn(Opcodes.DUP);
            run.visitFieldInsn(Opcodes.GETFIELD, TARGET, "count", "I");
            run.visitFieldInsn(Opcodes.PUTFIELD, TARGET, "count", "I");
            run.visitInsn(Opcodes.RETURN);
        }));
    }

    private static Map<String, byte[]> usesCache(int opcode) {
        return Map.of(TARGET, write(TARGET, node -> {
            MethodNode run = (MethodNode) node.visitMethod(Opcodes.ACC_STATIC, "run", "()V", null,
                null);
            run.visitInsn(Opcodes.ACONST_NULL);
            run.visitFieldInsn(opcode, TARGET, "CACHE", MAP);
            run.visitInsn(Opcodes.RETURN);
        }));
    }

    private static void wrapField(ClassNode mixin, String desc, String field) {
        MethodNode read = method(mixin, Opcodes.ACC_STATIC, "tessellate$read", desc);
        injector(read, WRAP_OPERATION, "run", "FIELD", field);
    }

    @Test
    void aWrapMethodHandlerMustFitTheMethod() {
        ClassNode fits = fittingMixin();
        wrapMethod(fits, 0, "count", "(" + OPERATION + ")I");
        ClassNode misses = fittingMixin();
        wrapMethod(misses, 0, "total", "(" + OPERATION + ")I");
        ClassNode wrong = fittingMixin();
        wrapMethod(wrong, Opcodes.ACC_STATIC, "count", "(" + OPERATION + ")Z");

        assertEquals(List.of(), problems(fits, target(false)));
        assertReports(problems(misses, target(false)),
            "@WrapMethod tessellate$count: no method total");
        List<String> problems = problems(wrong, target(false));
        assertReports(problems, "@WrapMethod tessellate$count: static, but its target at count()I");
        assertReports(problems, "returns Z, but at count()I needs I");
    }

    private static void wrapMethod(ClassNode mixin, int access, String method, String desc) {
        MethodNode handler = method(mixin, access, "tessellate$count", desc);
        AnnotationVisitor wrap = handler.visitAnnotation(WRAP_METHOD, true);
        AnnotationVisitor methods = wrap.visitArray("method");
        methods.visit(null, method);
        methods.visitEnd();
        wrap.visitEnd();
    }

    @Test
    void aCallbackMustFitTheTargetsReturnTypeAndModifiers() {
        ClassNode intoInt = fittingMixin();
        setAnnotationValue(handler(intoInt, "tessellate$init"), INJECT, "method",
            List.of("count"));
        ClassNode returnable = fittingMixin();
        MethodNode handler = handler(returnable, "tessellate$init");
        setAnnotationValue(handler, INJECT, "method", List.of("count"));
        setAt(handler, "value", "HEAD");
        handler.desc = "(" + RETURNABLE + ")V";
        handler.access &= ~Opcodes.ACC_STATIC;
        handler.instructions.clear();
        handler.visitInsn(Opcodes.RETURN);

        List<String> problems = problems(intoInt, target(false));
        assertReports(problems, "parameter 0 is " + CALLBACK + ", but at count()I passes "
            + RETURNABLE);
        assertReports(problems, "@Inject tessellate$init: static, but its target at count()I");
        assertEquals(List.of(), problems(returnable, target(false)));
    }

    @Test
    void featuresTheAuditDoesNotModelAreReported() {
        ClassNode redirect = fittingMixin();
        handler(redirect, "tessellate$lease").visitAnnotation(
            "Lorg/spongepowered/asm/mixin/injection/Redirect;", true);
        ClassNode field = fittingMixin();
        setAt(handler(field, "tessellate$lease"), "value", "NEW");
        ClassNode slice = fittingMixin();
        handler(slice, "tessellate$lease").visibleAnnotations.get(0).visit("slice", "x");

        assertReports(problems(redirect, target(false)),
            "the audit does not model Lorg/spongepowered/asm/mixin/injection/Redirect;");
        assertReports(problems(field, target(false)), "the audit does not model @At(\"NEW\")");
        assertReports(problems(slice, target(false)),
            "@Inject tessellate$lease: the audit does not model slice");
    }

    @Test
    void aMissingTargetIsReportedUnlessTheMixinIsAnEmptyAnchor() {
        ClassNode anchor = mixin(VANILLA, false);
        anchor.invisibleAnnotations.get(0).values = List.of("targets", List.of("t.Gone"),
            "remap", false);

        assertReports(problems(fittingMixin(), Map.of()),
            "target class t/Target is not in the release");
        assertEquals(List.of(), problems(anchor, Map.of()));
    }

    @Test
    void aFieldTheModAddsToAMinecraftClassMustBeAddedFirst() {
        ClassNode mixin = mixin(VANILLA, true);
        shadow(mixin, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, FINAL);
        Map<String, byte[]> release = Map.of("mod/VanillaMixin", modMixin(null));

        assertEquals(List.of(), MixinAudit.problems(mixin, mixin,
            new MixinAudit.Release(release, Map.of("mod/VanillaMixin", 1500)), this::vanilla,
            (sub, sup) -> false));
        assertReports(MixinAudit.problems(mixin, mixin,
                new MixinAudit.Release(release, Map.of("mod/VanillaMixin", 2500)), this::vanilla,
                (sub, sup) -> false),
            "@Shadow CACHE: mod/VanillaMixin adds it at priority 2500, which does not apply"
                + " before this mixin's 2000");
        assertReports(MixinAudit.problems(mixin, mixin,
                new MixinAudit.Release(Map.of("mod/VanillaMixin", modMixin(3000)), Map.of()),
                this::vanilla, (sub, sup) -> false),
            "adds it at priority 3000");
        assertReports(MixinAudit.problems(mixin, mixin, new MixinAudit.Release(Map.of(), Map.of()),
                this::vanilla, (sub, sup) -> false),
            "@Shadow CACHE Ljava/util/Map;: no such field in net/minecraft/Vanilla");
    }

    @Test
    void aMethodTheModAddsToAMinecraftClassMustBeAddedFirst() {
        ClassNode mixin = mixin(VANILLA, true);
        MethodNode handler = method(mixin, 0, "tessellate$scratch", "(" + RETURNABLE + ")V");
        injector(handler, INJECT, "mod$scratch", "RETURN", null);
        handler.visitInsn(Opcodes.RETURN);
        Map<String, byte[]> release = Map.of("mod/VanillaMixin", modMixin(null));

        assertEquals(List.of(), MixinAudit.problems(mixin, mixin,
            new MixinAudit.Release(release, Map.of()), this::vanilla, (sub, sup) -> false));
        assertReports(MixinAudit.problems(mixin, mixin,
                new MixinAudit.Release(release, Map.of("mod/VanillaMixin", 2500)), this::vanilla,
                (sub, sup) -> false),
            "@Inject tessellate$scratch: mod/VanillaMixin adds it at priority 2500");
        assertReports(MixinAudit.problems(mixin, mixin, new MixinAudit.Release(Map.of(), Map.of()),
                this::vanilla, (sub, sup) -> false),
            "@Inject tessellate$scratch: no method [mod$scratch] in net/minecraft/Vanilla");
    }

    private static List<String> problems(ClassNode mixin, Map<String, byte[]> classes) {
        return MixinAudit.problems(mixin, mixin, new MixinAudit.Release(classes, Map.of()),
            name -> null, (sub, sup) -> false);
    }

    private static void assertReports(List<String> problems, String expected) {
        assertTrue(problems.stream().anyMatch(problem -> problem.contains(expected)),
            "expected a problem containing \"" + expected + "\" in " + problems);
    }

    private byte[] vanilla(String name) {
        return VANILLA.equals(name) ? write(VANILLA, node -> { }) : null;
    }

    // As the compat mixins are built: a @Pseudo mixin on another mod's class with a mutable
    // static shadow set from <clinit>, a lease before a call in a lambda, and a wrapped call.
    private static ClassNode fittingMixin() {
        ClassNode mixin = mixin(TARGET, false);
        shadow(mixin, Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, FINAL,
            MUTABLE);

        MethodNode init = method(mixin, Opcodes.ACC_STATIC, "tessellate$init",
            "(" + CALLBACK + ")V");
        injector(init, INJECT, "<clinit>", "TAIL", null);
        init.visitTypeInsn(Opcodes.NEW, "java/util/HashMap");
        init.visitInsn(Opcodes.DUP);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/HashMap", "<init>", "()V", false);
        init.visitFieldInsn(Opcodes.PUTSTATIC, MIXIN_NAME, "CACHE", MAP);
        init.visitInsn(Opcodes.RETURN);

        MethodNode lease = method(mixin, Opcodes.ACC_STATIC, "tessellate$lease",
            "(" + CALLBACK + "Lt/Level;Lt/Pos;)V");
        injector(lease, INJECT, "lambda$run$0", "INVOKE", "Lt/Registry;instance()Lt/Registry;");
        lease.visitParameterAnnotation(1, LOCAL, false).visitEnd();
        lease.visitParameterAnnotation(2, LOCAL, false).visitEnd();
        lease.visitInsn(Opcodes.RETURN);

        MethodNode connect = method(mixin, Opcodes.ACC_STATIC, "tessellate$connect",
            "(Ljava/lang/Object;Lt/Player;" + OPERATION + ")V");
        injector(connect, WRAP_OPERATION, "run", "INVOKE", "Lt/Events;connect");
        connect.visitParameterAnnotation(0, COERCE, false).visitEnd();
        connect.visitInsn(Opcodes.RETURN);
        return mixin;
    }

    private static ClassNode mixin(String target, boolean vanilla) {
        ClassNode mixin = new ClassNode();
        mixin.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, MIXIN_NAME, null,
            "java/lang/Object", null);
        AnnotationVisitor annotation = mixin.visitAnnotation(MixinAudit.MIXIN, false);
        if (vanilla) {
            AnnotationVisitor value = annotation.visitArray("value");
            value.visit(null, Type.getObjectType(target));
            value.visitEnd();
            annotation.visit("priority", 2000);
        } else {
            mixin.visitAnnotation(PSEUDO, false).visitEnd();
            AnnotationVisitor targets = annotation.visitArray("targets");
            targets.visit(null, target.replace('/', '.'));
            targets.visitEnd();
            annotation.visit("remap", false);
        }
        annotation.visitEnd();
        return mixin;
    }

    private static void shadow(ClassNode mixin, int access, String... annotations) {
        FieldNode field = (FieldNode) mixin.visitField(access, "CACHE", MAP, null, null);
        field.visitAnnotation(SHADOW, true).visitEnd();
        for (String annotation : annotations) {
            field.visitAnnotation(annotation, true).visitEnd();
        }
    }

    private static MethodNode method(ClassNode owner, int access, String name, String desc) {
        return (MethodNode) owner.visitMethod(Opcodes.ACC_PRIVATE | access, name, desc, null,
            null);
    }

    private static void injector(MethodNode handler, String desc, String method, String at,
                                 String target) {
        AnnotationVisitor injector = handler.visitAnnotation(desc, true);
        AnnotationVisitor methods = injector.visitArray("method");
        methods.visit(null, method);
        methods.visitEnd();
        AnnotationVisitor points = injector.visitArray("at");
        AnnotationVisitor point = points.visitAnnotation(null, AT);
        point.visit("value", at);
        if (target != null) {
            point.visit("target", target);
        }
        point.visitEnd();
        points.visitEnd();
        injector.visitEnd();
    }

    private static MethodNode handler(ClassNode mixin, String name) {
        return mixin.methods.stream().filter(method -> method.name.equals(name)).findFirst()
            .orElseThrow();
    }

    private static void setAnnotationValue(MethodNode handler, String desc, String key,
                                           Object value) {
        List<Object> values = handler.visibleAnnotations.stream()
            .filter(annotation -> desc.equals(annotation.desc)).findFirst().orElseThrow().values;
        values.set(values.indexOf(key) + 1, value);
    }

    @SuppressWarnings("unchecked")
    private static void setAt(MethodNode handler, String key, Object value) {
        List<Object> values = handler.visibleAnnotations.get(0).values;
        List<org.objectweb.asm.tree.AnnotationNode> at =
            (List<org.objectweb.asm.tree.AnnotationNode>) values.get(values.indexOf("at") + 1);
        List<Object> point = at.get(0).values;
        int index = point.indexOf(key);
        if (index < 0) {
            point.add(key);
            point.add(value);
        } else {
            point.set(index + 1, value);
        }
    }

    // Another mod's class: a final static map, a lambda with a Level and one or two Pos locals,
    // an instance method making a virtual call, and a method returning int.
    private static Map<String, byte[]> target(boolean twoPositions) {
        return Map.of(TARGET, write(TARGET, node -> {
            node.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "CACHE",
                MAP, null, null).visitEnd();
            MethodNode clinit = (MethodNode) node.visitMethod(Opcodes.ACC_STATIC, "<clinit>",
                "()V", null, null);
            clinit.visitInsn(Opcodes.RETURN);

            MethodNode lambda = (MethodNode) node.visitMethod(Opcodes.ACC_PRIVATE
                    | Opcodes.ACC_STATIC | Opcodes.ACC_SYNTHETIC, "lambda$run$0",
                "(Lt/Level;Lt/Pos;)V", null, null);
            Label start = new Label();
            Label end = new Label();
            lambda.visitLabel(start);
            lambda.visitInsn(Opcodes.ACONST_NULL);
            lambda.visitVarInsn(Opcodes.ASTORE, 2);
            lambda.visitMethodInsn(Opcodes.INVOKESTATIC, "t/Registry", "instance",
                "()Lt/Registry;", false);
            lambda.visitInsn(Opcodes.POP);
            lambda.visitInsn(Opcodes.RETURN);
            lambda.visitLabel(end);
            lambda.visitLocalVariable("level", "Lt/Level;", null, start, end, 0);
            lambda.visitLocalVariable("pos", "Lt/Pos;", null, start, end, 1);
            lambda.visitLocalVariable(twoPositions ? "other" : "registry",
                twoPositions ? "Lt/Pos;" : "Lt/Registry;", null, start, end, 2);

            MethodNode run = (MethodNode) node.visitMethod(Opcodes.ACC_PUBLIC, "run",
                "(Lt/Events;Lt/Player;)V", null, null);
            run.visitVarInsn(Opcodes.ALOAD, 1);
            run.visitVarInsn(Opcodes.ALOAD, 2);
            run.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "t/Events", "connect", "(Lt/Player;)V",
                false);
            run.visitInsn(Opcodes.RETURN);

            MethodNode count = (MethodNode) node.visitMethod(Opcodes.ACC_PUBLIC, "count", "()I",
                null, null);
            count.visitInsn(Opcodes.ICONST_0);
            count.visitInsn(Opcodes.IRETURN);
        }));
    }

    // The mod's own mixin on the Minecraft class, which adds a field and a method.
    private static byte[] modMixin(Integer priority) {
        return write("mod/VanillaMixin", node -> {
            AnnotationVisitor annotation = node.visitAnnotation(MixinAudit.MIXIN, false);
            AnnotationVisitor value = annotation.visitArray("value");
            value.visit(null, Type.getObjectType(VANILLA));
            value.visitEnd();
            if (priority != null) {
                annotation.visit("priority", priority);
            }
            annotation.visitEnd();
            node.visitField(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "CACHE",
                MAP, null, null).visitEnd();
            MethodNode scratch = (MethodNode) node.visitMethod(Opcodes.ACC_PUBLIC, "mod$scratch",
                "()Ljava/lang/Object;", null, null);
            scratch.visitInsn(Opcodes.ACONST_NULL);
            scratch.visitInsn(Opcodes.ARETURN);
        });
    }

    private static byte[] write(String name, Consumer<ClassNode> members) {
        ClassNode node = new ClassNode();
        node.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
        members.accept(node);
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
