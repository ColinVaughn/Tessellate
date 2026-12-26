package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// The main thread sends and clears these, see ServerEntityMixin, while the region of the entity may
// add more.
@Mixin(AttributeMap.class)
public abstract class AttributeMapMixin {

    @Shadow
    @Final
    @Mutable
    private Set<AttributeInstance> attributesToSync;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.attributesToSync = ConcurrentHashMap.newKeySet();
    }
}
