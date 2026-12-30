package org.texboobcat.tessellate.compat.mixin.arsnouveau;

import com.google.common.collect.MapMaker;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;

// Every hit and potion effect on the server iterates this static set, backed by a WeakHashMap, and
// familiars look themselves up in it.
@CompatMixin(mod = "ars_nouveau", versions = "[5.8.2,5.14.0]")
@Pseudo
@Mixin(targets = "com.hollingsworth.arsnouveau.common.entity.familiar.FamiliarEntity",
    remap = false)
public abstract class FamiliarEntityMixin {

    @Shadow
    public static Set<Object> FAMILIAR_SET;

    @Shadow
    public boolean terminatedFamiliar;

    @Shadow
    public abstract UUID getOwnerID();

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareFamiliars(CallbackInfo ci) {
        FAMILIAR_SET = Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    }

    // The constructor adds the familiar before it has an owner, and a search in another region
    // removes ownerless ones.
    @Inject(method = "setOwnerID", at = @At("TAIL"))
    private void tessellate$addWithOwner(UUID owner, CallbackInfo ci) {
        if (!((Entity) (Object) this).level().isClientSide()) {
            FAMILIAR_SET.add(this);
        }
    }

    // Such a search may also remove it only after the owner was set.
    @Inject(method = "tick", at = @At("HEAD"))
    private void tessellate$stayKnown(CallbackInfo ci) {
        if (!((Entity) (Object) this).level().isClientSide() && !this.terminatedFamiliar
            && getOwnerID() != null && !FAMILIAR_SET.contains(this)) {
            FAMILIAR_SET.add(this);
        }
    }
}
