package org.texboobcat.tessellate.compat.mixin.simulated;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.create.SharedCollections;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Map;
import java.util.UUID;

// Create Aeronautics: rope holders add, remove and look up ropes in their regions while the physics
// tick iterates them.
@CompatMixin(mod = "simulated", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.blocks.rope.strand.server."
    + "ServerLevelRopeManager", remap = false)
public abstract class ServerLevelRopeManagerMixin {

    @Shadow
    @Final
    @Mutable
    private Map<UUID, Object> ropeStrands;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareRopes(CallbackInfo ci) {
        Map<UUID, Object> shared = SharedCollections.concurrentMap();
        shared.putAll(this.ropeStrands);
        this.ropeStrands = shared;
    }
}
