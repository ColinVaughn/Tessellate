package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ironsspellbooks.SharedSpellState;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

// Portals look up themselves and their other end here each tick.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.10.1,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.capabilities.magic.PortalManager", remap = false)
public abstract class PortalManagerMixin {

    @Shadow
    @Final
    @Mutable
    public HashMap<UUID, HashMap<UUID, AtomicInteger>> cooldownLookup;

    @Shadow
    @Final
    @Mutable
    private HashMap<UUID, Object> portalLookup;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$sharePortals(CallbackInfo ci) {
        this.cooldownLookup = SharedSpellState.mapOfMaps();
        this.portalLookup = SharedSpellState.map();
    }

    // Also removes the other end, which another region may own. Both ends often expire together.
    @WrapMethod(method = "killPortal")
    private void tessellate$killOnMain(UUID portal, UUID owner, Operation<Void> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(() -> original.call(portal, owner));
        } else {
            original.call(portal, owner);
        }
    }
}
