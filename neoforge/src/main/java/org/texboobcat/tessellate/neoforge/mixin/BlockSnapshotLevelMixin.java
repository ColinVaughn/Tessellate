package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.neoforge.WorkerBlockSnapshots;

import java.util.ArrayList;

// See WorkerBlockSnapshots.
@Mixin(Level.class)
public abstract class BlockSnapshotLevelMixin {

    @ModifyExpressionValue(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"))
    private boolean tessellate$capturing(boolean level) {
        return WorkerBlockSnapshots.capturing(level);
    }

    @ModifyExpressionValue(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/level/Level;capturedBlockSnapshots:Ljava/util/ArrayList;"))
    private ArrayList<BlockSnapshot> tessellate$captured(ArrayList<BlockSnapshot> level) {
        return WorkerBlockSnapshots.captured(level);
    }
}
