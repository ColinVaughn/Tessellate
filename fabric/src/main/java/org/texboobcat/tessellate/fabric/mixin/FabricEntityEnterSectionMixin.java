package org.texboobcat.tessellate.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.architectury.event.events.common.EntityEvent;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

@Mixin(targets = "dev.architectury.hooks.level.entity.fabric.EntityHooksImpl$1")
public abstract class FabricEntityEnterSectionMixin {

    @WrapOperation(
        method = "onMove",
        at = @At(
            value = "INVOKE",
            target = "Ldev/architectury/event/events/common/EntityEvent$EnterSection;"
                + "enterSection(Lnet/minecraft/world/entity/Entity;IIIIII)V"))
    private void tessellate$deferSectionEvent(EntityEvent.EnterSection event, Entity entity,
            int sectionX, int sectionY, int sectionZ, int previousX, int previousY,
            int previousZ, Operation<Void> original) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE,
                () -> original.call(event, entity, sectionX, sectionY, sectionZ,
                    previousX, previousY, previousZ));
            return;
        }
        original.call(event, entity, sectionX, sectionY, sectionZ,
            previousX, previousY, previousZ);
    }
}
