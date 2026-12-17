package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.CommandBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CommandReplays;
import org.texboobcat.tessellate.region.RegionWorkers;

// A command can reach anything (/tp @a, /kill @e), so the tick moves to the main thread whole,
// keeping the chain, success count and comparator output as vanilla computes them.
@Mixin(CommandBlock.class)
public abstract class CommandBlockMixin {

    @Shadow
    protected abstract void tick(BlockState state, ServerLevel level, BlockPos pos,
                                 RandomSource random);

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void tessellate$tickOnMainThread(BlockState state, ServerLevel level, BlockPos pos,
                                           RandomSource random, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        CommandReplays.defer(() -> {
            // The chunk can unload while the replay is held; vanilla would not tick it then, and
            // getBlockState would load it synchronously.
            if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
                return;
            }
            // The block may have been replaced before the replay.
            BlockState current = level.getBlockState(pos);
            if (current.getBlock() == (Object) this) {
                this.tick(current, level, pos, level.getRandom());
            }
        });
        ci.cancel();
    }
}
