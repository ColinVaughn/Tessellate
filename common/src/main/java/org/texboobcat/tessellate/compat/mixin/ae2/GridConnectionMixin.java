package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

// A connection joins two ME networks and splits them when removed, such as when a region adds a
// part to a cable or switches a toggle bus. See ManagedGridNodeMixin.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.me.GridConnection", remap = false)
public abstract class GridConnectionMixin {

    @WrapMethod(method = "create")
    @Coerce
    private static Object tessellate$joinOnMain(@Coerce Object from, @Coerce Object to,
            Direction side, Operation<Object> original) {
        return MainThreadCalls.onMainThread(() -> original.call(from, to, side));
    }

    @WrapMethod(method = "destroy")
    private void tessellate$splitOnMain(Operation<Void> original) {
        MainThreadCalls.onMainThread(() -> original.call());
    }
}
