package org.texboobcat.tessellate.mixin;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.ConcurrentInt2ObjectMap;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;

import java.util.Map;
import java.util.UUID;

// The id and UUID indexes are level-wide, and region workers write them for mob deaths, item spawns
// and fired arrows. chunkVisibility stays as it is: only chunk status changes write it, on the main
// thread and never while regions run. Mods look up null UUIDs, which vanilla never finds.
@Mixin(EntityLookup.class)
public abstract class EntityLookupMixin<T extends EntityAccess> {

    private static final org.slf4j.Logger TESSELLATE_LOGGER =
        com.mojang.logging.LogUtils.getLogger();

    @Shadow
    @Final
    @Mutable
    private Int2ObjectMap<T> byId;

    @Shadow
    @Final
    @Mutable
    private Map<UUID, T> byUuid;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeIndexesConcurrent(CallbackInfo ci) {
        if (!Config.shardEntityStorage) {
            return;
        }
        this.byId = new ConcurrentInt2ObjectMap<>();
        this.byUuid = new ConcurrentObject2ObjectMap<>();
        TESSELLATE_LOGGER.info("tessellate: entity id/uuid indexes made concurrent");
    }
}
