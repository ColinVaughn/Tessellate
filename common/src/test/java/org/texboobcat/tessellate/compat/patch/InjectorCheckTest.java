package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
        ClassNode node = new ClassNode();
        node.name = MIXIN;
        MethodNode handler = new MethodNode(Opcodes.ACC_PRIVATE, "onTick", "()V", null, null);
        handler.visibleAnnotations = new ArrayList<>(List.of(
            new AnnotationNode("Lorg/spongepowered/asm/mixin/injection/Inject;")));
        node.methods.add(handler);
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
