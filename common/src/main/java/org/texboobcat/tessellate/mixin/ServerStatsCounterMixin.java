package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stat;
import net.minecraft.stats.StatsCounter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Set;

// A region counts a kill of a player's arrow while the main thread sends the player the stats.
@Mixin(ServerStatsCounter.class)
public abstract class ServerStatsCounterMixin extends StatsCounter {

    @Shadow
    @Final
    private Set<Stat<?>> dirty;

    @WrapOperation(method = "setValue", at = @At(value = "INVOKE",
        target = "Ljava/util/Set;add(Ljava/lang/Object;)Z"))
    private boolean tessellate$markUnderLock(Set<Object> dirty, Object stat,
                                             Operation<Boolean> original) {
        synchronized (this.dirty) {
            return original.call(dirty, stat);
        }
    }

    @WrapMethod(method = "getDirty")
    private Set<Stat<?>> tessellate$takeUnderLock(Operation<Set<Stat<?>>> original) {
        synchronized (this.dirty) {
            return original.call();
        }
    }

    // A player who leaves is saved while an arrow of theirs can still hit in another region.
    @WrapMethod(method = "toJson")
    private String tessellate$writeUnderLock(Operation<String> original) {
        synchronized (this.stats) {
            return original.call();
        }
    }

    // The map of stats is its own lock, which going through it needs.
    @WrapMethod(method = "markAllDirty")
    private void tessellate$markAllUnderLock(Operation<Void> original) {
        synchronized (this.stats) {
            synchronized (this.dirty) {
                original.call();
            }
        }
    }
}
