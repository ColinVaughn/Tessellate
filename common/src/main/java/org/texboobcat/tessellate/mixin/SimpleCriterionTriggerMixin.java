package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.advancements.CriterionTrigger;
import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.server.PlayerAdvancements;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// There is one of each trigger for the whole server. Players earn advancements in different regions
// at once, and so does one whose arrow or pet is in another region. Vanilla drops the set of a
// player once it is empty, which must not lose a listener that is added at that moment.
@Mixin(SimpleCriterionTrigger.class)
public abstract class SimpleCriterionTriggerMixin {

    @Shadow
    @Final
    @Mutable
    private Map<PlayerAdvancements, Set<CriterionTrigger.Listener<?>>> players;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.players = new ConcurrentHashMap<>();
    }

    @WrapMethod(method = "addPlayerListener")
    private void tessellate$addListener(PlayerAdvancements player,
                                        CriterionTrigger.Listener<?> listener,
                                        Operation<Void> original) {
        this.players.compute(player, (key, listeners) -> {
            Set<CriterionTrigger.Listener<?>> added =
                listeners == null ? ConcurrentHashMap.newKeySet() : listeners;
            added.add(listener);
            return added;
        });
    }

    @WrapMethod(method = "removePlayerListener")
    private void tessellate$removeListener(PlayerAdvancements player,
                                           CriterionTrigger.Listener<?> listener,
                                           Operation<Void> original) {
        this.players.computeIfPresent(player, (key, listeners) -> {
            listeners.remove(listener);
            return listeners.isEmpty() ? null : listeners;
        });
    }
}
