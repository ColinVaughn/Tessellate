package org.texboobcat.tessellate.compat.mixin.aeronautics;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.compat.ScratchTwins;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Create Aeronautics: balloons calculate their centre of lift in one static vector, from any
// region. The other static vectors here are only used in the physics step. Older releases allocate
// a new vector.
@CompatMixin(mod = "aeronautics", versions = "[1.3.0,1.3.3]")
@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.hot_air.balloon.ServerBalloon",
    remap = false)
public abstract class ServerBalloonMixin {

    @WrapOperation(method = {"onRebuilt()V", "onHotAirAdded(Lnet/minecraft/core/BlockPos;)V",
        "onHotAirRemoved(Lnet/minecraft/core/BlockPos;)V",
        "onHotAirRemoved(Ljava/lang/Iterable;)V"},
        at = @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/content/blocks/hot_air/"
            + "balloon/ServerBalloon;POSITION_TEMP:Lorg/joml/Vector3d;"))
    private Vector3d tessellate$ownScratch(Operation<Vector3d> original) {
        return ScratchTwins.of(original.call());
    }
}
