package org.texboobcat.tessellate.compat.mixin.modonomicon;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Advancements add to these sets from the players' regions, and the main thread empties them.
@CompatMixin(mod = "modonomicon", versions = "[1.111.2,1.124.1]")
@Pseudo
@Mixin(targets = "com.klikli_dev.modonomicon.bookstate.BookUnlockStateManager", remap = false)
public abstract class BookUnlockStateManagerMixin {

    @WrapMethod(method = "onAdvancement")
    private void tessellate$noteOnMain(ServerPlayer player, Operation<Void> original) {
        if (TessellateApi.isWorkerThread()) {
            TessellateApi.executeOnMainThread(() -> original.call(player));
        } else {
            original.call(player);
        }
    }
}
