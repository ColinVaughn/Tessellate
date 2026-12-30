package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.texboobcat.tessellate.compat.immersiveengineering.PointPosition;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.ConnectionPoint", remap = false)
public abstract class ConnectionPointMixin implements PointPosition {

    @Shadow
    @Final
    private BlockPos position;

    @Override
    public BlockPos tessellate$position() {
        return this.position;
    }
}
