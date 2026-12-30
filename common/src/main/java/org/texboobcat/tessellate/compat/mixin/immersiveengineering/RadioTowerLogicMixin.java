package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.immersiveengineering.ReceivingTower;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// A radio tower reads signals and then marks them as read, losing changes made in between by other
// regions, or by the main thread for its own signals. Marking them first avoids that.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.common.blocks.multiblocks.logic.RadioTowerLogic",
    remap = false)
public abstract class RadioTowerLogicMixin {

    @WrapOperation(method = "tickServer", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
        target = "Lblusunrize/immersiveengineering/common/blocks/multiblocks/logic/"
            + "RadioTowerLogic$State;receivingDirty:Z"))
    private boolean tessellate$markFirst(@Coerce Object state, Operation<Boolean> original) {
        return state instanceof ReceivingTower tower ? tower.tessellate$takeReceivingDirty()
            : original.call(state);
    }

    @WrapOperation(method = "tickServer", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
        target = "Lblusunrize/immersiveengineering/common/blocks/multiblocks/logic/"
            + "RadioTowerLogic$State;sendingDirty:Z"))
    private boolean tessellate$markSentFirst(@Coerce Object state, Operation<Boolean> original) {
        return state instanceof ReceivingTower tower ? tower.tessellate$takeSendingDirty()
            : original.call(state);
    }

    @WrapOperation(method = "tickServer", at = {
        @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lblusunrize/immersiveengineering/common/blocks/multiblocks/logic/"
                + "RadioTowerLogic$State;receivingDirty:Z"),
        @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lblusunrize/immersiveengineering/common/blocks/multiblocks/logic/"
                + "RadioTowerLogic$State;sendingDirty:Z")})
    private void tessellate$notAfterwards(@Coerce Object state, boolean dirty,
                                          Operation<Void> original) {
        if (!(state instanceof ReceivingTower)) {
            original.call(state, dirty);
        }
    }
}
