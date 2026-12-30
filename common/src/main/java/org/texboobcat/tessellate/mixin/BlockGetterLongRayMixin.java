package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.texboobcat.tessellate.region.LongMoves;

import java.util.function.BiFunction;
import java.util.function.Function;

// Lithium and Sable replace clip(), and still call this.
@Mixin(BlockGetter.class)
public interface BlockGetterLongRayMixin {

    @ModifyVariable(method = "traverseBlocks", at = @At("HEAD"), argsOnly = true)
    private static <T, C> BiFunction<C, BlockPos, T> tessellate$endOutsideWorld(
            BiFunction<C, BlockPos, T> test, Vec3 from, Vec3 to, C context,
            BiFunction<C, BlockPos, T> sameTest, Function<C, T> miss) {
        return context instanceof ClipContext
            ? LongMoves.endingOutsideWorld(from, to, test, miss) : test;
    }
}
