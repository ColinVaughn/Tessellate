package org.texboobcat.tessellate.compat.mixin.modernindustrialization;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import javax.annotation.Nullable;
import java.util.Set;

// Multiblock machines register here from their regions. Two registering at once could lose one, and
// unregistering it later failed ("tSet" is null).
@CompatMixin(mod = "modern_industrialization", versions = "[2.5.0,2.5.14]")
@Pseudo
@Mixin(targets = "aztech.modern_industrialization.machines.multiblocks.world.ChunkPosMultiMap",
    remap = false)
public abstract class ChunkPosMultiMapMixin {

    @WrapMethod(method = {"add", "remove"})
    private void tessellate$changeAlone(LevelAccessor level, ChunkPos pos, Object listener,
                                        Operation<Void> original) {
        synchronized (this) {
            original.call(level, pos, listener);
        }
    }

    @WrapMethod(method = "get")
    @Nullable
    private Set<Object> tessellate$copyListeners(LevelAccessor level, ChunkPos pos,
                                                 Operation<Set<Object>> original) {
        synchronized (this) {
            Set<Object> listeners = original.call(level, pos);
            return listeners == null ? null : Set.copyOf(listeners);
        }
    }
}
