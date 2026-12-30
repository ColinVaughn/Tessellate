package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.LevelEntityGetter;
import net.minecraft.world.level.entity.LevelEntityGetterAdapter;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;
import org.texboobcat.tessellate.region.RegionShardedEntityStorage;
import org.texboobcat.tessellate.region.MainThreadCalls;
import org.texboobcat.tessellate.region.SharedReadLong2ObjectMap;

import java.util.Collections;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

// Swaps the entity section storage for the sharded one. At construction, because a final
// LevelEntityGetterAdapter captures the storage, and would keep reading the old one.
@Mixin(PersistentEntitySectionManager.class)
public abstract class PersistentEntitySectionManagerMixin<T extends EntityAccess> {

    private static final Logger TESSELLATE_LOGGER = LogUtils.getLogger();

    @Shadow
    @Final
    @Mutable
    EntitySectionStorage<T> sectionStorage;

    @Shadow
    @Final
    @Mutable
    private LevelEntityGetter<T> entityGetter;

    @Shadow
    @Final
    private EntityLookup<T> visibleEntityStorage;

    @Shadow
    @Final
    @Mutable
    private Long2ObjectMap<Visibility> chunkVisibility;

    // Its type is package-private.
    @Shadow
    @Final
    @Mutable
    @SuppressWarnings("rawtypes")
    private Long2ObjectMap chunkLoadStatuses;

    @Shadow
    @Final
    @Mutable
    Set<UUID> knownUuids;

    // Workers read it in every block entity tick while the main thread loads and unloads chunks.
    @Inject(method = "<init>", at = @At("RETURN"))
    @SuppressWarnings({"rawtypes", "unchecked"})
    private void tessellate$shareLoadStatuses(CallbackInfo ci) {
        Long2ObjectMap shared = new SharedReadLong2ObjectMap();
        shared.defaultReturnValue(this.chunkLoadStatuses.defaultReturnValue());
        this.chunkLoadStatuses = shared;
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$installShardedStorage(Class<T> entityClass,
                                               LevelCallback<T> callbacks,
                                               EntityPersistentStorage<T> permanentStorage,
                                               CallbackInfo ci) {
        if (!Config.shardEntityStorage) {
            return;
        }

        // Wraps the same map, so the default return value that this constructor sets on it still
        // applies. A synchronized map is enough: nothing iterates it on the hot entity-query path.
        this.chunkVisibility = it.unimi.dsi.fastutil.longs.Long2ObjectMaps.synchronize(
            this.chunkVisibility);
        RegionShardedEntityStorage<T> sharded =
            new RegionShardedEntityStorage<>(entityClass, this.chunkVisibility, Config.sectionShift);
        this.sectionStorage = sharded;
        this.entityGetter = new LevelEntityGetterAdapter<>(this.visibleEntityStorage, sharded);

        // Written on every entity add, which entity ticking itself causes constantly, so two
        // region workers would otherwise write this set with nothing between them.
        this.knownUuids = Collections.newSetFromMap(new ConcurrentObject2ObjectMap<>());

        TESSELLATE_LOGGER.info("tessellate: entity sections sharded by region cell (shift {})",
            Config.sectionShift);
    }

    // It goes through a set of chunks that loading one changes.
    @WrapMethod(method = "processUnloads")
    private void tessellate$holdMainThreadCalls(Operation<Void> original) {
        boolean held = MainThreadCalls.beginUnloads();
        try {
            original.call();
        } finally {
            MainThreadCalls.endUnloads(held);
        }
    }

    // Not in the middle of a tick of these entities: whatever it still did to them would be lost.
    // Vanilla tries again in the next tick.
    @Inject(method = "processChunkUnload", at = @At("HEAD"), cancellable = true)
    private void tessellate$finishTickFirst(long chunkPos, CallbackInfoReturnable<Boolean> cir) {
        RegionShardedEntityStorage<T> sharded = tessellate$sharded();
        if (sharded != null) {
            sharded.leaseChunk(chunkPos);
            // Outside of unloads, the wait may have loaded this very chunk for a worker.
            if (MainThreadCalls.isUnloading() ? MainThreadCalls.keepsRegionsWaiting()
                : this.chunkVisibility.get(chunkPos) != Visibility.HIDDEN) {
                cir.setReturnValue(false);
            }
        }
    }

    @Inject(method = "addEntity", at = @At("HEAD"))
    private void tessellate$leaseEntityAdd(T entity, boolean worldGenSpawned,
                                        CallbackInfoReturnable<Boolean> cir) {
        RegionShardedEntityStorage<T> sharded = tessellate$sharded();
        if (sharded != null) {
            sharded.leaseSection(net.minecraft.core.SectionPos.asLong(entity.blockPosition()));
        }
    }

    @Inject(
        method = "updateChunkStatus(Lnet/minecraft/world/level/ChunkPos;"
            + "Lnet/minecraft/world/level/entity/Visibility;)V",
        at = @At("HEAD"))
    private void tessellate$leaseChunkStatus(net.minecraft.world.level.ChunkPos pos,
                                          Visibility visibility, CallbackInfo ci) {
        RegionShardedEntityStorage<T> sharded = tessellate$sharded();
        if (sharded != null) {
            sharded.leaseChunk(pos.toLong());
            if (!visibility.isTicking()) {
                sharded.chunkStoppedTicking(pos.toLong());
            }
        }
    }

    @Inject(method = "storeChunkSections", at = @At("HEAD"))
    private void tessellate$leaseEntitySave(long chunkPos, Consumer<T> action,
                                         CallbackInfoReturnable<Boolean> cir) {
        RegionShardedEntityStorage<T> sharded = tessellate$sharded();
        if (sharded != null) {
            sharded.leaseChunk(chunkPos);
        }
    }

    @SuppressWarnings("unchecked")
    @org.jetbrains.annotations.Nullable
    private RegionShardedEntityStorage<T> tessellate$sharded() {
        return this.sectionStorage instanceof RegionShardedEntityStorage<?> sharded
            ? (RegionShardedEntityStorage<T>) sharded
            : null;
    }
}
