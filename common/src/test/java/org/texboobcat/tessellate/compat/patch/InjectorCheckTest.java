package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InjectorCheckTest {

    private static final String MIXIN = "test/compat/TickMixin";
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";

    @Test
    void aHandlerMergedAndCalledInjected() {
        ClassNode target = target();
        addMerged(target, "handler$zza000$onTick", MIXIN);
        callFromTick(target, "handler$zza000$onTick");

        assertEquals(List.of(), InjectorCheck.missing(target, mixin()));
    }

    @Test
    void theTargetsOwnMethodOfTheSameNameDoesNotCount() {
        ClassNode target = target();
        MethodNode own = new MethodNode(Opcodes.ACC_PUBLIC, "onTick", "()V", null, null);
        own.instructions.add(new InsnNode(Opcodes.RETURN));
        target.methods.add(own);
        callFromTick(target, "onTick");

        assertEquals(List.of("onTick"), InjectorCheck.missing(target, mixin()));
    }

    @Test
    void anotherMixinsHandlerOfTheSameNameDoesNotCount() {
        ClassNode target = target();
        addMerged(target, "handler$zzb000$onTick", "test.compat.OtherMixin");
        callFromTick(target, "handler$zzb000$onTick");
        // This mixin's handler was merged but nothing calls it.
        addMerged(target, "handler$zza000$onTick", MIXIN.replace('/', '.'));

        assertEquals(List.of("onTick"), InjectorCheck.missing(target, mixin()));
    }

    @Test
    void injectAndRedirectHandlersAreChecked() {
        for (String injector : List.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;")) {
            ClassNode mixin = mixin(injector);
            ClassNode missed = target();
            addMerged(missed, "handler$zza000$onTick", MIXIN.replace('/', '.'));
            assertEquals(List.of("onTick"), InjectorCheck.missing(missed, mixin), injector);

            ClassNode hit = target();
            addMerged(hit, "handler$zza000$onTick", MIXIN.replace('/', '.'));
            callFromTick(hit, "handler$zza000$onTick");
            assertEquals(List.of(), InjectorCheck.missing(hit, mixin), injector);
        }
    }

    // MixinExtras wraps the call only after the plugin has checked.
    @Test
    void aWrapOperationCountsIfItsCallIsThere() {
        ClassNode target = target();
        addMerged(target, "wrapOperation$zza000$onTick", MIXIN.replace('/', '.'));
        assertEquals(List.of("onTick"),
            InjectorCheck.missing(target, wrap("tick", "Ltest/Events;fire")));

        target.methods.get(0).instructions.insert(new MethodInsnNode(Opcodes.INVOKESTATIC,
            "test/Events", "fire", "()V", false));
        for (String[] hit : new String[][] {{"tick", "Ltest/Events;fire"},
            {"tick()V", "Ltest/Events;fire()V"}}) {
            assertEquals(List.of(), InjectorCheck.missing(target, wrap(hit[0], hit[1])));
        }
        for (String[] miss : new String[][] {{"stop", "Ltest/Events;fire"},
            {"tick(I)V", "Ltest/Events;fire"}, {"tick", "Ltest/Events;fire(I)V"},
            {"tick", "Ltest/Other;fire"}}) {
            assertEquals(List.of("onTick"),
                InjectorCheck.missing(target, wrap(miss[0], miss[1])));
        }
    }

    @Test
    void aWrapMethodCountsIfItsMethodIsThere() {
        ClassNode target = target();
        addMerged(target, "wrapMethod$zza000$onTick", MIXIN.replace('/', '.'));
        ClassNode mixin = mixin("Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;");
        AnnotationNode wrap = mixin.methods.get(0).visibleAnnotations.get(0);
        for (String method : List.of("tick", "tick()V")) {
            wrap.values = new ArrayList<>(List.of("method", List.of(method)));
            assertEquals(List.of(), InjectorCheck.missing(target, mixin));
        }
        for (String method : List.of("stop", "tick(I)V")) {
            wrap.values = new ArrayList<>(List.of("method", List.of(method)));
            assertEquals(List.of("onTick"), InjectorCheck.missing(target, mixin));
        }
        wrap.values = new ArrayList<>(List.of("method", List.of("tick", "stop")));
        assertEquals(List.of("onTick"), InjectorCheck.missing(target, mixin));
    }

    @Test
    void aWrappedReadOfAFieldCounts() {
        ClassNode target = target();
        String field = "Ltest/Events;all:Ljava/util/ArrayList;";
        assertEquals(List.of("onTick"), InjectorCheck.missing(target, wrap("tick", field)));

        target.methods.get(0).instructions.insert(new FieldInsnNode(Opcodes.GETSTATIC,
            "test/Events", "all", "Ljava/util/ArrayList;"));
        assertEquals(List.of(), InjectorCheck.missing(target, wrap("tick", field)));
        assertEquals(List.of("onTick"), InjectorCheck.missing(target,
            wrap("tick", "Ltest/Events;all:Ljava/util/List;")));

        assertEquals(List.of(), InjectorCheck.missing(target,
            withOpcode(wrap("tick", field), Opcodes.GETSTATIC)));
        assertEquals(List.of("onTick"), InjectorCheck.missing(target,
            withOpcode(wrap("tick", field), Opcodes.PUTSTATIC)));
    }

    private static ClassNode withOpcode(ClassNode mixin, int opcode) {
        for (MethodNode handler : mixin.methods) {
            for (AnnotationNode injector : handler.visibleAnnotations) {
                Object at = injector.values.get(injector.values.indexOf("at") + 1);
                AnnotationNode point = (AnnotationNode) (at instanceof List<?> all ? all.get(0) : at);
                point.values = new ArrayList<>(point.values);
                point.values.addAll(List.of("opcode", opcode));
            }
        }
        return mixin;
    }

    // MixinExtras wraps the call of the redirect.
    @Test
    void aCallThatAnotherMixinRedirectsCounts() {
        String call = "Ltest/Events;fire(I)Z";
        for (String descriptor : List.of("(Ltest/Events;I)Z", "(I)Z",
            "(Ltest/Events;ILjava/lang/String;)Z")) {
            ClassNode target = target();
            String redirect = "redirect$zzb000$other";
            MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, redirect, descriptor, null, null);
            target.methods.get(0).instructions.insert(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
                target.name, redirect, descriptor, false));
            target.methods.add(handler);
            assertEquals(List.of("onTick"), InjectorCheck.missing(target, wrap("tick", call)));

            addMerged(target, redirect, "test.compat.OtherMixin");
            target.methods.get(target.methods.size() - 1).desc = descriptor;
            assertEquals(List.of(), InjectorCheck.missing(target, wrap("tick", call)));
            assertEquals(List.of("onTick"), InjectorCheck.missing(target,
                wrap("tick", "Ltest/Events;fire(J)Z")));
            assertEquals(descriptor.startsWith("(L") ? List.of() : List.of("onTick"),
                InjectorCheck.missing(target, wrap("tick", "Ltest/Events;fire")));
        }
    }

    @Test
    void aCallOfAnotherMixinsHelperIsNoRedirect() {
        ClassNode target = target();
        String helper = "modify$zzb000$other";
        addMerged(target, helper, "test.compat.OtherMixin");
        target.methods.get(target.methods.size() - 1).desc = "(I)Z";
        target.methods.get(0).instructions.insert(new MethodInsnNode(Opcodes.INVOKEVIRTUAL,
            target.name, helper, "(I)Z", false));
        assertEquals(List.of("onTick"),
            InjectorCheck.missing(target, wrap("tick", "Ltest/Events;fire(I)Z")));
    }

    // With @Local, MixinExtras adds a method that calls the handler even if nothing is wrapped.
    @Test
    void theBridgeOfAWrapOperationDoesNotCount() {
        ClassNode target = target();
        String handler = "wrapOperation$zza000$onTick";
        addMerged(target, handler, MIXIN.replace('/', '.'));
        MethodNode bridge = new MethodNode(Opcodes.ACC_PRIVATE, handler + "$mixinextras$bridge$1",
            "()V", null, null);
        bridge.instructions.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target.name, handler,
            "()V", false));
        target.methods.add(bridge);

        assertEquals(List.of("onTick"),
            InjectorCheck.missing(target, wrap("tick", "Ltest/Events;fire")));
    }

    @Test
    void onlyTheInjectorsThatMissedAreNamed() {
        ClassNode mixin = mixin();
        MethodNode missed = new MethodNode(Opcodes.ACC_PRIVATE, "onStop", "()V", null, null);
        missed.visibleAnnotations = new ArrayList<>(List.of(
            new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;")));
        mixin.methods.add(missed);
        MethodNode shadow = new MethodNode(Opcodes.ACC_PUBLIC, "shadowed", "()V", null, null);
        shadow.visibleAnnotations = new ArrayList<>(List.of(
            new AnnotationNode("Lorg/spongepowered/asm/mixin/Shadow;")));
        mixin.methods.add(shadow);
        ClassNode target = target();
        addMerged(target, "handler$zza000$onTick", MIXIN.replace('/', '.'));
        callFromTick(target, "handler$zza000$onTick");

        assertTrue(InjectorCheck.hasInjectors(mixin));
        assertEquals(List.of("onStop"), InjectorCheck.missing(target, mixin));
    }

    private static ClassNode target() {
        ClassNode node = new ClassNode();
        node.name = "test/Target";
        node.methods = new ArrayList<>();
        MethodNode tick = new MethodNode(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        tick.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(tick);
        return node;
    }

    private static ClassNode mixin() {
        return mixin("Lorg/spongepowered/asm/mixin/injection/Inject;");
    }

    private static ClassNode mixin(String injector) {
        ClassNode node = new ClassNode();
        node.name = MIXIN;
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, "onTick", "()V", null, null);
        handler.visibleAnnotations = new ArrayList<>(List.of(new AnnotationNode(injector)));
        node.methods.add(handler);
        return node;
    }

    private static ClassNode wrap(String method, String call) {
        ClassNode node = mixin("Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;");
        AnnotationNode at = new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/At;");
        at.values = new ArrayList<>(List.of("value", "INVOKE", "target", call));
        node.methods.get(0).visibleAnnotations.get(0).values = new ArrayList<>(List.of(
            "method", List.of(method), "at", List.of(at)));
        return node;
    }

    private static void addMerged(ClassNode target, String name, String mixin) {
        MethodNode method = new MethodNode(Opcodes.ACC_PRIVATE, name, "()V", null, null);
        AnnotationNode merged = new AnnotationNode(MERGED);
        merged.values = new ArrayList<>(List.of("mixin", mixin, "priority", 1000));
        method.visibleAnnotations = new ArrayList<>(List.of(merged));
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        target.methods.add(method);
    }

    private static void callFromTick(ClassNode target, String name) {
        MethodNode tick = target.methods.get(0);
        tick.instructions.insert(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, target.name, name, "()V",
            false));
        tick.instructions.insert(new VarInsnNode(Opcodes.ALOAD, 0));
    }
}
