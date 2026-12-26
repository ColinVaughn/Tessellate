package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// The sharded storage is made in the constructor of PersistentEntitySectionManager, which does not
// know its level, so it is bound to the level once the level has loaded.
@Mixin(ServerLevel.class)
public interface ServerLevelEntityManagerAccessor {

    @Accessor("entityManager")
    PersistentEntitySectionManager<?> tessellate$getEntityManager();
}
