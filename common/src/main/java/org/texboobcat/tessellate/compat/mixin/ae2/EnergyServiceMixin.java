package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ae2.EnergyLock;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

// Generators and cables add energy from their regions while the main thread uses it up. Locks every
// method that iterates a network's storages or changes its own storage.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.me.service.EnergyService", remap = false)
public abstract class EnergyServiceMixin {

    // Storages that left the network, until their node rejoins. Guarded by the lock.
    @Unique
    private final Set<Object> tessellate$left = Collections.newSetFromMap(new WeakHashMap<>());

    // Has to be the last field: see MixinRulesTest.
    @Unique
    private final EnergyLock tessellate$lock = new EnergyLock();

    // Returns the amount left over.
    @WrapMethod(method = "injectProviderPower")
    private double tessellate$injectAlone(double amount, @Coerce Object mode,
                                          Operation<Double> original) {
        return this.tessellate$lock.call(() -> original.call(amount, mode), () -> amount);
    }

    // Returns the amount extracted.
    @WrapMethod(method = "extractProviderPower")
    private double tessellate$extractAlone(double amount, @Coerce Object mode,
                                           Operation<Double> original) {
        return this.tessellate$lock.call(() -> original.call(amount, mode), () -> 0.0);
    }

    @WrapMethod(method = "getProviderEnergyDemand")
    private double tessellate$askAlone(double most, Operation<Double> original) {
        return this.tessellate$lock.call(() -> original.call(most), () -> 0.0);
    }

    @WrapMethod(method = "refreshPower")
    private void tessellate$refreshAlone(Operation<Void> original) {
        tessellate$change(original::call);
    }

    // A region re-adds a storage once it has energy or room again, which can happen after the main
    // thread removed that storage from the network.
    @WrapMethod(method = {"addRequester", "addProvider"})
    private void tessellate$addAlone(@Coerce Object storage, Operation<Void> original) {
        tessellate$change(() -> {
            if (!this.tessellate$left.contains(storage)) {
                original.call(storage);
            }
        });
    }

    @WrapOperation(method = "addNode", at = {
        @At(value = "INVOKE", target = "Lappeng/me/service/EnergyService;"
            + "addProvider(Lappeng/api/networking/energy/IAEPowerStorage;)V"),
        @At(value = "INVOKE", target = "Lappeng/me/service/EnergyService;"
            + "addRequester(Lappeng/api/networking/energy/IAEPowerStorage;)V")})
    private void tessellate$join(@Coerce Object self, @Coerce Object storage,
                                 Operation<Void> original) {
        tessellate$change(() -> {
            this.tessellate$left.remove(storage);
            original.call(self, storage);
        });
    }

    @WrapMethod(method = {"removeRequester", "removeProvider"})
    private void tessellate$removeAlone(@Coerce Object storage, Operation<Void> original) {
        tessellate$change(() -> {
            original.call(storage);
            this.tessellate$left.add(storage);
        });
    }

    @WrapOperation(method = {"addNode", "removeNode"}, at = {
        @At(value = "INVOKE", target = "Lappeng/me/energy/GridEnergyStorage;addNode()V"),
        @At(value = "INVOKE", target = "Lappeng/me/energy/GridEnergyStorage;removeNode()V")})
    private void tessellate$resizeAlone(@Coerce Object storage, Operation<Void> original) {
        tessellate$change(() -> original.call(storage));
    }

    // Only the main thread adds nodes, and it always gets the lock.
    @WrapOperation(method = "addNode", at = @At(value = "INVOKE",
        target = "Lappeng/me/energy/GridEnergyStorage;"
            + "injectAEPower(DLappeng/api/config/Actionable;)D"))
    private double tessellate$fillAlone(@Coerce Object storage, double amount, @Coerce Object mode,
                                        Operation<Double> original) {
        return this.tessellate$lock.call(() -> original.call(storage, amount, mode), () -> amount);
    }

    // Adding and removing nodes on the main thread changes the same sum.
    @WrapMethod(method = "nodeIdlePowerChangeHandler")
    private void tessellate$addUpOnMain(@Coerce Object event, Operation<Void> original) {
        MainThreadCalls.changeOnMainThread(() -> original.call(event));
    }

    // Walks connected networks, which the main thread changes. Workers skip it and hit the
    // NullPointerException handled below.
    @WrapOperation(method = "getOverlayGrid", at = @At(value = "INVOKE",
        target = "Lappeng/me/service/EnergyOverlayGrid;"
            + "buildCache(Lappeng/me/service/EnergyService;)V"))
    private void tessellate$connectOnMain(@Coerce Object service, Operation<Void> original) {
        if (!RegionWorkers.isWorkerThread()) {
            original.call(service);
        }
    }

    // AE2 throws if the overlay grid is still null. The main thread retries the whole lookup, as
    // another region may have built it or the networks may have changed.
    @WrapMethod(method = "getOverlayGrid")
    @Coerce
    private Object tessellate$connectAgain(Operation<Object> original) {
        if (!RegionWorkers.isWorkerThread()) {
            return original.call();
        }
        try {
            return original.call();
        } catch (NullPointerException notConnected) {
            return MainThreadCalls.onMainThread(original::call);
        }
    }

    // Falls back to the network's own storages.
    @WrapMethod(method = "getConnectedServices")
    private List<Object> tessellate$orAlone(Operation<List<Object>> original) {
        if (!RegionWorkers.isWorkerThread()) {
            return original.call();
        }
        try {
            return original.call();
        } catch (NullPointerException notConnected) {
            return List.of(this);
        }
    }

    @Unique
    private void tessellate$change(Runnable change) {
        this.tessellate$lock.call(() -> {
            change.run();
            return null;
        }, () -> {
            TessellateApi.executeOnMainThread(() -> tessellate$change(change));
            return null;
        });
    }
}
