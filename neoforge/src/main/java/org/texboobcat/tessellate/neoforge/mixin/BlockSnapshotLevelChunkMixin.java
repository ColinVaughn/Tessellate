package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.chunk.LevelChunk;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.neoforge.WorkerBlockSnapshots;

// See WorkerBlockSnapshots.
@Mixin(LevelChunk.class)
public abstract class BlockSnapshotLevelChunkMixin {

    @ModifyExpressionValue(method = "setBlockState",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"))
    private boolean tessellate$capturing(boolean level) {
        return WorkerBlockSnapshots.capturing(level);
    }
}
