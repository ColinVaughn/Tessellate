package org.texboobcat.tessellate.mixin;

import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.pathfinder.Node;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.RegionWorkers;

// The dragon keeps the heights it flies at around the island from its first tick on. Vanilla loads
// the chunks for that. A worker cannot, so the dragon looks again until all of them are there.
@Mixin(EnderDragon.class)
public abstract class EnderDragonMixin {

    // The nodes are up to 60 blocks from the center.
    @Unique
    private static final int TESSELLATE$NODE_RANGE = 60;

    @Shadow
    @Final
    private Node[] nodes;

    @Unique
    private boolean tessellate$heightsMissing;

    @Inject(method = "findClosestNode()I", at = @At("HEAD"))
    private void tessellate$lookAgain(CallbackInfoReturnable<Integer> cir) {
        if (this.tessellate$heightsMissing) {
            this.nodes[0] = null;
        }
        if (this.nodes[0] == null) {
            this.tessellate$heightsMissing = RegionWorkers.isWorkerThread()
                && !((EnderDragon) (Object) this).level().hasChunksAt(-TESSELLATE$NODE_RANGE,
                    -TESSELLATE$NODE_RANGE, TESSELLATE$NODE_RANGE, TESSELLATE$NODE_RANGE);
        }
    }
}
