package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.entity.TamableAnimal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.compat.patch.ModEnvironment;
import org.texboobcat.tessellate.region.MissingChunks;

import java.util.concurrent.locks.ReentrantLock;

// Sable's mixin checks where a pet would teleport to with one box that all pets of all levels share.
// The pet that comes second skips the attempt instead of waiting: a pet makes ten a second, and the
// main thread may hold the lock while it waits for the region of the other.
//
// The owner may be anywhere, and be there before the chunks are. A place in a chunk that is not
// loaded is no place to stand on, and the pet tries again.
@Mixin(TamableAnimal.class)
public abstract class TamableAnimalMixin {

    @Unique
    private static final boolean TESSELLATE$SHARED_BOX =
        ModEnvironment.modVersion("sable").isPresent();

    @Unique
    private static final ReentrantLock TESSELLATE$TELEPORTING = new ReentrantLock();

    @WrapMethod(method = "maybeTeleportTo")
    private boolean tessellate$oneAtATime(int x, int y, int z, Operation<Boolean> original) {
        if (!TESSELLATE$SHARED_BOX) {
            return tessellate$teleportIfLoaded(x, y, z, original);
        }
        if (!TESSELLATE$TELEPORTING.tryLock()) {
            return false;
        }
        try {
            return tessellate$teleportIfLoaded(x, y, z, original);
        } finally {
            TESSELLATE$TELEPORTING.unlock();
        }
    }

    @Unique
    private static boolean tessellate$teleportIfLoaded(int x, int y, int z,
                                                       Operation<Boolean> original) {
        return MissingChunks.remembering(() -> original.call(x, y, z));
    }
}
