package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.LongMoves;

// Falling concrete powder looks for water all along its last move, as in EntityFallClipMixin. A hit
// would have it placed there, so it has found nothing if it does not look.
@Mixin(FallingBlockEntity.class)
public abstract class FallingBlockClipMixin {

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private BlockHitResult tessellate$clipAlongMove(Level level, ClipContext context,
                                                    Operation<BlockHitResult> original) {
        return level instanceof ServerLevel serverLevel
            && LongMoves.isTooFarToLook(serverLevel, context.getFrom(), context.getTo())
            ? BlockHitResult.miss(context.getTo(), Direction.UP,
                BlockPos.containing(context.getTo()))
            : original.call(level, context);
    }
}
