package org.texboobcat.tessellate.compat.mixin.aeronautics;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.compat.ScratchTwins;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Create Aeronautics: all propellers calculate their push in the same static vectors. The fields
// are final, so the methods below only read them.
@CompatMixin(mod = "aeronautics", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.propeller.behaviour."
    + "PropellerActorBehaviour", remap = false)
public abstract class PropellerActorBehaviourMixin {

    @WrapOperation(method = {"pushEntities", "spawnParticles", "createHitParticle"}, require = 0,
        at = {
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;STORED_MUT_POS:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;STORED_TRANSFORMED_THRUST:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;TEMP_CLIP_START:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;TEMP_CLIP_END:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;globalThrust:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;relativeDiff:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;normal:"
                + "Lorg/joml/Vector3d;"),
            @At(value = "FIELD", target = "Ldev/eriksonn/aeronautics/"
                + "content/blocks/propeller/behaviour/PropellerActorBehaviour;particleVelocity:"
                + "Lorg/joml/Vector3d;")
        })
    private Vector3d tessellate$ownScratch(Operation<Vector3d> original) {
        return ScratchTwins.of(original.call());
    }
}
