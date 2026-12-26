package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.Vec3;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.MissingChunks;

// A mob that was moved keeps its path, and looks for the ground at the path's next step.
@Mixin(PathNavigation.class)
public abstract class PathNavigationMixin {

    @WrapMethod(method = "getGroundY")
    private double tessellate$findGround(Vec3 step, Operation<Double> original) {
        return MissingChunks.remembering(() -> original.call(step));
    }

    @WrapMethod(method = "trimPath")
    private void tessellate$findCauldrons(Operation<Void> original) {
        MissingChunks.remembering(original::call);
    }

    // Block changes check the paths of all mobs in the level, including those another worker is
    // ticking. Vanilla reads the field several times, so it could become null in between.
    @WrapOperation(
        method = "shouldRecomputePath",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/world/entity/ai/navigation/PathNavigation;"
                + "path:Lnet/minecraft/world/level/pathfinder/Path;",
            opcode = Opcodes.GETFIELD))
    private Path tessellate$readPathOnce(PathNavigation navigation, Operation<Path> original,
                                         @Share("path") LocalRef<Path> path) {
        if (path.get() == null) {
            path.set(original.call(navigation));
        }
        return path.get();
    }
}
