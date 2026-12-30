package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.compat.immersiveengineering.SignalSource;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.lang.invoke.VarHandle;

// The main thread reads a connector's signal and then marks it as read, losing any change its
// region made in between. Marking it first avoids that.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.blocks.metal.ConnectorRedstoneBlockEntity",
    remap = false)
public abstract class ConnectorRedstoneBlockEntityMixin implements SignalSource {

    @Shadow
    public boolean rsDirty;

    @Inject(method = "updateInput", at = @At("HEAD"))
    private void tessellate$markFirst(CallbackInfo ci) {
        tessellate$markRead();
    }

    @Override
    public void tessellate$markRead() {
        this.rsDirty = false;
        VarHandle.fullFence();
    }

    @WrapOperation(method = "updateInput", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
        target = "Lblusunrize/immersiveengineering/common/blocks/metal/"
            + "ConnectorRedstoneBlockEntity;rsDirty:Z"))
    private void tessellate$notAfterwards(@Coerce Object self, boolean dirty,
                                          Operation<Void> original) {
    }
}
