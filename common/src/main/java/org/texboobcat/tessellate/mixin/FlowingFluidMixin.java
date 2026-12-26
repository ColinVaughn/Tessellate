package org.texboobcat.tessellate.mixin;

import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Filled as entities touch water of each height for the first time, in all regions.
@Mixin(FlowingFluid.class)
public abstract class FlowingFluidMixin {

    @Shadow
    @Final
    @Mutable
    private Map<FluidState, VoxelShape> shapes;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.shapes = new ConcurrentHashMap<>();
    }
}
