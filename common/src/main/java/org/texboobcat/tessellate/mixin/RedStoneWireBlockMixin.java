package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedStoneWireBlock;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

// Workers have their own flag. Other threads keep vanilla's, which other mods can also set.
@Mixin(RedStoneWireBlock.class)
public abstract class RedStoneWireBlockMixin {
    @Shadow
    private boolean shouldSignal;

    @Unique
    private final ThreadLocal<Boolean> tessellate$shouldSignal = ThreadLocal.withInitial(() -> true);

    @WrapWithCondition(method = "calculateTargetStrength", at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/level/block/RedStoneWireBlock;shouldSignal:Z", opcode = Opcodes.PUTFIELD))
    private boolean tessellate$setSignal(RedStoneWireBlock wire, boolean value) {
        if (!RegionWorkers.isWorkerThread()) {
            return true;
        }
        this.tessellate$shouldSignal.set(value);
        return false;
    }

    @ModifyExpressionValue(method = {"getSignal", "getDirectSignal", "isSignalSource"}, at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/level/block/RedStoneWireBlock;shouldSignal:Z", opcode = Opcodes.GETFIELD))
    private boolean tessellate$getSignal(boolean shouldSignal) {
        return RegionWorkers.isWorkerThread() ? this.tessellate$shouldSignal.get() : shouldSignal;
    }

    @WrapMethod(method = "calculateTargetStrength")
    private int tessellate$restoreSignal(Level level, BlockPos pos, Operation<Integer> original) {
        boolean worker = RegionWorkers.isWorkerThread();
        boolean previous = worker ? this.tessellate$shouldSignal.get() : this.shouldSignal;
        try {
            return original.call(level, pos);
        } finally {
            if (worker) {
                this.tessellate$shouldSignal.set(previous);
            } else {
                this.shouldSignal = previous;
            }
        }
    }
}
