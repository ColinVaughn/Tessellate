package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import java.lang.ref.WeakReference;

public final class RedstoneUpdates {
    // Reused per worker, so a cache miss on the hot neighbour-update path allocates nothing unless
    // the level changes. The level is held weakly: worker threads outlive unloaded levels.
    private static final class CheckedArea {
        private WeakReference<Level> level = new WeakReference<>(null);
        private RegionThreadContext.Binding binding;
        private int minX;
        private int maxX;
        private int minZ;
        private int maxZ;

        boolean contains(Level world, RegionThreadContext.Binding task,
                         int x0, int x1, int z0, int z1) {
            return this.binding == task && this.level.get() == world
                && x0 >= this.minX && x1 <= this.maxX && z0 >= this.minZ && z1 <= this.maxZ;
        }

        void set(Level world, RegionThreadContext.Binding task, int x0, int x1, int z0, int z1) {
            if (this.level.get() != world) {
                this.level = new WeakReference<>(world);
            }
            this.binding = task;
            this.minX = x0;
            this.maxX = x1;
            this.minZ = z0;
            this.maxZ = z1;
        }
    }

    // Only owned FULL chunks are cached: unload and scheduler rehoming wait for their worker.
    // Binding identity changes on every task, even when a worker runs the same region again.
    // One rectangle per worker; expand only if profiling shows alternating-area misses.
    private static final ThreadLocal<CheckedArea> CHECKED = ThreadLocal.withInitial(CheckedArea::new);

    private RedstoneUpdates() { }

    // A batch moves one block; rails search eight more and inspect the far rail's neighbors.
    // A missing chunk needs vanilla's main-thread load, not an aborted or discarded update.
    public static boolean canRun(Level level, BlockPos pos) {
        return canRun(level, pos, 10);
    }

    public static boolean canRun(Level level, BlockPos pos, int radius) {
        if (!RegionWorkers.isWorkerThread()) {
            return true;
        }
        var binding = RegionThreadContext.currentBinding();
        if (binding == null) {
            return false;
        }
        int minX = (pos.getX() - radius) >> 4;
        int maxX = (pos.getX() + radius) >> 4;
        int minZ = (pos.getZ() - radius) >> 4;
        int maxZ = (pos.getZ() + radius) >> 4;
        CheckedArea checked = CHECKED.get();
        if (checked.contains(level, binding, minX, maxX, minZ, maxZ)) {
            return true;
        }
        if (!(level.getBlockTicks() instanceof RegionalLevelTicks<?> ticks)
            || !(level instanceof ServerLevel server)) {
            return false;
        }
        LevelRegionIndex index = RegionTracker.index(server);
        if (index == null || !index.levelKey().equals(binding.levelKey())
            || !checkChunks(level, binding.region(), ticks, minX, maxX, minZ, maxZ)) {
            return false;
        }
        checked.set(level, binding, minX, maxX, minZ, maxZ);
        return true;
    }

    private static boolean checkChunks(Level level, Region region, RegionalLevelTicks<?> ticks,
                                       int minX, int maxX, int minZ, int maxZ) {
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!ticks.isOwnedBy(ChunkPos.asLong(x, z), region)
                    || level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    // Replays once the source region and every region around the target are idle, the same area
    // canRun checked. Waiting for all regions instead would turn every edge update into a
    // server-wide barrier and undo async mode whenever any region overran.
    public static void defer(Level level, BlockPos pos, int radius, Runnable update) {
        if (!(level instanceof ServerLevel server)) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                update);
            return;
        }
        int minX = (pos.getX() - radius) >> 4;
        int maxX = (pos.getX() + radius) >> 4;
        int minZ = (pos.getZ() - radius) >> 4;
        int maxZ = (pos.getZ() + radius) >> 4;
        DeferredMainThreadWork.deferWhen(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> areaIdle(server, minX, maxX, minZ, maxZ), update);
    }

    public static void defer(Level level, BlockPos pos, Runnable update) {
        defer(level, pos, 10, update);
    }

    private static boolean areaIdle(ServerLevel level, int minX, int maxX, int minZ, int maxZ) {
        LevelRegionIndex index = RegionTracker.index(level);
        if (index == null) {
            return !RegionWorkers.anyTaskInFlight();
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!index.chunkIdle(ChunkPos.asLong(x, z))) {
                    return false;
                }
            }
        }
        return true;
    }
}
