package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.monster.Shulker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.CarriedEntities;

@Mixin(Shulker.class)
public abstract class ShulkerTeleportMixin {

    @Inject(method = "teleportSomewhere", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/monster/Shulker;setPos(DDD)V"))
    private void tessellate$noteTeleport(CallbackInfoReturnable<Boolean> cir) {
        CarriedEntities.teleported((Shulker) (Object) this);
    }
}
