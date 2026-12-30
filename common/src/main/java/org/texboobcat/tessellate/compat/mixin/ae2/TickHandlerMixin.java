package org.texboobcat.tessellate.compat.mixin.ae2;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.function.Consumer;

// The main thread drains these plain collections every tick.
@CompatMixin(mod = "ae2", versions = "[19.0.20-beta,19.2.20]")
@Pseudo
@Mixin(targets = "appeng.hooks.ticking.TickHandler", remap = false)
public abstract class TickHandlerMixin {

    @WrapMethod(method = "addCallable(Lnet/minecraft/world/level/LevelAccessor;"
        + "Lappeng/util/ILevelRunnable;)V")
    private void tessellate$addCallableOnMain(LevelAccessor level, @Coerce Object call,
                                              Operation<Void> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(() -> original.call(level, call));
        } else {
            original.call(level, call);
        }
    }

    @WrapMethod(method = "addInit")
    private void tessellate$addInitOnMain(BlockEntity blockEntity, Consumer<Object> init,
                                          Operation<Void> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(() -> original.call(blockEntity, init));
        } else {
            original.call(blockEntity, init);
        }
    }
}
