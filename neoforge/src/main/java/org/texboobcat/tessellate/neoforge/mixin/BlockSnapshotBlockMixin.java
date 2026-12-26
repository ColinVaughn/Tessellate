package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.block.Block;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.neoforge.WorkerBlockSnapshots;

// See WorkerBlockSnapshots.
@Mixin(Block.class)
public abstract class BlockSnapshotBlockMixin {

    @ModifyExpressionValue(method = "popResource(Lnet/minecraft/world/level/Level;Ljava/util/function/Supplier;Lnet/minecraft/world/item/ItemStack;)V",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/level/Level;restoringBlockSnapshots:Z"))
    private static boolean tessellate$restoringDrop(boolean level) {
        return WorkerBlockSnapshots.restoring(level);
    }

    @ModifyExpressionValue(method = "popExperience",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/server/level/ServerLevel;restoringBlockSnapshots:Z"))
    private boolean tessellate$restoringExperience(boolean level) {
        return WorkerBlockSnapshots.restoring(level);
    }
}
