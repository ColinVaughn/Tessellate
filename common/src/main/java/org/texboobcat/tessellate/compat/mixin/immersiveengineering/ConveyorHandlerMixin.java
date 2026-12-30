package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.compat.immersiveengineering.HandledEntities;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Immersive Engineering keeps one static set for the server and clears it when the game time
// changes, which regions can disagree on.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.tool.conveyor.ConveyorHandler", remap = false)
public abstract class ConveyorHandlerMixin {

    @Inject(method = "markEntityAsHandled", at = @At("HEAD"), cancellable = true)
    private static void tessellate$markPerThread(Entity entity,
                                                 CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(HandledEntities.add(entity.getId(), entity.level().getGameTime()));
    }
}
