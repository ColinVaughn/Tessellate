package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.immersiveengineering.LoadedConnectors;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

// Regions read these while the main thread changes them. Connectors can be null, which rules out a
// concurrent map; only the main thread iterates them.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.LocalWireNetwork", remap = false)
public abstract class LocalWireNetworkMixin implements LoadedConnectors {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Collection<Object>> connections;

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> connectors;

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> handlers;

    // The other constructor calls this one before filling the maps.
    @Inject(method = "<init>(Lblusunrize/immersiveengineering/api/wires/GlobalWireNetwork;)V",
        at = @At("RETURN"))
    private void tessellate$share(CallbackInfo ci) {
        this.connections = new ConcurrentObject2ObjectMap<>();
        this.connectors = Collections.synchronizedMap(new HashMap<>());
        this.handlers = new ConcurrentObject2ObjectMap<>();
    }

    // Written only by the main thread.
    @Unique
    @Nullable
    private volatile BlockPos tessellate$loading;

    // Unloaded connectors are proxies, not block entities. A loading connector is stored before its
    // handlers are added, so the order of these checks matters.
    @Override
    public boolean tessellate$isLoaded(BlockPos pos) {
        return this.connectors.get(pos) instanceof BlockEntity
            && !pos.equals(this.tessellate$loading);
    }

    @WrapMethod(method = "loadConnector")
    private void tessellate$notLoadedYet(BlockPos pos, @Coerce Object connector, boolean flag,
                                         @Coerce Object nets, Operation<Void> original) {
        this.tessellate$loading = pos;
        try {
            original.call(pos, connector, flag, nets);
        } finally {
            this.tessellate$loading = null;
        }
    }

    @WrapOperation(method = "addConnector", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;put"))
    private Object tessellate$shareWires(Map<Object, Object> map, Object point, Object wires,
                                         Operation<Object> original) {
        return original.call(map, point, new CopyOnWriteArrayList<>((Collection<?>) wires));
    }
}
