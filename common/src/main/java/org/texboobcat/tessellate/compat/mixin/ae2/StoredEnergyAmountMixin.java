package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ae2.EnergyLock;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// A machine, such as an ME chest, drains its storage in its region while the main thread fills it.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.me.energy.StoredEnergyAmount", remap = false)
public abstract class StoredEnergyAmountMixin {

    @Unique
    private final EnergyLock tessellate$lock = new EnergyLock();

    @Shadow
    private boolean isProviding;

    @Shadow
    private boolean isReceiving;

    @Shadow
    private void sendEvents() {
    }

    // Both return the amount moved.
    @WrapMethod(method = {"insert", "extract"})
    private double tessellate$moveAlone(double amount, boolean commit, Operation<Double> original) {
        return this.tessellate$lock.call(() -> original.call(amount, commit), () -> {
            TessellateApi.executeOnMainThread(this::tessellate$tellAgain);
            return 0.0;
        });
    }

    // The network treats 0 as full or empty, and skips the storage until told of a change.
    @Unique
    private void tessellate$tellAgain() {
        this.tessellate$lock.call(() -> {
            this.isProviding = false;
            this.isReceiving = false;
            sendEvents();
            return null;
        }, () -> null);
    }

    @WrapMethod(method = {"setStored", "setMaximum"})
    private void tessellate$setAlone(double amount, Operation<Void> original) {
        this.tessellate$lock.call(() -> original.call(amount), () -> original.call(amount));
    }
}
