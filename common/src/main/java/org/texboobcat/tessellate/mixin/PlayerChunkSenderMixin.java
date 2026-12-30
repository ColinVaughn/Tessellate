package org.texboobcat.tessellate.mixin;

import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.server.network.PlayerChunkSender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Regions check whether a chunk was sent. Only the main thread changes the set, so it can iterate
// without the lock.
@Mixin(PlayerChunkSender.class)
public abstract class PlayerChunkSenderMixin {

    @Shadow
    @Final
    @Mutable
    private LongSet pendingChunks;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$sharePendingChunks(CallbackInfo ci) {
        this.pendingChunks = LongSets.synchronize(this.pendingChunks);
    }
}
