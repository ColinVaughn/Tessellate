package org.texboobcat.tessellate.compat.mixin.simulated;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.List;

// Create Aeronautics: the main_thread tag keeps magnet ticks on the main thread, but a magnet can
// still be removed in its region, such as when its block is broken.
@CompatMixin(mod = "simulated", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.blocks.redstone_magnet.MagnetMap",
    remap = false)
public abstract class MagnetMapMixin {

    @WrapMethod(method = {"addMagnet", "removeMagnet"})
    private void tessellate$changeAlone(LevelAccessor level, SectionPos section, BlockPos pos,
                                        Operation<Void> original) {
        synchronized (this) {
            original.call(level, section, pos);
        }
    }

    @WrapMethod(method = "findNearby")
    private List<Object> tessellate$findAlone(@Coerce Object context,
                                              Operation<List<Object>> original) {
        synchronized (this) {
            return original.call(context);
        }
    }
}
