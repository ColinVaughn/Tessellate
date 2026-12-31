package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// NeoForge's section-change hook is an event boundary, so workers hand it to the main thread.
@Mixin(targets = "net.minecraft.world.level.entity.PersistentEntitySectionManager$Callback")
public abstract class PersistentEntityCallbackMixin {

    @WrapOperation(
        method = "onMove",
        at = @At(
            value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;"
                + "onEntityEnterSection(Lnet/minecraft/world/entity/Entity;JJ)V"))
    private void tessellate$deferSectionEvent(Entity entity, long oldSection, long newSection,
                                              Operation<Void> original) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.ENTITY_LIFECYCLE,
                () -> original.call(entity, oldSection, newSection));
            return;
        }
        original.call(entity, oldSection, newSection);
    }
}
