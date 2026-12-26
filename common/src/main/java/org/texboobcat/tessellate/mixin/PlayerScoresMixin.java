package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Score;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.Consumer;

// One player can score in two regions at once, as with an arrow that kills far away.
@Mixin(targets = "net.minecraft.world.scores.PlayerScores")
public abstract class PlayerScoresMixin {

    @WrapMethod(method = "getOrCreate")
    private Score tessellate$lockCreate(Objective objective, Consumer<Score> created,
                                        Operation<Score> original) {
        synchronized (this) {
            return original.call(objective, created);
        }
    }

    @WrapMethod(method = "get")
    private Score tessellate$lockGet(Objective objective, Operation<Score> original) {
        synchronized (this) {
            return original.call(objective);
        }
    }

    @WrapMethod(method = "remove")
    private boolean tessellate$lockRemove(Objective objective, Operation<Boolean> original) {
        synchronized (this) {
            return original.call(objective);
        }
    }
}
