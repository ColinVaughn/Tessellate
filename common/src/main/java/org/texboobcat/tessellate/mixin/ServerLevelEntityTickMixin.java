package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CarriedEntities;
import org.texboobcat.tessellate.region.MissingChunks;

@Mixin(ServerLevel.class)
public abstract class ServerLevelEntityTickMixin {

    // Not earlier: an entity whose turn it is does not tick while the game is frozen, for example.
    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void tessellate$beforeEntityTick(Entity entity, CallbackInfo ci) {
        CarriedEntities.beforeTick((ServerLevel) (Object) this, entity);
    }

    // Not reached if an event or a mod cancels the tick.
    @Inject(method = "tickNonPassenger", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;tick()V"))
    private void tessellate$entityTicks(Entity entity, CallbackInfo ci) {
        CarriedEntities.ticks(entity);
    }

    // Not reached by a passenger that has just dismounted.
    @Inject(method = "tickPassenger", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;rideTick()V"))
    private void tessellate$passengerTicks(Entity vehicle, Entity passenger, CallbackInfo ci) {
        CarriedEntities.beforePassengerTick((ServerLevel) (Object) this, passenger);
    }

    // A passenger ticks within the tick of its vehicle, and need not be where the vehicle is.
    @WrapMethod(method = "tickPassenger")
    private void tessellate$tickPassenger(Entity vehicle, Entity passenger,
                                          Operation<Void> original) {
        MissingChunks.whileTicking(passenger, () -> original.call(vehicle, passenger));
    }
}
