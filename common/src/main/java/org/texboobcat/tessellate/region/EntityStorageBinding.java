package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.texboobcat.tessellate.mixin.accessor.PersistentEntitySectionManagerAccessor;
import org.texboobcat.tessellate.mixin.accessor.ServerLevelEntityManagerAccessor;

// Outside the mixin package, because Mixin does not allow a plain class in there to be referenced
// directly.
public final class EntityStorageBinding {

    private EntityStorageBinding() {
    }

    public static RegionShardedEntityStorage<?> shardedStorageOf(ServerLevel level) {
        PersistentEntitySectionManager<?> manager =
            ((ServerLevelEntityManagerAccessor) level).tessellate$getEntityManager();
        EntitySectionStorage<?> storage =
            ((PersistentEntitySectionManagerAccessor) manager).tessellate$getSectionStorage();
        return storage instanceof RegionShardedEntityStorage<?> sharded ? sharded : null;
    }

    @SuppressWarnings("unchecked")
    public static LevelCallback<Entity> callbacksOf(ServerLevel level) {
        PersistentEntitySectionManager<?> manager =
            ((ServerLevelEntityManagerAccessor) level).tessellate$getEntityManager();
        return (LevelCallback<Entity>)
            ((PersistentEntitySectionManagerAccessor) manager).tessellate$getCallbacks();
    }

    public static void copyTickingChunks(ServerLevel level, LongSet target) {
        PersistentEntitySectionManager<?> manager =
            ((ServerLevelEntityManagerAccessor) level).tessellate$getEntityManager();
        Long2ObjectMap<Visibility> visibility =
            ((PersistentEntitySectionManagerAccessor) manager).tessellate$getChunkVisibility();
        for (Long2ObjectMap.Entry<Visibility> entry : visibility.long2ObjectEntrySet()) {
            if (entry.getValue().isTicking()) {
                target.add(entry.getLongKey());
            }
        }
    }
}
