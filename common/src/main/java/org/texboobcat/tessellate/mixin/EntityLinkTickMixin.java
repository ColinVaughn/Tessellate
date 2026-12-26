package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CarriedEntities;

@Mixin(Entity.class)
public abstract class EntityLinkTickMixin implements CarriedEntities.Ticked {

    @Unique
    private final CarriedEntities.Progress tessellate$progress = new CarriedEntities.Progress();

    @Override
    public CarriedEntities.Progress tessellate$progress() {
        return this.tessellate$progress;
    }

    // Teleports within a level end here, except those of shulkers. A mere turn does too. For
    // commands see TeleportCommandMixin.
    @Inject(method = "moveTo(DDDFF)V", at = @At("HEAD"))
    private void tessellate$noteTeleport(double x, double y, double z, float yaw, float pitch,
                                         CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        if (x != self.getX() || y != self.getY() || z != self.getZ()) {
            CarriedEntities.teleported(self);
        }
    }
}
