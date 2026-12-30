package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// The lantern drains energy in its region while the main thread adds more from the wires.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.blocks.metal.ElectricLanternBlockEntity",
    remap = false)
public abstract class ElectricLanternBlockEntityMixin {

    @Shadow
    public int energyStorage;

    @Shadow
    @Final
    private int energyDraw;

    @WrapMethod(method = "insertEnergy")
    private void tessellate$insertLocked(int amount, Operation<Void> original) {
        synchronized (this) {
            original.call(amount);
        }
    }

    // The new value was calculated outside the lock, so calculate it again.
    @WrapOperation(method = "tickServer", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
        target = "Lblusunrize/immersiveengineering/common/blocks/metal/ElectricLanternBlockEntity;"
            + "energyStorage:I"))
    private void tessellate$drawLocked(@Coerce Object self, int left, Operation<Void> original) {
        synchronized (this) {
            original.call(self, this.energyStorage - this.energyDraw);
        }
    }
}
