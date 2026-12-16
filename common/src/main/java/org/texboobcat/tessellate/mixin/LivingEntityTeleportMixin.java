package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.SectionPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.InlineTeleports;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.RegionWorkers;

// See InlineTeleports.
@Mixin(LivingEntity.class)
public abstract class LivingEntityTeleportMixin {

    @WrapMethod(method = "randomTeleport")
    private boolean tessellate$randomTeleportOnWorker(double x, double y, double z,
                                                    boolean broadcastTeleport,
                                                    Operation<Boolean> original) {
        if (!Config.asyncRegionLoops || !RegionWorkers.isWorkerThread()) {
            return original.call(x, y, z, broadcastTeleport);
        }
        // Unsafe to check from this thread; fail like an unsafe spot so callers try elsewhere.
        if (!LevelRegionIndex.boundRegionOwns(ChunkPos.asLong(
                SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z)))) {
            return false;
        }
        return InlineTeleports.run(() -> original.call(x, y, z, broadcastTeleport));
    }
}
