package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.MainThreadCalls;

import java.util.Set;

// ME networks tick on the main thread, so a region that places, breaks or turns one of their blocks
// changes the network there.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.me.ManagedGridNode", remap = false)
public abstract class ManagedGridNodeMixin {

    @Shadow
    public abstract boolean isReady();

    @WrapMethod(method = "create")
    private void tessellate$createOnMain(Level level, BlockPos pos, Operation<Void> original) {
        MainThreadCalls.onMainThread(() -> original.call(level, pos));
    }

    @WrapMethod(method = "destroy")
    private void tessellate$destroyOnMain(Operation<Void> original) {
        if (this.isReady()) {
            MainThreadCalls.changeOnMainThread(original::call);
        } else {
            original.call();
        }
    }

    @WrapMethod(method = "setExposedOnSides(Ljava/util/Set;)Lappeng/me/ManagedGridNode;")
    @Coerce
    private Object tessellate$exposeOnMain(Set<Object> sides, Operation<Object> original) {
        if (!this.isReady()) {
            return original.call(sides);
        }
        MainThreadCalls.changeOnMainThread(() -> original.call(sides));
        return this;
    }

    @WrapMethod(method = "setGridColor(Lappeng/api/util/AEColor;)Lappeng/me/ManagedGridNode;")
    @Coerce
    private Object tessellate$colorOnMain(@Coerce Object color, Operation<Object> original) {
        if (!this.isReady()) {
            return original.call(color);
        }
        MainThreadCalls.changeOnMainThread(() -> original.call(color));
        return this;
    }
}
