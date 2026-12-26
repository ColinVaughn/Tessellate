package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomSequence;
import net.minecraft.world.RandomSequences;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.LockedRandomSource;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// The whole server shares these, and nearly every loot table draws from one: what mobs and blocks
// drop in all regions at once. Two workers that added a sequence broke the map, for good.
@Mixin(RandomSequences.class)
public abstract class RandomSequencesMixin {

    @Shadow
    @Final
    @Mutable
    private Map<ResourceLocation, RandomSequence> sequences;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$concurrentSequences(long seed, CallbackInfo ci) {
        this.sequences = new ConcurrentHashMap<>();
    }

    @WrapOperation(method = "get", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/RandomSequence;random()Lnet/minecraft/util/RandomSource;"))
    private RandomSource tessellate$oneDrawAtATime(RandomSequence sequence,
                                                   Operation<RandomSource> original) {
        return new LockedRandomSource(original.call(sequence));
    }
}
