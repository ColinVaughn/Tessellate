package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.EntityTracking;

// Vanilla flushes packets from other threads one by one, but those of the main thread once per tick.
// Not required, as network mods replace this.
@Mixin(ServerCommonPacketListenerImpl.class)
public abstract class PacketFlushMixin {

    @ModifyExpressionValue(
        method = "send(Lnet/minecraft/network/protocol/Packet;"
            + "Lnet/minecraft/network/PacketSendListener;)V",
        require = 0,
        at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/MinecraftServer;isSameThread()Z"))
    private boolean tessellate$flushWithTheTick(boolean onMainThread) {
        return onMainThread || EntityTracking.isSending();
    }
}
