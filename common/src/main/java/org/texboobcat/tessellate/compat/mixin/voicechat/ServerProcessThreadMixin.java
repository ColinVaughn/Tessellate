package org.texboobcat.tessellate.compat.mixin.voicechat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.voicechat.VoiceChatHops;

// The voice thread posts the connected event and the plugin callback itself. Both reach player
// and world state, so hop them to the server thread. The player lookup stays on the voice thread.
@CompatMixin(mod = "voicechat", versionPrefix = "1.21.1-", versions = "[2.6.0,2.6.28]")
@Pseudo
@Mixin(targets = "de.maxhenkel.voicechat.voice.server.Server$ProcessThread", remap = false)
public abstract class ServerProcessThreadMixin {

    @WrapOperation(method = "run", at = @At(value = "INVOKE", target =
        "Lde/maxhenkel/voicechat/intercompatibility/CommonCompatibilityManager;emitServerVoiceChatConnectedEvent"))
    private void tessellate$connectedEventOnMain(@Coerce Object manager, ServerPlayer player,
                                                 Operation<Void> original) {
        VoiceChatHops.forPlayer(player, current -> original.call(manager, current));
    }

    @WrapOperation(method = "run", at = @At(value = "INVOKE", target =
        "Lde/maxhenkel/voicechat/plugins/PluginManager;onPlayerConnected"))
    private void tessellate$connectedCallbackOnMain(@Coerce Object manager, ServerPlayer player,
                                                    Operation<Void> original) {
        VoiceChatHops.forPlayer(player, current -> original.call(manager, current));
    }
}
