package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import it.unimi.dsi.fastutil.doubles.DoubleOpenHashSet;
import it.unimi.dsi.fastutil.doubles.DoubleSet;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.texboobcat.tessellate.mixin.accessor.ChunkMapAccessor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongConsumer;

/**
 * The blocks in the way of an entity that moves very far within a tick, such as on a moving
 * structure that was thrown away. Vanilla checks every block of the box around the whole move, and
 * looks up a chunk that is not loaded for each block of it. That can take minutes. These find the
 * same blocks in less time. {@link #endingOutsideWorld} is for very fast projectiles that leave the
 * world upwards or downwards.
 */
public final class LongMoves {

    // Boxes up to this many blocks, as of any usual move, are left to vanilla.
    private static final double SMALL = 32768.0;
    // Up to this many chunks are looked up one by one. Mods can have chunks that the map of loaded
    // ones does not list.
    private static final long FEW_CHUNKS = 4096L;
    // Up to this many blocks, as of any usual move, vanilla may load the chunks on the way.
    private static final double SHORT_WAY = 64.0;
    // Beyond this, a way that is loaded can still lead out of a sub-level's plot in Sable, which
    // looks there as well.
    private static final double FAR_WAY = 512.0;

    private LongMoves() {
    }

    public static boolean isLong(AABB box) {
        return (box.getXsize() + 1.0) * (box.getYsize() + 1.0) * (box.getZsize() + 1.0) > SMALL;
    }

    /**
     * Vanilla's result for the whole move. It goes along one axis after the other, so only what is
     * in the way along each matters, and not all that is in the box around the move.
     */
    public static Vec3 alongEachAxis(Vec3 move, AABB box, BiFunction<Vec3, AABB, Vec3> collide) {
        double y = move.y == 0.0 ? 0.0 : collide.apply(new Vec3(0.0, move.y, 0.0), box).y;
        AABB now = box.move(0.0, y, 0.0);
        boolean zFirst = Math.abs(move.x) < Math.abs(move.z);
        double z = 0.0;
        if (zFirst) {
            z = collide.apply(new Vec3(0.0, 0.0, move.z), now).z;
            now = now.move(0.0, 0.0, z);
        }
        double x = move.x == 0.0 ? 0.0 : collide.apply(new Vec3(move.x, 0.0, 0.0), now).x;
        if (!zFirst && move.z != 0.0) {
            z = collide.apply(new Vec3(0.0, 0.0, move.z), now.move(x, 0.0, 0.0)).z;
        }
        return new Vec3(x, y, z);
    }

    /**
     * Whether to do without a look at the blocks on a straight way, as it is long and a chunk there
     * is not loaded. The look would load one such chunk after the other.
     */
    public static boolean isTooFarToLook(ServerLevel level, Vec3 from, Vec3 to) {
        double distance = from.distanceToSqr(to);
        if (distance <= SHORT_WAY * SHORT_WAY) {
            return false;
        }
        if (distance > FAR_WAY * FAR_WAY) {
            return true;
        }
        // Above and below the world there is nothing to load a chunk for.
        double atBottom = (level.getMinBuildHeight() - from.y) / (to.y - from.y);
        double atTop = (level.getMaxBuildHeight() - from.y) / (to.y - from.y);
        double first = 0.0;
        double last = 1.0;
        if (from.y != to.y) {
            first = Math.max(first, Math.min(atBottom, atTop));
            last = Math.min(last, Math.max(atBottom, atTop));
        } else if (level.isOutsideBuildHeight(Mth.floor(from.y))) {
            return false;
        }
        if (first >= last) {
            return false;
        }
        Vec3 toChunks = new Vec3(1.0 / 16.0, 0.0, 1.0 / 16.0);
        return BlockGetter.traverseBlocks(from.lerp(to, first).multiply(toChunks),
            from.lerp(to, last).multiply(toChunks), level,
            (in, chunk) -> in.getChunkForCollisions(chunk.getX(), chunk.getZ()) == null
                ? Boolean.TRUE : null,
            in -> Boolean.FALSE);
    }

