package org.texboobcat.tessellate.compat.sable;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.slf4j.Logger;
import org.texboobcat.tessellate.api.WorkerChunkResolver;
import org.texboobcat.tessellate.region.MissingChunks;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Resolves region-worker reads of Sable plot chunks, which have no chunk holder. On the main
 * thread Sable's {@code ServerChunkCache} mixin answers these, but worker reads bypass it, so this
 * asks {@code SubLevelContainer} instead.
 *
 * Method handles avoid a build dependency on Sable. Sable's names aren't remapped and the
 * Minecraft parameter types are class literals that Loom remaps, so lookups work on both loaders.
 */
final class SablePlotChunks implements WorkerChunkResolver {

    static final String CONTAINER = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";
    static final String TRACKING_ENTITY = "dev.ryanhcode.sable.mixinterface.entity"
        + ".entity_sublevel_collision.EntityMovementExtension";
    static final String POSE = "dev.ryanhcode.sable.companion.math.Pose3d";
    // In chunks. A mob looks for places to walk to about this far away.
    private static final double AROUND_ENTITY = 3.0;
    private static final Logger LOGGER = LogUtils.getLogger();

    private final MethodHandle getContainer;
    private final MethodHandle inBounds;
    private final MethodHandle getChunk;
    private final MethodHandle getTrackingSubLevel;
    private final MethodHandle logicalPose;
    private final MethodHandle toPlot;

    private SablePlotChunks(MethodHandle getContainer, MethodHandle inBounds,
                            MethodHandle getChunk, MethodHandle getTrackingSubLevel,
                            MethodHandle logicalPose, MethodHandle toPlot) {
        this.getContainer = getContainer;
        this.inBounds = inBounds;
        this.getChunk = getChunk;
        this.getTrackingSubLevel = getTrackingSubLevel;
        this.logicalPose = logicalPose;
        this.toPlot = toPlot;
    }

    static SablePlotChunks create() throws ReflectiveOperationException {
        ClassLoader loader = SablePlotChunks.class.getClassLoader();
        Class<?> container = Class.forName(CONTAINER, false, loader);
        Class<?> trackingEntity = Class.forName(TRACKING_ENTITY, false, loader);
        Class<?> subLevel = Class.forName(SablePatches.SUB_LEVEL, false, loader);
        Class<?> pose = Class.forName(POSE, false, loader);
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodHandle getContainer = lookup.findStatic(container, "getContainer",
            MethodType.methodType(container, Level.class));
        MethodHandle inBounds = lookup.findVirtual(container, "inBounds",
            MethodType.methodType(boolean.class, int.class, int.class));
        MethodHandle getChunk = lookup.findVirtual(container, "getChunk",
            MethodType.methodType(LevelChunk.class,
                ChunkPos.class));
        MethodType getter = MethodType.methodType(Object.class, Object.class);
        return new SablePlotChunks(
            getContainer.asType(MethodType.methodType(Object.class, Level.class)),
            inBounds.asType(MethodType.methodType(boolean.class, Object.class, int.class,
                int.class)),
            getChunk.asType(MethodType.methodType(LevelChunk.class,
                Object.class, ChunkPos.class)),
            lookup.findVirtual(trackingEntity, "sable$getTrackingSubLevel",
                MethodType.methodType(subLevel)).asType(getter),
            lookup.findVirtual(subLevel, "logicalPose", MethodType.methodType(pose))
                .asType(getter),
            lookup.findVirtual(pose, "transformPositionInverse",
                    MethodType.methodType(Vector3d.class, Vector3d.class))
                .asType(MethodType.methodType(Vector3d.class, Object.class, Vector3d.class)));
    }

    @Override
    @Nullable
    public ChunkAccess resolve(ServerLevel level, int chunkX, int chunkZ, ChunkStatus status) {
        try {
            Object container = this.getContainer.invokeExact((Level) level);
            if (container == null) {
                return null;
            }
            if (!(boolean) this.inBounds.invokeExact(container, chunkX, chunkZ)) {
                return this.isAroundTickingEntity(level, chunkX, chunkZ)
                    ? SableHooks.emptyChunk(level) : null;
            }
            ChunkAccess chunk = (LevelChunk)
                this.getChunk.invokeExact(container, new ChunkPos(chunkX, chunkZ));
            return chunk != null ? chunk : SableHooks.emptyChunk(level);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            LOGGER.debug("tessellate: Sable plot lookup failed", e);
            return null;
        }
    }

    /**
     * Whether the chunk is in a sub-level plot, whose contents players see from around the
     * sub-level.
     */
    boolean isPlot(Level level, int chunkX, int chunkZ) {
        try {
            Object container = this.getContainer.invokeExact(level);
            return container != null
                && (boolean) this.inBounds.invokeExact(container, chunkX, chunkZ);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            LOGGER.debug("tessellate: Sable plot lookup failed", e);
            return true;
        }
    }

    private boolean isAroundTickingEntity(ServerLevel level, int chunkX, int chunkZ)
            throws Throwable {
        Entity entity = MissingChunks.ticking();
        return entity != null && entity.level() == level
            && this.isAroundOnSubLevel(entity, entity.position(), chunkX, chunkZ);
    }

    /**
     * Whether the chunk is near where the entity is on the sub-level it stands on. Sable looks
     * there for the block under the entity and for places it can walk to. After the sub-level has
     * jumped away, as in a teleport, that is far from the sub-level's blocks and can be beyond all
     * plots, where nothing is loaded.
     */
    boolean isAroundOnSubLevel(Object entity, Vec3 position, int chunkX, int chunkZ)
            throws Throwable {
        Object subLevel = this.getTrackingSubLevel.invokeExact(entity);
        if (subLevel == null) {
            return false;
        }
        Object pose = this.logicalPose.invokeExact(subLevel);
        Vector3d there = (Vector3d) this.toPlot.invokeExact(pose,
            new Vector3d(position.x, position.y, position.z));
        return Math.abs(Math.floor(there.x / 16.0) - chunkX) <= AROUND_ENTITY
            && Math.abs(Math.floor(there.z / 16.0) - chunkZ) <= AROUND_ENTITY;
    }
}
