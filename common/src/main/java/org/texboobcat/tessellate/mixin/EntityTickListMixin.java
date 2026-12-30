package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.ConcurrentInt2ObjectMap;

// Regions check whether a passenger ticks while the main thread changes the list.
@Mixin(EntityTickList.class)
public abstract class EntityTickListMixin {

    @Unique
    private final ConcurrentInt2ObjectMap<Entity> tessellate$listed =
        new ConcurrentInt2ObjectMap<>();

    @Inject(method = "add", at = @At("RETURN"))
    private void tessellate$add(Entity entity, CallbackInfo ci) {
        this.tessellate$listed.put(entity.getId(), entity);
    }

    @Inject(method = "remove", at = @At("RETURN"))
    private void tessellate$remove(Entity entity, CallbackInfo ci) {
        this.tessellate$listed.remove(entity.getId());
    }

    @WrapMethod(method = "contains")
    private boolean tessellate$contains(Entity entity, Operation<Boolean> original) {
        return this.tessellate$listed.containsKey(entity.getId());
    }
}
