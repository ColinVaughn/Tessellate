package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Mixin;

// NeoForge adds this method and calls it when a chunk unloads. The rest is in the common mixin.
@Mixin(SectionStorage.class)
public abstract class SectionStorageMixin {

    @WrapMethod(method = "remove(J)V")
    private void tessellate$removeSection(long section, Operation<Void> original) {
        synchronized (this) {
            original.call(section);
        }
    }
}
