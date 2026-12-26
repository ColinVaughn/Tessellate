package org.texboobcat.tessellate.compat.sable;

import com.google.common.collect.MapMaker;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.texboobcat.tessellate.region.CarriedEntities;
import org.texboobcat.tessellate.region.MissingChunks;
import org.texboobcat.tessellate.region.RegionLinks;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Remembers how each sub-level moved in the last ticks. Sable moves an entity by the latest of
 * these whenever the entity ticks; see {@link CarriedEntities}.
 */
final class SableCarry implements CarriedEntities.Carrier {

    private static final String POSE = "dev.ryanhcode.sable.companion.math.Pose3dc";
    private static final String ENTITY = "dev.ryanhcode.sable.mixinterface.EntityExtension";
    @Nullable
    private static volatile SableCarry instance;

    // By identity.
    private final Map<Object, Movements> moved =
        new MapMaker().weakKeys().makeMap();
    private final MethodHandle getTrackingSubLevel;
    private final MethodHandle lastPose;
    private final MethodHandle logicalPose;
    private final MethodHandle rotationPoint;
    private final MethodHandle toMatrix;
    private final MethodHandle collide;

    private SableCarry() throws ReflectiveOperationException {
        ClassLoader loader = SableCarry.class.getClassLoader();
        Class<?> subLevel = Class.forName(SablePatches.SUB_LEVEL, false, loader);
        Class<?> pose = Class.forName(POSE, false, loader);
        Class<?> movablePose = Class.forName(SablePlotChunks.POSE, false, loader);
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodType getter = MethodType.methodType(Object.class, Object.class);
        this.getTrackingSubLevel = lookup.findVirtual(
            Class.forName(SablePlotChunks.TRACKING_ENTITY, false, loader),
            "sable$getTrackingSubLevel", MethodType.methodType(subLevel)).asType(getter);
        this.lastPose = lookup.findVirtual(subLevel, "lastPose", MethodType.methodType(pose))
            .asType(getter);
        this.logicalPose = lookup.findVirtual(subLevel, "logicalPose",
            MethodType.methodType(movablePose)).asType(getter);
        this.rotationPoint = lookup.findVirtual(pose, "rotationPoint",
                MethodType.methodType(Vector3dc.class))
            .asType(MethodType.methodType(Vector3dc.class, Object.class));
        this.toMatrix = lookup.findVirtual(pose, "bakeIntoMatrix",
                MethodType.methodType(Matrix4d.class, Matrix4d.class))
            .asType(MethodType.methodType(Matrix4d.class, Object.class, Matrix4d.class));
        this.collide = lookup.findVirtual(Class.forName(ENTITY, false, loader),
                "sable$vanillaCollide", MethodType.methodType(Vec3.class, Vec3.class))
            .asType(MethodType.methodType(Vec3.class, Object.class, Vec3.class));
    }

    static SableCarry create() throws ReflectiveOperationException {
        SableCarry carry = new SableCarry();
        instance = carry;
        return carry;
    }

    /** Main thread, after the sub-levels moved and before {@code RegionLinks.update}. */
    static void record(ServerLevel level, List<?> subLevels) {
        SableCarry carry = instance;
        int tick = carry == null ? 0 : CarriedEntities.nextTick(level);
        if (tick == 0) {
            return;
        }
        for (Object subLevel : subLevels) {
            carry.record(subLevel, tick);
        }
    }

