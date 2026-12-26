package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.LongMoves;

import java.util.ArrayList;
import java.util.List;

// See LongMoves.
@Mixin(Entity.class)
public abstract class EntityLongMoveMixin {

    @WrapMethod(method = "collideBoundingBox")
    private static Vec3 tessellate$alongEachAxis(Entity entity, Vec3 move, AABB box, Level level,
                                                 List<VoxelShape> hits, Operation<Vec3> original) {
        if (level instanceof ServerLevel && LongMoves.isLong(box.expandTowards(move))) {
            return LongMoves.alongEachAxis(move, box,
                (part, from) -> original.call(entity, part, from, level, hits));
        }
        return original.call(entity, move, box, level, hits);
    }

    // Lithium has a method of its own called here, which collects the entities in the way as well.
    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 tessellate$collideOnLongMove(Entity entity, Vec3 move, AABB box, Level level,
                                              List<VoxelShape> hits, Operation<Vec3> original) {
        AABB whole = box.expandTowards(move);
        if (!(level instanceof ServerLevel) || !LongMoves.isLong(whole)) {
            return original.call(entity, move, box, level, hits);
        }
        // Lithium leaves an empty list to be filled, and uses it to step up too. Vanilla's own list,
        // which cannot be changed, has them already.
        if (hits instanceof ArrayList && hits.isEmpty()) {
            hits.addAll(level.getEntityCollisions(entity, whole));
        }
        return Entity.collideBoundingBox(entity, move, box, level, hits);
    }

    // To step up, vanilla looks at every block near the height of the entity in the whole box, for
    // the heights to try and for what is in the way at each.
    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collectColliders(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"))
    private List<VoxelShape> tessellate$heightsToStepOn(Entity entity, Level level,
                                                        List<VoxelShape> hits, AABB box,
                                                        Operation<List<VoxelShape>> original) {
        if (!(level instanceof ServerLevel serverLevel) || !LongMoves.isLong(box)) {
            return original.call(entity, level, hits, box);
        }
        List<VoxelShape> shapes = new ArrayList<>(hits);
        shapes.addAll(LongMoves.heightsIn(serverLevel, box,
            part -> level.getBlockCollisions(entity, part)));
        return shapes;
    }

    @WrapOperation(method = "collide", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;collideWithShapes(Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 tessellate$stepUpOnLongMove(Vec3 move, AABB box, List<VoxelShape> hits,
                                             Operation<Vec3> original,
                                             @Local(argsOnly = true) Vec3 whole) {
        Entity self = (Entity) (Object) this;
        // At least as long as the box above, so that its shapes are never taken for all there are.
        return self.level() instanceof ServerLevel level
            && LongMoves.isLong(tessellate$stepBox(box, whole))
            ? Entity.collideBoundingBox(self, move, box, level, hits)
            : original.call(move, box, hits);
    }

    // The box that vanilla looks for steps in, or a little more.
    @Unique
    private AABB tessellate$stepBox(AABB box, Vec3 move) {
        return box.expandTowards(move.x, ((Entity) (Object) this).maxUpStep(), move.z)
            .expandTowards(0.0, -1.0E-5F, 0.0);
    }

    @WrapOperation(method = "collectColliders", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/Level;getBlockCollisions(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/lang/Iterable;"))
    private static Iterable<VoxelShape> tessellate$inLoadedChunks(Level level, Entity entity,
                                                                  AABB box,
                                                                  Operation<Iterable<VoxelShape>> original) {
        return level instanceof ServerLevel serverLevel && LongMoves.isLong(box)
            ? LongMoves.shapesIn(serverLevel, box, part -> original.call(level, entity, part))
            : original.call(level, entity, box);
    }
}
