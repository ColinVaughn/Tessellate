package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.texboobcat.tessellate.compat.immersiveengineering.ReceivingTower;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.lang.invoke.VarHandle;

// See RadioTowerLogicMixin.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.blocks.multiblocks.logic."
    + "RadioTowerLogic$State", remap = false)
public abstract class RadioTowerStateMixin implements ReceivingTower {

    @Shadow
    private boolean receivingDirty;

    @Shadow
    private boolean sendingDirty;

    @Override
    public boolean tessellate$takeReceivingDirty() {
        boolean dirty = this.receivingDirty;
        if (dirty) {
            this.receivingDirty = false;
            VarHandle.fullFence();
        }
        return dirty;
    }

    @Override
    public boolean tessellate$takeSendingDirty() {
        boolean dirty = this.sendingDirty;
        if (dirty) {
            this.sendingDirty = false;
            VarHandle.fullFence();
        }
        return dirty;
    }
}