    void record(Object subLevel, int tick) {
        try {
            Object lastPose = (Object) this.lastPose.invokeExact(subLevel);
            Vector3dc center = (Vector3dc) this.rotationPoint.invokeExact(lastPose);
            // Not known yet when the sub-level is new. Its next movement is the first.
            if (center.lengthSquared() <= 0.0) {
                return;
            }
            Matrix4d before = (Matrix4d) this.toMatrix.invokeExact(lastPose, new Matrix4d());
            Matrix4d after = (Matrix4d) this.toMatrix.invokeExact(
                (Object) this.logicalPose.invokeExact(subLevel), new Matrix4d());
            if (!before.equals(after)) {
                this.moved.computeIfAbsent(subLevel, key -> new Movements())
                    .add(tick, after.mul(before.invertAffine()));
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void adjust(Entity entity, int last, int now, boolean teleported) {
        // Sable moves only what moves itself here, not what a player's client steers.
        if (!entity.isControlledByLocalInstance()) {
            return;
        }
        try {
            Object subLevel = (Object) this.getTrackingSubLevel.invokeExact((Object) entity);
            Movements moved = subLevel == null ? null : this.moved.get(subLevel);
            if (moved != null) {
                this.adjust(entity, subLevel, moved, last, now, teleported);
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private void adjust(Entity entity, Object subLevel, Movements moved, int last, int now,
                        boolean teleported) throws Throwable {
        Vec3 movement = moved.between(entity.position(), last, now);
        if (movement == null || teleported
            && !isOn(entity, subLevel, moved.between(entity.position(), last, now + 1))) {
            return;
        }
        Vec3 allowed = last == now ? movement : MissingChunks.alongTheWay(() ->
            this.collide(entity, movement));
        entity.setPos(entity.position().add(allowed));
    }

    // Sable finds out whether a teleported entity has left the sub-level only in its next tick.
    private boolean isOn(Entity entity, Object subLevel, @Nullable Vec3 movement)
            throws Throwable {
        SableCollisionBox.Bounds bounds = SableCollisionBox.boundsFor(RegionLinks.limit(),
            subLevel, SableHooks::boundsOf);
        if (bounds == null) {
            return false;
        }
        Vec3 now = movement == null ? entity.position() : entity.position().add(movement);
        Vector3d at = ((Matrix4d) this.toMatrix.invokeExact(
            (Object) this.logicalPose.invokeExact(subLevel), new Matrix4d())).invertAffine()
            .transformPosition(new Vector3d(now.x, now.y, now.z));
        // Half the diagonal, as the sub-level may be turned.
        double reach = entity.getBbWidth() * 0.71;
        BlockPos min = BlockPos.containing(at.x - reach, at.y - 2.0, at.z - reach);
        BlockPos max = BlockPos.containing(at.x + reach, at.y, at.z + reach);
        return MissingChunks.remembering(() -> {
            for (BlockPos pos : bounds.within(min, max)) {
                if (!entity.level().getBlockState(pos).isAir()) {
                    return true;
                }
            }
            return false;
        });
    }

    private Vec3 collide(Entity entity, Vec3 movement) {
        try {
            return (Vec3) this.collide.invokeExact((Object) entity, movement);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    /** How a sub-level moved in the last ticks, from world position to world position. */
    static final class Movements {

        // Twice what an entity misses in a region that ticks at the lowest rate, 1/64.
        private static final int KEPT = 128;

        private record Step(int tick, Matrix4d movement) {
        }

        private final AtomicReferenceArray<Step> steps = new AtomicReferenceArray<>(KEPT);

        void add(int tick, Matrix4d movement) {
            this.steps.set(tick % KEPT, new Step(tick, movement));
        }

        /** What to move an entity at {@code from} by, or null if nothing or if too long ago. */
        @Nullable
        Vec3 between(Vec3 from, int last, int now) {
            if (now - last > KEPT) {
                return null;
            }
            Vector3d position = new Vector3d(from.x, from.y, from.z);
            if (last == now) {
                Step step = this.in(now);
                if (step != null) {
                    step.movement.invertAffine(new Matrix4d()).transformPosition(position);
                }
            } else {
                for (int tick = last + 1; tick < now; tick++) {
                    Step step = this.in(tick);
                    if (step != null) {
                        step.movement.transformPosition(position);
                    }
                }
            }
            Vec3 movement = new Vec3(position.x - from.x, position.y - from.y,
                position.z - from.z);
            return movement.lengthSqr() == 0.0 ? null : movement;
        }

        @Nullable
        private Step in(int tick) {
            Step step = this.steps.get(tick % KEPT);
            return step != null && step.tick == tick ? step : null;
        }
    }
}
