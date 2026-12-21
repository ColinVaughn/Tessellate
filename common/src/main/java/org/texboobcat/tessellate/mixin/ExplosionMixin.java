package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.CrossRegionExplosions;

import java.util.List;

// A worker's explosion breaks its own region's blocks at once and another region's on the main
// thread.
@Mixin(Explosion.class)
public abstract class ExplosionMixin {

    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    private boolean fire;

    // Every block the explosion reaches, while the worker's finalize breaks only its own.
    @Unique
    private List<BlockPos> tessellate$allToBlow;

    @Inject(method = "finalizeExplosion", at = @At("HEAD"))
    private void tessellate$splitAcrossRegions(boolean spawnParticles, CallbackInfo ci) {
        if (!(this.level instanceof ServerLevel serverLevel)) {
            return;
        }
        Explosion self = (Explosion) (Object) this;
        // Changes no block, so there is nothing to split.
        if (!self.interactsWithBlocks() && !this.fire) {
            return;
        }
        List<BlockPos> toBlow = self.getToBlow();
        CrossRegionExplosions.Split split = CrossRegionExplosions.split(serverLevel, toBlow);
        if (split == null) {
            return;
        }
        this.tessellate$allToBlow = List.copyOf(toBlow);
        CrossRegionExplosions.deferElsewhere(split.elsewhere(), blocks -> {
            // On the main thread, so this finalize breaks every block it is given.
            List<BlockPos> live = self.getToBlow();
            live.clear();
            live.addAll(blocks);
            self.finalizeExplosion(spawnParticles);
        });
        toBlow.clear();
        toBlow.addAll(split.here());
    }

    // ServerLevel.explode sends every block to clients after this returns, then clears the list
    // if the explosion breaks none.
    @Inject(method = "finalizeExplosion", at = @At("RETURN"))
    private void tessellate$restoreAllBlocks(CallbackInfo ci) {
        List<BlockPos> all = this.tessellate$allToBlow;
        if (all != null) {
            this.tessellate$allToBlow = null;
            List<BlockPos> toBlow = ((Explosion) (Object) this).getToBlow();
            toBlow.clear();
            toBlow.addAll(all);
        }
    }
}
