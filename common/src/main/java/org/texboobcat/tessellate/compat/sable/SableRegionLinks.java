package org.texboobcat.tessellate.compat.sable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;
import org.texboobcat.tessellate.region.RegionLink;
import org.texboobcat.tessellate.region.RegionLink.Cells;
import org.texboobcat.tessellate.region.RegionLinks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.function.Consumer;

/**
 * Links each sub-level's plot to the place in the world it is at. Entities beside a sub-level
 * collide with its blocks, search the entities in its plot, step on its pressure plates and take
 * items from its hoppers, and riders move between the two, so both have to be in one region.
 */
final class SableRegionLinks implements RegionLinks.Source {

    private static final String BLOCK_BOX = "dev.ryanhcode.sable.companion.math.BoundingBox3ic";
    private static final String WORLD_BOX = "dev.ryanhcode.sable.companion.math.BoundingBox3dc";
    private static final String POSE = "dev.ryanhcode.sable.companion.math.Pose3d";
    // How far a sub-level's position may be outside its bounds before they count as out of date.
    // Less than the regions near a link reach beyond it.
    private static final double MOVED_AWAY = 16.0;
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.publicLookup();

    private final MethodHandle getContainer;
    private final MethodHandle getAllSubLevels;
    private final MethodHandle getPlot;
    private final MethodHandle getCenterChunk;
    // The bounds of a plot's blocks and of a sub-level in the world, and their minX, minZ, maxX,
    // maxZ.
    private final MethodHandle plotBounds;
    private final MethodHandle worldBounds;
    private final MethodHandle[] blockEnds;
    private final MethodHandle[] worldEnds;
    private final MethodHandle updateWorldBounds;
    private final MethodHandle getPosition;

    private SableRegionLinks() throws ReflectiveOperationException {
        ClassLoader loader = SableRegionLinks.class.getClassLoader();
        Class<?> container = Class.forName(SablePatches.SUB_LEVEL_CONTAINER, false, loader);
        Class<?> subLevel = Class.forName(SablePatches.SUB_LEVEL, false, loader);
        Class<?> plot = Class.forName(SablePatches.LEVEL_PLOT, false, loader);
        Class<?> blockBox = Class.forName(BLOCK_BOX, false, loader);
        Class<?> worldBox = Class.forName(WORLD_BOX, false, loader);
        this.getContainer = LOOKUP.findStatic(container, "getContainer",
                MethodType.methodType(container, Level.class))
            .asType(MethodType.methodType(Object.class, Level.class));
        this.getAllSubLevels = getter(container, "getAllSubLevels", List.class);
        this.getPlot = getter(subLevel, "getPlot", plot)
            .asType(MethodType.methodType(Object.class, Object.class));
        this.getCenterChunk = getter(plot, "getCenterChunk", ChunkPos.class);
        MethodType box = MethodType.methodType(Object.class, Object.class);
        this.plotBounds = getter(plot, "getBoundingBox", blockBox).asType(box);
        this.worldBounds = getter(subLevel, "boundingBox", worldBox).asType(box);
        this.blockEnds = ends(blockBox, int.class);
        this.worldEnds = ends(worldBox, double.class);
        this.updateWorldBounds = getter(subLevel, "updateBoundingBox", void.class);
        Class<?> pose = Class.forName(POSE, false, loader);
        this.getPosition = MethodHandles.filterReturnValue(
            LOOKUP.findVirtual(subLevel, "logicalPose", MethodType.methodType(pose)),
            LOOKUP.findVirtual(pose, "position", MethodType.methodType(Vector3d.class)))
            .asType(MethodType.methodType(Vector3d.class, Object.class));
    }

    static SableRegionLinks create() throws ReflectiveOperationException {
        return new SableRegionLinks();
    }

    // Not Class.getMethod: it loads the classes in the signatures of all of the class's methods,
    // and Sable's container has one that takes a ClientLevel.
    private static MethodHandle getter(Class<?> owner, String name, Class<?> result)
            throws ReflectiveOperationException {
        return LOOKUP.findVirtual(owner, name, MethodType.methodType(result))
            .asType(MethodType.methodType(result, Object.class));
    }

    private static MethodHandle[] ends(Class<?> box, Class<?> unit)
            throws ReflectiveOperationException {
        String[] names = {"minX", "minZ", "maxX", "maxZ"};
        MethodHandle[] ends = new MethodHandle[names.length];
        for (int i = 0; i < ends.length; i++) {
            ends[i] = getter(box, names[i], unit)
                .asType(MethodType.methodType(double.class, Object.class));
        }
        return ends;
    }

    @Override
    public void collect(ServerLevel level, int sectionShift, Consumer<RegionLink> links) {
        try {
            Object container = this.getContainer.invokeExact((Level) level);
            if (container == null) {
                return;
            }
            for (Object subLevel : (List<?>) this.getAllSubLevels.invokeExact(container)) {
                links.accept(this.link(subLevel, sectionShift));
                SableCollisionBox.record(subLevel, SableHooks.boundsOf(subLevel));
            }
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }

    private RegionLink link(Object subLevel, int sectionShift) throws Throwable {
        Object plot = this.getPlot.invokeExact(subLevel);
        Cells home = cells(this.plotBounds.invokeExact(plot), this.blockEnds, sectionShift);
        if (home == null) {
            ChunkPos center = (ChunkPos) this.getCenterChunk.invokeExact(plot);
            home = Cells.ofBlocks(center.getMinBlockX(), center.getMinBlockZ(),
                center.getMaxBlockX(), center.getMaxBlockZ(), sectionShift);
            return new RegionLink(subLevel, home, home);
        }
        if (this.boundsOutOfDate(subLevel)) {
            this.updateWorldBounds.invokeExact(subLevel);
        }
        Cells away = cells(this.worldBounds.invokeExact(subLevel), this.worldEnds, sectionShift);
        return new RegionLink(subLevel, home, away == null ? home : away);
    }

    // Sable computes them when the sub-level ticks. That has not happened yet if it is new, and the
    // physics or a teleport can have moved it since.
    private boolean boundsOutOfDate(Object subLevel) throws Throwable {
        Object box = this.worldBounds.invokeExact(subLevel);
        Vector3d position = (Vector3d) this.getPosition.invokeExact(subLevel);
        double minX = (double) this.worldEnds[0].invokeExact(box);
        double minZ = (double) this.worldEnds[1].invokeExact(box);
        double maxX = (double) this.worldEnds[2].invokeExact(box);
        double maxZ = (double) this.worldEnds[3].invokeExact(box);
        return minX == maxX && minZ == maxZ
            || position.x < minX - MOVED_AWAY || position.x > maxX + MOVED_AWAY
            || position.z < minZ - MOVED_AWAY || position.z > maxZ + MOVED_AWAY;
    }

    // Null for the bounds of a plot without blocks, which are inside out, and for those of a
    // sub-level that has not ticked, which are a point.
    private static Cells cells(Object box, MethodHandle[] ends, int sectionShift)
            throws Throwable {
        double minX = (double) ends[0].invokeExact(box);
        double minZ = (double) ends[1].invokeExact(box);
        double maxX = (double) ends[2].invokeExact(box);
        double maxZ = (double) ends[3].invokeExact(box);
        if (!(minX <= maxX && minZ <= maxZ) || minX == 0.0 && maxX == 0.0 && minZ == 0.0
                && maxZ == 0.0) {
            return null;
        }
        return Cells.ofBlocks(minX, minZ, maxX, maxZ, sectionShift);
    }
}
