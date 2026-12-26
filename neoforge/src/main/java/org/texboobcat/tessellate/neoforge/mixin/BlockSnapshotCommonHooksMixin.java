package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.texboobcat.tessellate.neoforge.WorkerBlockSnapshots;

import java.util.ArrayList;

// For items a block uses on a worker. See WorkerBlockSnapshots.
@Mixin(value = CommonHooks.class, remap = false)
public abstract class BlockSnapshotCommonHooksMixin {

    @Redirect(method = "onPlaceItemIntoWorld",
        at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/level/Level;captureBlockSnapshots:Z"))
    private static void tessellate$setCapturing(Level level, boolean value) {
        WorkerBlockSnapshots.setCapturing(level, value);
    }

    @Redirect(method = "onPlaceItemIntoWorld",
        at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lnet/minecraft/world/level/Level;restoringBlockSnapshots:Z"))
    private static void tessellate$setRestoring(Level level, boolean value) {
        WorkerBlockSnapshots.setRestoring(level, value);
    }

    @ModifyExpressionValue(method = "onPlaceItemIntoWorld",
        at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
            target = "Lnet/minecraft/world/level/Level;capturedBlockSnapshots:Ljava/util/ArrayList;"))
    private static ArrayList<BlockSnapshot> tessellate$captured(ArrayList<BlockSnapshot> level) {
        return WorkerBlockSnapshots.captured(level);
    }
}
