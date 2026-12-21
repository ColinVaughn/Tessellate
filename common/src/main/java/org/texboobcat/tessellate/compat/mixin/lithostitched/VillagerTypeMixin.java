package org.texboobcat.tessellate.compat.mixin.lithostitched;

import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.npc.VillagerType;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Lithostitched's own VillagerTypeMixin merges TYPE_TO_TAG_CACHE (a HashMap) into VillagerType and
// fills it from villager type lookups, which run on region workers. Replace it with a
// ConcurrentHashMap. Priority is above Lithostitched's 1000 so the field exists when this applies.
@CompatMixin(mod = "lithostitched", versions = "[1.6.8,1.8.1]")
@Mixin(value = VillagerType.class, priority = 2000)
public abstract class VillagerTypeMixin {

    // Lithostitched adds this field, so the annotation processor cannot find it in VillagerType.
    // The compat audit checks it against every Lithostitched release in range instead.
    @SuppressWarnings("target")
    @Shadow(remap = false)
    @Final
    @Mutable
    private static Map<VillagerType, TagKey<Biome>> TYPE_TO_TAG_CACHE;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$concurrentTagCache(CallbackInfo ci) {
        TYPE_TO_TAG_CACHE = new ConcurrentHashMap<>();
    }
}
