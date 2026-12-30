package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ironsspellbooks.SharedSpellState;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.EntityLeases;

import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

// Mobs summon and lose creatures in their own regions; the main thread removes expired ones.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.14.4,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.capabilities.magic.SummonManager", remap = false)
public abstract class SummonManagerMixin {

    @Shadow
    @Final
    @Mutable
    private HashMap<UUID, List<CompoundTag>> offlineSummonersToSavedEntities;

    @Shadow
    @Final
    @Mutable
    private HashMap<UUID, UUID> summonToOwner;

    @Shadow
    @Final
    @Mutable
    private HashMap<UUID, Set<UUID>> ownerToSummons;

    @Shadow
    @Final
    @Mutable
    private PriorityQueue<Object> summonExpirations;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareSummons(CallbackInfo ci) {
        this.offlineSummonersToSavedEntities = SharedSpellState.map();
        this.summonToOwner = SharedSpellState.map();
        this.ownerToSummons = SharedSpellState.mapOfSets();
        this.summonExpirations = SharedSpellState.expirations(this.summonExpirations);
    }

    // If an owner's last summon dies in another region meanwhile, the mod drops the set the new one
    // was just added to.
    @WrapOperation(method = "startTrackingSummon", at = @At(value = "INVOKE",
        target = "Ljava/util/HashMap;computeIfAbsent(Ljava/lang/Object;"
            + "Ljava/util/function/Function;)Ljava/lang/Object;"))
    private static Object tessellate$addSummon(HashMap<Object, Set<UUID>> summons, Object owner,
                                               Function<?, ?> make, Operation<Object> original,
                                               @Local(ordinal = 1) Entity summon) {
        return SharedSpellState.addTo(summons, owner, summon.getUUID());
    }

    // Recast data tracks a player's remaining summons. The player's region or the main thread can
    // use it while a summon dies in another region.
    @WrapMethod(method = "removeFromRecastData")
    private static void tessellate$tellOwner(ServerLevel level, UUID owner, UUID summon,
                                             Operation<Void> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(
                () -> tessellate$tellLeased(level, owner, summon, original));
        } else {
            tessellate$tellLeased(level, owner, summon, original);
        }
    }

    @Unique
    private static void tessellate$tellLeased(ServerLevel level, UUID owner, UUID summon,
                                              Operation<Void> original) {
        if (level.getEntity(owner) instanceof Player player) {
            EntityLeases.lease(level, player);
        }
        original.call(level, owner, summon);
    }

    // The mod ignores the return value.
    @WrapOperation(method = "removeSummon", at = @At(value = "INVOKE", ordinal = 1,
        target = "Ljava/util/HashMap;remove(Ljava/lang/Object;)Ljava/lang/Object;"))
    private static Object tessellate$dropOwner(HashMap<Object, Set<UUID>> summons, Object owner,
                                               Operation<Object> original) {
        SharedSpellState.removeIfEmpty(summons, owner);
        return null;
    }
}
