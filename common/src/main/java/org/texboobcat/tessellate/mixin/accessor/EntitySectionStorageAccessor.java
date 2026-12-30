package org.texboobcat.tessellate.mixin.accessor;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSortedSet;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

// The sharded storage reads each shard's map, and replaces its own inherited map with a view over
// all of them, because mods read the field directly: Lithium counts mobs for the spawn cap in it.
@Mixin(EntitySectionStorage.class)
public interface EntitySectionStorageAccessor {

    @Accessor("sectionIds")
    LongSortedSet tessellate$getSectionIds();

    @Accessor("sections")
    Long2ObjectMap<? extends EntitySection<?>> tessellate$getSections();

    @Accessor("sections")
    @Mutable
    void tessellate$setSections(Long2ObjectMap<? extends EntitySection<?>> sections);
}
