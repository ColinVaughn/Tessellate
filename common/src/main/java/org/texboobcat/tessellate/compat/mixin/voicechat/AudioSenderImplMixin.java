package org.texboobcat.tessellate.compat.mixin.voicechat;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

// The plugin API's static AUDIO_SENDERS registry is a HashMap touched from plugin callbacks on
// any thread. containsKey then put stays two calls: a same-UUID double register can still both
// succeed.
@CompatMixin(mod = "voicechat", versionPrefix = "1.21.1-", versions = "[2.6.0,2.6.28]")
@Pseudo
@Mixin(targets = "de.maxhenkel.voicechat.plugins.impl.audiosender.AudioSenderImpl", remap = false)
public abstract class AudioSenderImplMixin {

    @Shadow
    @Final
    @Mutable
    private static Map<UUID, Object> AUDIO_SENDERS;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$concurrentSenders(CallbackInfo ci) {
        AUDIO_SENDERS = new ConcurrentHashMap<>();
    }
}
