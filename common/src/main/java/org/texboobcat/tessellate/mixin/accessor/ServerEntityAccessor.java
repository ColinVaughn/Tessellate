package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.server.level.ServerEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(ServerEntity.class)
public interface ServerEntityAccessor {

    @Accessor("entity")
    Entity tessellate$entity();

    @Accessor("lastPassengers")
    List<Entity> tessellate$lastPassengers();
}
