package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.List;

// Workers have their own list. Other threads keep NeoForge's, which other mods can also use.
@Mixin(Block.class)
public abstract class BlockDropCaptureMixin {
    @Unique
    private static final ThreadLocal<List<ItemEntity>> TESSELLATE$CAPTURED_DROPS = new ThreadLocal<>();

    @WrapWithCondition(method = {"beginCapturingDrops", "stopCapturingDrops"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;", opcode = Opcodes.PUTSTATIC))
    private static boolean tessellate$setCapturedDrops(List<ItemEntity> drops) {
        if (!RegionWorkers.isWorkerThread()) {
            return true;
        }
        if (drops == null) {
            TESSELLATE$CAPTURED_DROPS.remove();
        } else {
            TESSELLATE$CAPTURED_DROPS.set(drops);
        }
        return false;
    }

    @ModifyExpressionValue(method = {"popResource", "stopCapturingDrops"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;", opcode = Opcodes.GETSTATIC))
    private static List<ItemEntity> tessellate$getCapturedDrops(List<ItemEntity> captured) {
        return RegionWorkers.isWorkerThread() ? TESSELLATE$CAPTURED_DROPS.get() : captured;
    }
}
