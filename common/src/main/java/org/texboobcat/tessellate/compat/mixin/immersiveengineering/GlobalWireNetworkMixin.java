package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.immersiveengineering.LoadedConnectors;
import org.texboobcat.tessellate.compat.immersiveengineering.PointPosition;
import org.texboobcat.tessellate.compat.immersiveengineering.RemovableWire;
import org.texboobcat.tessellate.compat.immersiveengineering.WireNetworks;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Map;
import java.util.function.Consumer;

// A level's wires form one network across regions, which only the main thread changes, one change
// or energy update at a time. See WireNetworks.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.wires.GlobalWireNetwork", remap = false)
public abstract class GlobalWireNetworkMixin {

    @Shadow
    @Final
    @Mutable
    private Map<Object, Object> localNetsByPos;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$shareNets(CallbackInfo ci) {
        this.localNetsByPos = new ConcurrentObject2ObjectMap<>();
    }

    @WrapMethod(method = "getNetwork")
    @Coerce
    private static Object tessellate$netOfLevel(Level level, Operation<Object> original) {
        return level instanceof ServerLevel
            ? WireNetworks.of(level, () -> MainThreadCalls.onMainThread(() -> original.call(level)))
            : original.call(level);
    }

    @WrapMethod(method = "addConnection")
    private void tessellate$addOnMain(@Coerce Object wire, Operation<Void> original) {
        WireNetworks.change(() -> {
            original.call(wire);
            ((RemovableWire) wire).tessellate$setRemoved(false);
        });
    }

    // The wire may have burned before the main thread handles a region's request to remove it.
    @WrapMethod(method = "removeConnection")
    private void tessellate$removeWireOnMain(@Coerce Object wire, Operation<Void> original) {
        boolean late = RegionWorkers.isWorkerThread();
        WireNetworks.change(() -> {
            if (!late || !((RemovableWire) wire).tessellate$isRemoved()) {
                original.call(wire);
                ((RemovableWire) wire).tessellate$setRemoved(true);
            }
        });
    }

    @WrapMethod(method = "removeAndDropConnection")
    private void tessellate$dropOnMain(@Coerce Object wire, BlockPos pos, Level level,
                                       Operation<Void> original) {
        boolean late = RegionWorkers.isWorkerThread();
        WireNetworks.change(() -> {
            if (!late || !((RemovableWire) wire).tessellate$isRemoved()) {
                original.call(wire, pos, level);
            }
        });
    }

    @WrapMethod(method = {"updateCatenaryData", "onConnectorUnload",
        "removeConnector(Lblusunrize/immersiveengineering/api/wires/IImmersiveConnectable;)V"})
    private void tessellate$changeOnMain(@Coerce Object changed, Operation<Void> original) {
        WireNetworks.change(() -> original.call(changed));
    }

    @WrapMethod(method = "onConnectorLoad(Lblusunrize/immersiveengineering/api/wires/"
        + "IImmersiveConnectable;Lnet/minecraft/world/level/Level;)V")
    private void tessellate$loadOnMain(@Coerce Object connector, Level level,
                                       Operation<Void> original) {
        WireNetworks.change(() -> original.call(connector, level));
    }

    @WrapMethod(method = "removeAllConnectionsAt(Lblusunrize/immersiveengineering/api/wires/"
        + "ConnectionPoint;Ljava/util/function/Consumer;)V")
    private void tessellate$removeOnMain(@Coerce Object point, Consumer<Object> removed,
                                         Operation<Void> original) {
        WireNetworks.change(() -> original.call(point, removed));
    }

    @WrapMethod(method = "update")
    private void tessellate$updateUndisturbed(Level level, Operation<Void> original) {
        WireNetworks.change(() -> original.call(level));
    }

    // Lookups also add newly loaded connectors, and getLocalNet creates missing nets. A net can
    // lack handlers, such as redstone, until its connector is added.
    @WrapMethod(method = {
        "getLocalNet(Lblusunrize/immersiveengineering/api/wires/ConnectionPoint;)"
            + "Lblusunrize/immersiveengineering/api/wires/LocalWireNetwork;",
        "getNullableLocalNet(Lblusunrize/immersiveengineering/api/wires/ConnectionPoint;)"
            + "Lblusunrize/immersiveengineering/api/wires/LocalWireNetwork;"})
    @Coerce
    private Object tessellate$findNet(@Coerce Object point, Operation<Object> original) {
        Object known = RegionWorkers.isWorkerThread() ? this.localNetsByPos.get(point) : null;
        return known instanceof LoadedConnectors net
            && net.tessellate$isLoaded(((PointPosition) point).tessellate$position())
            ? known : WireNetworks.find(() -> original.call(point));
    }
}
