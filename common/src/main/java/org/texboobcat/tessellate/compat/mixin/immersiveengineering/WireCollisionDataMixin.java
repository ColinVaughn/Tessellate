package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

// Every block change, and every entity inside a block, looks for wires here.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.WireCollisionData", remap = false)
public abstract class WireCollisionDataMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, List<Object>> blockToWires;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareWires(CallbackInfo ci) {
        this.blockToWires = new ConcurrentObject2ObjectMap<>();
    }

    @WrapOperation(method = "add", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;computeIfAbsent"))
    private Object tessellate$shareList(Map<Object, Object> map, Object pos,
                                        Function<Object, Object> list, Operation<Object> original) {
        Function<Object, Object> shared = key -> new CopyOnWriteArrayList<>();
        return original.call(map, pos, shared);
    }
}
