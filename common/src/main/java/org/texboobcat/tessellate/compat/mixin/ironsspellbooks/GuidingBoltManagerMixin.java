package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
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
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

// Every entity looks itself up here each tick, from any region.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.10.1,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.effect.guiding_bolt.GuidingBoltManager", remap = false)
public abstract class GuidingBoltManagerMixin {

    @Shadow
    @Final
    @Mutable
    private HashMap<UUID, HashSet<Projectile>> trackedEntities;

    @Shadow
    @Final
    @Mutable
    private HashMap<ResourceKey<Level>, List<Projectile>> dirtyProjectiles;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareProjectiles(CallbackInfo ci) {
        this.trackedEntities = SharedSpellState.mapOfHashSets();
        this.dirtyProjectiles = SharedSpellState.mapOfLists();
    }
}
