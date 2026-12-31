package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerPlayerConnection;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.Set;

// Events, damage, equipment and the like are sent from the region of an entity, while the main thread
// updates who sees it for players of other regions.
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public abstract class TrackedEntityMixin implements TrackedEntityMap.Tracked {

    @Shadow
    @Final
    Entity entity;

    @Shadow
    @Final
    @Mutable
    private Set<ServerPlayerConnection> seenBy;

    @Shadow
    @Final
    ServerEntity serverEntity;

    @Shadow
    public abstract void updatePlayer(ServerPlayer player);

    @Unique
    private volatile boolean tessellate$tracked;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(ChunkMap map, Entity entity, int range, int interval,
                                           boolean trackDelta, CallbackInfo ci) {
        this.seenBy = ((TrackedEntityMap.Access) map).tessellate$trackedEntities().newSeenBy(this);
    }

    @Override
    public Entity tessellate$entity() {
        return this.entity;
    }

    @Override
    public Set<ServerPlayerConnection> tessellate$seenBy() {
        return this.seenBy;
    }

    @Override
    public boolean tessellate$isTracked() {
        return this.tessellate$tracked;
    }

    @Override
    public void tessellate$setTracked(boolean tracked) {
        this.tessellate$tracked = tracked;
    }

    @Override
    public ServerEntity tessellate$serverEntity() {
        return this.serverEntity;
    }

    @Override
    public void tessellate$updatePlayer(ServerPlayer player) {
        updatePlayer(player);
    }
}
