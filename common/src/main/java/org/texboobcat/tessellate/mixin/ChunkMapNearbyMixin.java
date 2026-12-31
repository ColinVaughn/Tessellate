package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectCollection;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerPlayer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.region.EntityTracking;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.List;

// Limits vanilla's loops over all tracked entities to those near the players concerned. Other mods,
// such as Very Many Players, replace these loops, so nothing here is required. The priority is
// above theirs because Mixin refuses to inject into a method merged by a higher-priority mixin,
// even if not required. TrackedEntityMap only narrows a loop once tessellate$followEntity has been
// called, as that keeps it up to date.
@Mixin(value = ChunkMap.class, priority = 1500)
public abstract class ChunkMapNearbyMixin {

    @Shadow
    @Final
    private Int2ObjectMap<?> entityMap;

    @WrapMethod(method = "tick()V")
    private void tessellate$trackOnWorkers(Operation<Void> original) {
        if (!(this.entityMap instanceof TrackedEntityMap map)) {
            original.call();
            return;
        }
        EntityTracking tracking = map.tracking();
        tracking.look();
        tracking.beginSends();
        boolean failed = true;
        try {
            original.call();
            failed = false;
        } finally {
            tracking.endSends(failed);
        }
    }

    @WrapOperation(method = "tick()V", require = 0, at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerEntity;sendChanges()V"))
    private void tessellate$sendOnWorkers(ServerEntity sender, Operation<Void> original) {
        if (this.entityMap instanceof TrackedEntityMap map) {
            map.tracking().send(sender, original);
        } else {
            original.call(sender);
        }
    }

    @WrapOperation(method = "move", require = 0, at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;values()"
            + "Lit/unimi/dsi/fastutil/objects/ObjectCollection;", remap = false))
    private ObjectCollection<?> tessellate$onlyThoseNear(Int2ObjectMap<?> tracked,
            Operation<ObjectCollection<?>> original, @Local(argsOnly = true) ServerPlayer player) {
        if (tracked instanceof TrackedEntityMap map && map.tracking().lookLater(player)) {
            return ObjectLists.emptyList();
        }
        ObjectCollection<?> near = tracked instanceof TrackedEntityMap map ? map.near(player) : null;
        return near == null ? original.call(tracked) : near;
    }

    @WrapOperation(method = "tick()V", require = 0, at = @At(value = "INVOKE", ordinal = 1,
        target = "Lit/unimi/dsi/fastutil/ints/Int2ObjectMap;values()"
            + "Lit/unimi/dsi/fastutil/objects/ObjectCollection;", remap = false))
    private ObjectCollection<?> tessellate$onlyThoseNearPlayers(Int2ObjectMap<?> tracked,
            Operation<ObjectCollection<?>> original,
            @Local(ordinal = 0) List<ServerPlayer> moved) {
        ObjectCollection<?> near = tracked instanceof TrackedEntityMap map ? map.near(moved) : null;
        return near == null ? original.call(tracked) : near;
    }

    @WrapOperation(method = "tick()V", require = 0, at = @At(value = "FIELD",
        opcode = Opcodes.PUTFIELD,
        target = "Lnet/minecraft/server/level/ChunkMap$TrackedEntity;lastSectionPos:"
            + "Lnet/minecraft/core/SectionPos;"))
    private void tessellate$followEntity(@Coerce Object tracked, SectionPos section,
                                         Operation<Void> original) {
        original.call(tracked, section);
        ((TrackedEntityMap.Access) this).tessellate$trackedEntities()
            .followed(tracked, section.x(), section.z());
    }
}
