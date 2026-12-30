package org.texboobcat.tessellate.compat.mixin.enderio;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import javax.annotation.Nullable;
import java.util.Set;

// Every mob spawn looks for obelisks here, also on workers.
@CompatMixin(mod = "enderio", versions = "[8.1.0,8.2.15-beta]")
@Pseudo
@Mixin(targets = "com.enderio.enderio.content.machines.obelisks.ObeliskAreaManager", remap = false)
public abstract class ObeliskAreaManagerMixin {

    @WrapMethod(method = {"register", "unregister", "update"})
    private void tessellate$changeAlone(@Coerce Object obelisk, Operation<Void> original) {
        synchronized (this) {
            original.call(obelisk);
        }
    }

    // Before 8.2.13 this is null if there are none.
    @WrapMethod(method = "getObelisksFor")
    @Nullable
    private Set<Object> tessellate$copyObelisks(BlockPos pos, Operation<Set<Object>> original) {
        synchronized (this) {
            Set<Object> obelisks = original.call(pos);
            return obelisks == null ? null : Set.copyOf(obelisks);
        }
    }
}
