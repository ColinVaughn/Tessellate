package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.ironsspellbooks.SharedSpellState;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.ArrayList;

// The main thread iterates this list each tick while spells add to it.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.10.1,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.api.util.CameraShakeManager", remap = false)
public abstract class CameraShakeManagerMixin {

    @Shadow
    @Final
    @Mutable
    public static ArrayList<Object> cameraShakeData;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$shareCameraShakes(CallbackInfo ci) {
        cameraShakeData = SharedSpellState.list();
    }

    // The packet keeps the list, which may change while a network thread writes it. Before 3.14.8
    // there is a second method, without a player.
    @WrapOperation(method = {"doSync()V", "doSync(Lnet/minecraft/server/level/ServerPlayer;)V"},
        at = @At(value = "FIELD", target = "Lio/redspace/ironsspellbooks/api/util/"
            + "CameraShakeManager;cameraShakeData:Ljava/util/ArrayList;"))
    private static ArrayList<Object> tessellate$copyShakes(Operation<ArrayList<Object>> original) {
        return new ArrayList<>(original.call());
    }
}
