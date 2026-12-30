package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Fluid pipes in every region cache their outputs in one of these.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.util.WorldMap", remap = false)
public abstract class WorldMapMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Map<Object, Object>> map;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareLevels(CallbackInfo ci) {
        this.map = new ConcurrentHashMap<>();
    }

    @WrapMethod(method = "put")
    private void tessellate$putShared(Level level, Object key, Object value,
                                      Operation<Void> original) {
        this.map.computeIfAbsent(level.dimension(), dimension -> new ConcurrentHashMap<>())
            .put(key, value);
    }
}
