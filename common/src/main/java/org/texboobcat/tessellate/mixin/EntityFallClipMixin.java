package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.LongMoves;
import org.texboobcat.tessellate.region.MissingChunks;

// A falling entity looks for water and the like all along its move, before it is made. Sable adds
// the movement of the structure that the entity stands on, which can be a teleport.
@Mixin(Entity.class)
public abstract class EntityFallClipMixin {

    @WrapOperation(method = "move", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;clip(Lnet/minecraft/world/level/ClipContext;)Lnet/minecraft/world/phys/BlockHitResult;"))
    private BlockHitResult tessellate$clipAlongMove(Level level, ClipContext context,
                                                    Operation<BlockHitResult> original) {
        // As for breaksFall(), which has to look at the whole way, and on the main thread loads it.
        if (level instanceof ServerLevel serverLevel
            && LongMoves.isTooFarToLook(serverLevel, context.getFrom(), context.getTo())) {
            return new BlockHitResult(context.getTo(), Direction.UP,
                BlockPos.containing(context.getTo()), false);
        }
        return MissingChunks.breaksFall(() -> original.call(level, context));
    }
}
