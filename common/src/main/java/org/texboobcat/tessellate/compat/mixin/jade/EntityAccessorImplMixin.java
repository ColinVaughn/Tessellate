package org.texboobcat.tessellate.compat.mixin.jade;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.EntityLeases;

// Entity counterpart of BlockAccessorImplMixin: lease the entity before the providers run. An
// entity lease also waits for neighbouring regions, which keep ticking an entity in their buffer.
@CompatMixin(mod = "jade", versions = "[15.6.0,15.11.1]")
@Pseudo
@Mixin(targets = "snownee.jade.impl.EntityAccessorImpl", remap = false)
public abstract class EntityAccessorImplMixin {

    @Inject(method = "lambda$handleRequest$0", at = @At(value = "INVOKE",
        target = "Lsnownee/jade/impl/WailaCommonRegistration;instance()Lsnownee/jade/impl/WailaCommonRegistration;"))
    private static void tessellate$leaseEntity(CallbackInfo ci, @Local ServerPlayer player,
                                               @Local Entity entity) {
        EntityLeases.lease(player.serverLevel(), entity);
    }
}
