package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.server.PlayerAdvancements;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// A player earns some advancements where its arrow or pet is, which may be another region than its
// own. No lock around an award: a reward can run a function, which waits for the regions.
@Mixin(PlayerAdvancements.class)
public abstract class PlayerAdvancementsMixin {

    @Shadow
    @Final
    @Mutable
    private Map<AdvancementHolder, AdvancementProgress> progress;

    @Shadow
    @Final
    @Mutable
    private Set<AdvancementHolder> visible;

    @Shadow
    @Final
    @Mutable
    private Set<AdvancementHolder> progressChanged;

    @Shadow
    @Final
    @Mutable
    private Set<AdvancementNode> rootsToUpdate;

    @Unique
    private final Set<AdvancementHolder> tessellate$rewarded = ConcurrentHashMap.newKeySet();

    // Before the constructor loads the saved progress.
    @Inject(method = "<init>", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/PlayerAdvancements;load(Lnet/minecraft/server/ServerAdvancementManager;)V"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.progress = new ConcurrentHashMap<>();
        this.visible = ConcurrentHashMap.newKeySet();
        this.progressChanged = ConcurrentHashMap.newKeySet();
        this.rootsToUpdate = ConcurrentHashMap.newKeySet();
    }

    // Two regions that start it at once would each go on with their own.
    @WrapMethod(method = "getOrStartProgress")
    private AdvancementProgress tessellate$startOnce(AdvancementHolder advancement,
                                                     Operation<AdvancementProgress> original) {
        AdvancementProgress started = this.progress.get(advancement);
        if (started != null) {
            return started;
        }
        synchronized (this.progress) {
            return original.call(advancement);
        }
    }

    // Two regions can award the last two criteria at once, and both would see it done.
    @WrapOperation(method = "award", at = @At(value = "INVOKE", ordinal = 1,
        target = "Lnet/minecraft/advancements/AdvancementProgress;isDone()Z"))
    private boolean tessellate$rewardOnce(AdvancementProgress progress, Operation<Boolean> original,
                                          @Local(argsOnly = true) AdvancementHolder advancement) {
        return original.call(progress) && this.tessellate$rewarded.add(advancement);
    }

    // Before the event for it, in which a mod may award it again.
    @WrapOperation(method = "revoke", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/advancements/AdvancementProgress;revokeProgress(Ljava/lang/String;)Z"))
    private boolean tessellate$rewardAgain(AdvancementProgress progress, String criterion,
                                           Operation<Boolean> original,
                                           @Local(argsOnly = true) AdvancementHolder advancement) {
        boolean revoked = original.call(progress, criterion);
        if (revoked) {
            this.tessellate$rewarded.remove(advancement);
        }
        return revoked;
    }

    @Inject(method = "reload", at = @At("HEAD"))
    private void tessellate$forgetRewards(CallbackInfo ci) {
        this.tessellate$rewarded.clear();
    }

    // Takes out what it goes through, rather than clear the set after that: what another region
    // marks meanwhile is for the next time.
    @WrapOperation(method = "flushDirty", at = @At(value = "INVOKE",
        target = "Ljava/util/Set;iterator()Ljava/util/Iterator;"))
    private <E> Iterator<E> tessellate$takeOut(Set<E> marked, Operation<Iterator<E>> original) {
        List<E> taken = new ArrayList<>();
        for (Iterator<E> each = original.call(marked); each.hasNext(); ) {
            E one = each.next();
            each.remove();
            taken.add(one);
        }
        return taken.iterator();
    }

    @WrapOperation(method = "flushDirty", at = @At(value = "INVOKE",
        target = "Ljava/util/Set;clear()V"))
    private void tessellate$keepNew(Set<?> marked, Operation<Void> original) {
    }
}
