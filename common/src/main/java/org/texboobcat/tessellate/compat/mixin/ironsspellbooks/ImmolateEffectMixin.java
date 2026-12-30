package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.create.SharedCollections;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;

// Fire spells and burning mobs change these WeakHashMaps from any region. The effect also passes
// its duration between calls in a static field.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.14.4,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.effect.ImmolateEffect", remap = false)
public abstract class ImmolateEffectMixin {

    @Shadow
    @Final
    @Mutable
    private static Map<LivingEntity, Entity> EFFECT_CREDIT;

    @Shadow
    @Final
    @Mutable
    private static Map<MobEffectInstance, Integer> DELAYED_INSTANCES;

    @Unique
    private static final ThreadLocal<Integer> TESSELLATE$DURATION = ThreadLocal.withInitial(() -> 0);

    @WrapOperation(method = "shouldApplyEffectTickThisTick", at = @At(value = "FIELD",
        opcode = Opcodes.PUTSTATIC,
        target = "Lio/redspace/ironsspellbooks/effect/ImmolateEffect;duration:I"))
    private void tessellate$keepOwnDuration(int duration, Operation<Void> original) {
        TESSELLATE$DURATION.set(duration);
    }

    @WrapOperation(method = "applyEffectTick", at = @At(value = "FIELD",
        opcode = Opcodes.GETSTATIC,
        target = "Lio/redspace/ironsspellbooks/effect/ImmolateEffect;duration:I"))
    private int tessellate$ownDuration(Operation<Integer> original) {
        return TESSELLATE$DURATION.get();
    }

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareImmolations(CallbackInfo ci) {
        EFFECT_CREDIT = new SharedCollections.SynchronizedWeakMap<>();
        DELAYED_INSTANCES = new SharedCollections.SynchronizedWeakMap<>();
    }
}
