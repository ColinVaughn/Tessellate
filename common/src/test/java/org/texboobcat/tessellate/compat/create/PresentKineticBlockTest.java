package org.texboobcat.tessellate.compat.create;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.invoke.MethodHandles;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class PresentKineticBlockTest {

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    public static class Kinetic extends BlockEntity {
        Kinetic() {
            super(BlockEntityType.CHEST, BlockPos.ZERO, Blocks.CHEST.defaultBlockState());
        }
    }

    public static final class Inner extends Kinetic {
        private final Kinetic parent;

        Inner(Kinetic parent) {
            this.parent = parent;
        }

        public Kinetic getParentBlockEntity() {
            return this.parent;
        }
    }

    @Test
    void aBlockIsThereUntilItIsRemoved() {
        Kinetic block = new Kinetic();
        assertSame(block, CreateHooks.present(block));
        block.setRemoved();
        assertNull(CreateHooks.present(block));
    }

    // As in an addon that has an optional ComputerCraft peripheral.
    @Test
    void aPublicMethodMayNameAMissingClass() throws Exception {
        String kinetic = Type.getInternalName(Kinetic.class);
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, kinetic + "WithPeripheral", null, kinetic, null);
        MethodVisitor init = writer.visitMethod(0, "<init>", "()V", null, null);
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, kinetic, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(1, 1);
        MethodVisitor peripheral = writer.visitMethod(Opcodes.ACC_PUBLIC, "peripheral",
            "()Lmissing/Peripheral;", null, null);
        peripheral.visitInsn(Opcodes.ACONST_NULL);
        peripheral.visitInsn(Opcodes.ARETURN);
        peripheral.visitMaxs(1, 1);
        Class<?> type = MethodHandles.lookup().defineClass(writer.toByteArray());
        Kinetic block = (Kinetic) type.getDeclaredConstructor().newInstance();
        assertSame(block, CreateHooks.present(block));
    }

    @Test
    void aBlockInsideAnotherGoesWithIt() {
        Kinetic parent = new Kinetic();
        Inner inner = new Inner(parent);
        assertSame(inner, CreateHooks.present(inner));
        parent.setRemoved();
        assertNull(CreateHooks.present(inner));
    }
}
