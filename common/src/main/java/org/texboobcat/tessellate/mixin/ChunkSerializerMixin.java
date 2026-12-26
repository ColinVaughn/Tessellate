package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.SerializableTickContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionalLevelTicks;

import java.util.function.Function;

// Saves what is left of a scheduled tick's delay. In a slow region that counts from the region's
// latest tick, and the game time is ahead of it. The region may also have stopped in the middle of
// that tick, with some ticks that are due yet to run.
@Mixin(ChunkSerializer.class)
public abstract class ChunkSerializerMixin {

    @Unique
    private static final String TESSELLATE$SAVE =
        "Lnet/minecraft/world/ticks/SerializableTickContainer;"
            + "save(JLjava/util/function/Function;)Lnet/minecraft/nbt/Tag;";

    @WrapOperation(method = "saveTicks",
        at = @At(value = "INVOKE", ordinal = 0, target = TESSELLATE$SAVE))
    private static Tag tessellate$saveBlockTicks(SerializableTickContainer<Block> ticks,
                                                 long gameTime, Function<Block, String> name,
                                                 Operation<Tag> original,
                                                 @Local(argsOnly = true) ServerLevel level,
                                                 @Local(argsOnly = true) CompoundTag tag) {
        return tessellate$save(ticks, gameTime, name, original, level.getBlockTicks(), tag);
    }

    @WrapOperation(method = "saveTicks",
        at = @At(value = "INVOKE", ordinal = 1, target = TESSELLATE$SAVE))
    private static Tag tessellate$saveFluidTicks(SerializableTickContainer<Fluid> ticks,
                                                 long gameTime, Function<Fluid, String> name,
                                                 Operation<Tag> original,
                                                 @Local(argsOnly = true) ServerLevel level,
                                                 @Local(argsOnly = true) CompoundTag tag) {
        return tessellate$save(ticks, gameTime, name, original, level.getFluidTicks(), tag);
    }

    @Unique
    private static <T> Tag tessellate$save(SerializableTickContainer<T> ticks, long gameTime,
                                           Function<T, String> name, Operation<Tag> original,
                                           LevelTicks<T> levelTicks, CompoundTag tag) {
        if (!(levelTicks instanceof RegionalLevelTicks<T> regional)) {
            return original.call(ticks, gameTime, name);
        }
        long pos = ChunkPos.asLong(tag.getInt("xPos"), tag.getInt("zPos"));
        return regional.save(pos, gameTime, name, clock -> original.call(ticks, clock, name));
    }
}
