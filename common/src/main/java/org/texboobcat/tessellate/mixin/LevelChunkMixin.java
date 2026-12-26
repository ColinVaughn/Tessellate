package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTickAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.texboobcat.tessellate.mixin.accessor.LevelChunkTicksAccessor;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionalLevelTicks;

import java.util.List;

// The delays that a chunk was saved with count from the latest tick of the region it joins, like
// those that were saved; see ChunkSerializerMixin.
@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin {

    @Shadow
    @Final
    Level level;

    @Shadow
    @Final
    private LevelChunkTicks<?> blockTicks;

    @Shadow
    @Final
    private LevelChunkTicks<?> fluidTicks;

    @ModifyArg(method = "unpackTicks", at = @At(value = "INVOKE", ordinal = 0,
        target = "Lnet/minecraft/world/ticks/LevelChunkTicks;unpack(J)V"))
    private long tessellate$timeOfBlockTicks(long gameTime) {
        return tessellate$clockFor(this.blockTicks, this.level.getBlockTicks(), gameTime);
    }

    @ModifyArg(method = "unpackTicks", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/minecraft/world/ticks/LevelChunkTicks;unpack(J)V"))
    private long tessellate$timeOfFluidTicks(long gameTime) {
        return tessellate$clockFor(this.fluidTicks, this.level.getFluidTicks(), gameTime);
    }

    @Unique
    private long tessellate$clockFor(LevelChunkTicks<?> saved,
                                     LevelTickAccess<?> ticks, long gameTime) {
        List<?> pending = ((LevelChunkTicksAccessor<?>) saved).tessellate$pendingTicks();
        if (pending == null || pending.isEmpty() || !(this.level instanceof ServerLevel server)
            || !(ticks instanceof RegionalLevelTicks<?> regional)) {
            return gameTime;
        }
        long pos = ((LevelChunk) (Object) this).getPos().toLong();
        LevelRegionIndex index = RegionTracker.index(server);
        if (index != null) {
            // The region may run ticks of this chunk's section right now.
            index.leaseChunk(pos);
        }
        return regional.clockOf(pos, gameTime);
    }
}
