package org.texboobcat.tessellate.compat.mixin.voicechat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.voicechat.VoiceChatHops;

import java.util.UUID;

// Keepalive timeout runs on the voice thread: the reconnect, the disconnect event and the plugin
// callback hop to the server thread in order. The lambda is javac-named: $3 in 2.6.0 to 2.6.26,
// $5 in 2.6.27 and 2.6.28. Targets name the method without a descriptor, which would carry
// Minecraft types that differ per loader.
@CompatMixin(mod = "voicechat", versionPrefix = "1.21.1-", versions = "[2.6.0,2.6.28]")
@Pseudo
@Mixin(targets = "de.maxhenkel.voicechat.voice.server.Server", remap = false)
public abstract class ServerKeepAliveMixin {

    @Shadow
    @Final
    private MinecraftServer server;

    @WrapOperation(method = {"lambda$sendKeepAlives$3", "lambda$sendKeepAlives$5"},
        at = @At(value = "INVOKE", target =
            "Lde/maxhenkel/voicechat/voice/server/ServerVoiceEvents;initializePlayerConnection"))
    private void tessellate$reconnectOnMain(@Coerce Object events, ServerPlayer player,
                                            Operation<Void> original) {
        VoiceChatHops.forPlayer(player, current -> original.call(events, current));
    }

    @WrapOperation(method = {"lambda$sendKeepAlives$3", "lambda$sendKeepAlives$5"},
        at = @At(value = "INVOKE", target =
            "Lde/maxhenkel/voicechat/intercompatibility/CommonCompatibilityManager;emitServerVoiceChatDisconnectedEvent"))
    private void tessellate$disconnectEventOnMain(@Coerce Object manager, UUID player,
                                                  Operation<Void> original) {
        VoiceChatHops.byId(this.server, player, () -> original.call(manager, player));
    }

    @WrapOperation(method = {"lambda$sendKeepAlives$3", "lambda$sendKeepAlives$5"},
        at = @At(value = "INVOKE", target =
            "Lde/maxhenkel/voicechat/plugins/PluginManager;onPlayerDisconnected"))
    private void tessellate$disconnectCallbackOnMain(@Coerce Object manager, UUID player,
                                                     Operation<Void> original) {
        VoiceChatHops.byId(this.server, player, () -> original.call(manager, player));
    }
}
