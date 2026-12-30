package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.ironsspellbooks.SharedSpellState;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.HashMap;
import java.util.UUID;

// Every knockback on the server reads this static map, and spells add to it.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.10.1,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.damage.DamageSources", remap = false)
public abstract class DamageSourcesMixin {

    @Shadow
    @Final
    @Mutable
    private static HashMap<UUID, Integer> knockbackImmunes;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareKnockbackImmunes(CallbackInfo ci) {
        knockbackImmunes = SharedSpellState.knockbackImmunes();
    }
}
