package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ae2.EnergyLock;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// An ME chest lights up when it receives energy from any region. That changes its block, which the
// main thread may have to wait for. See EnergyLock.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.blockentity.storage.MEChestBlockEntity", remap = false)
public abstract class MEChestBlockEntityMixin {

    @WrapMethod(method = "recalculateDisplay")
    private void tessellate$displayLater(Operation<Void> original) {
        BlockEntity self = (BlockEntity) (Object) this;
        if (EnergyLock.isHeld() && self.getLevel() instanceof ServerLevel level) {
            TessellateApi.executeOnMainThread(level, self.getBlockPos(), () -> {
                if (!self.isRemoved()) {
                    original.call();
                }
            });
        } else {
            original.call();
        }
    }
}
