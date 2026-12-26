package org.texboobcat.tessellate.region;

import net.minecraft.core.BlockPos;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

// Regions drain this queue concurrently, so a drain only ever removes the tasks it owns. Tasks
// belonging to other regions stay where they are: their owner cannot miss them, and each owner
// runs its tasks in submission order.
final class RegionalTaskQueue {

    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();

    private static final class Task {
        private final BlockPos pos;
        private final Runnable work;
        private final long sequence;
        private final AtomicBoolean claimed = new AtomicBoolean();

        private Task(BlockPos pos, Runnable work, long sequence) {
            this.pos = pos;
            this.work = work;
            this.sequence = sequence;
        }
    }

    private final Queue<Task> pending = new ConcurrentLinkedQueue<>();
    private final AtomicLong nextSequence = new AtomicLong();

    void add(BlockPos pos, Runnable work) {
        this.pending.add(new Task(pos, work, this.nextSequence.getAndIncrement()));
    }

    boolean isEmpty() {
        return this.pending.isEmpty();
    }

    // Runs only work queued before this drain started, so a task that queues more work for its
    // own position cannot keep the drain going forever.
    void drain(@Nullable Region current, Function<BlockPos, Region> ownerAt) {
        long limit = this.nextSequence.get();
        Iterator<Task> tasks = this.pending.iterator();
        while (tasks.hasNext()) {
            Task task = tasks.next();
            if (task.sequence < limit && ownedBy(current, ownerAt.apply(task.pos))
                && task.claimed.compareAndSet(false, true)) {
                tasks.remove();
                runLogged(task);
                if (RegionWorkers.shouldStop()) {
                    return;
                }
            }
        }
    }

    // Like executeOnMainThread and vanilla's server.execute: one mod's failing task must not
    // abort the region's tick (or, under a barrier, crash the server).
    private static void runLogged(Task task) {
        try {
            task.work.run();
        } catch (Exception failure) {
            LOGGER.error("tessellate: a task queued through TessellateApi.executeOnRegion at {} "
                + "failed", task.pos, failure);
        }
    }

    private static boolean ownedBy(@Nullable Region current, @Nullable Region owner) {
        return current == null ? owner == null : owner != null && current.id() == owner.id();
    }

    void dispatch(Collection<Region> regions, String levelKey,
                  Function<BlockPos, Region> ownerAt, boolean parallel) {
        if (this.pending.isEmpty()) {
            return;
        }
        List<Runnable> tasks = new ArrayList<>(regions.size());
        for (Region region : regions) {
            tasks.add(() -> {
                RegionThreadContext.enter(region, levelKey);
                try {
                    drain(region, ownerAt);
                } finally {
                    RegionThreadContext.exit();
                }
            });
        }
        if (parallel) {
            RegionWorkers.runAllAndWait(tasks);
        } else {
            tasks.forEach(Runnable::run);
        }
        drain(null, ownerAt);
    }
}