    /**
     * Wraps a ray's block test to end the ray as a miss once it leaves the heights any world can
     * have.
     */
    public static <T, C> BiFunction<C, BlockPos, T> endingOutsideWorld(
            Vec3 from, Vec3 to, BiFunction<C, BlockPos, T> test, Function<C, T> miss) {
        if (to.y > DimensionType.MAX_Y + 1.0 && to.y > from.y) {
            return (context, pos) -> pos.getY() > DimensionType.MAX_Y
                ? miss.apply(context) : test.apply(context, pos);
        }
        if (to.y < DimensionType.MIN_Y && to.y < from.y) {
            return (context, pos) -> pos.getY() < DimensionType.MIN_Y
                ? miss.apply(context) : test.apply(context, pos);
        }
        return test;
    }

    /** The shapes that {@code search} finds in the box, some of them twice. */
    public static List<VoxelShape> shapesIn(ServerLevel level, AABB box,
                                            Function<AABB, Iterable<VoxelShape>> search) {
        List<VoxelShape> shapes = new ArrayList<>();
        forEachShape(level, box, search, shapes::add);
        return shapes;
    }

    /**
     * Of the shapes that {@code search} finds in the box, enough to have every height at which one
     * of them begins or ends. An entity tries those to step up.
     */
    public static List<VoxelShape> heightsIn(ServerLevel level, AABB box,
                                             Function<AABB, Iterable<VoxelShape>> search) {
        List<VoxelShape> shapes = new ArrayList<>();
        DoubleSet heights = new DoubleOpenHashSet();
        forEachShape(level, box, search, shape -> {
            boolean isNew = false;
            DoubleList own = shape.getCoords(Direction.Axis.Y);
            for (int i = 0; i < own.size(); i++) {
                isNew |= heights.add(own.getDouble(i));
            }
            if (isNew) {
                shapes.add(shape);
            }
        });
        return shapes;
    }

    private static void forEachShape(ServerLevel level, AABB box,
                                     Function<AABB, Iterable<VoxelShape>> search,
                                     Consumer<VoxelShape> shapes) {
        // A shape can reach one block beyond its own.
        double minY = Math.max(box.minY, level.getMinBuildHeight() - 1.0);
        double maxY = Math.min(box.maxY, level.getMaxBuildHeight() + 1.0);
        if (minY > maxY) {
            return;
        }
        int minX = SectionPos.blockToSectionCoord(Mth.floor(box.minX) - 1);
        int maxX = SectionPos.blockToSectionCoord(Mth.floor(box.maxX) + 1);
        int minZ = SectionPos.blockToSectionCoord(Mth.floor(box.minZ) - 1);
        int maxZ = SectionPos.blockToSectionCoord(Mth.floor(box.maxZ) + 1);
        AABB inHeight = new AABB(box.minX, minY, box.minZ, box.maxX, maxY, box.maxZ);
        LongSet visible = ((ChunkMapAccessor) level.getChunkSource().chunkMap)
            .tessellate$getVisibleChunkMap().keySet();
        LongConsumer shapesAt = chunk -> forEachShapeAt(level, inHeight, ChunkPos.getX(chunk),
            ChunkPos.getZ(chunk), search, shapes);
        if ((maxX - minX + 1L) * (maxZ - minZ + 1L) > Math.max(FEW_CHUNKS, visible.size())) {
            forEachOf(visible, minX, maxX, minZ, maxZ, shapesAt);
            return;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                shapesAt.accept(ChunkPos.asLong(x, z));
            }
        }
    }

    private static void forEachOf(LongSet chunks, int minX, int maxX, int minZ, int maxZ,
                                  LongConsumer action) {
        for (LongIterator it = chunks.iterator(); it.hasNext(); ) {
            long chunk = it.nextLong();
            int x = ChunkPos.getX(chunk);
            int z = ChunkPos.getZ(chunk);
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ) {
                action.accept(chunk);
            }
        }
    }

    private static void forEachShapeAt(ServerLevel level, AABB box, int chunkX, int chunkZ,
                                       Function<AABB, Iterable<VoxelShape>> search,
                                       Consumer<VoxelShape> shapes) {
        if (level.getChunkForCollisions(chunkX, chunkZ) == null) {
            return;
        }
        double minX = Math.max(box.minX, chunkX * 16.0 - 1.0);
        double maxX = Math.min(box.maxX, chunkX * 16.0 + 17.0);
        double minZ = Math.max(box.minZ, chunkZ * 16.0 - 1.0);
        double maxZ = Math.min(box.maxZ, chunkZ * 16.0 + 17.0);
        if (minX <= maxX && minZ <= maxZ) {
            search.apply(new AABB(minX, box.minY, minZ, maxX, box.maxY, maxZ)).forEach(shapes);
        }
    }
}
