package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.block.InfestedBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Map;
import java.util.function.Supplier;

// Filled as silverfish enter and leave blocks, in all regions.
@Mixin(InfestedBlock.class)
public abstract class InfestedBlockMixin {

    @WrapMethod(method = "getNewStateWithProperties")
    private static BlockState tessellate$oneAtATime(Map<BlockState, BlockState> states, BlockState state,
        Supplier<BlockState> block, Operation<BlockState> original) {
        synchronized (states) {
            return original.call(states, state, block);
        }
    }
}
