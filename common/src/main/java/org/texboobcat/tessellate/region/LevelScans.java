package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Scans of a whole level, such as all its chunks or entities. They run before this tick's regions
 * start, so the main thread shares them with the idle workers. A slow region of an earlier tick can
 * still be running and change what is read.
 */
public final class LevelScans {

    private static final Logger LOGGER = LogUtils.getLogger();
    // Smaller parts finish before a worker would wake up for them.
    public static final int SMALLEST_PART = 512;

    private static volatile boolean shared = true;

    private LevelScans() {
    }

    static void reset() {
        shared = true;
    }

    /** Lets workers share scans again after a failure. Returns whether they had been stopped. */
    public static boolean resetFallback() {
        boolean reset = !shared;
        shared = true;
        return reset;
    }

    /**
     * Splits the items evenly into at most {@code most} parts of at least {@code smallest}, or into
     * one.
     */
    public static <T> List<List<T>> parts(List<T> items, int smallest, int most) {
        int[] bounds = bounds(items.size(), smallest, most);
        List<List<T>> parts = new ArrayList<>(bounds.length - 1);
        for (int part = 0; part + 1 < bounds.length; part++) {
            parts.add(items.subList(bounds[part], bounds[part + 1]));
        }
        return parts;
    }

    /** Part boundaries: part {@code i} spans {@code bounds[i]} to {@code bounds[i + 1]}. */
    public static int[] bounds(int size, int smallest, int most) {
        int count = Math.max(1, Math.min(most, size / smallest));
        int[] bounds = new int[count + 1];
        for (int part = 1; part <= count; part++) {
            bounds[part] = (int) ((long) size * part / count);
        }
        return bounds;
    }

    public static int mostParts() {
        return shared && RegionWorkers.isRunning() ? RegionWorkers.poolSize() : 1;
    }

    /**
     * Runs the parts and waits for them. Up to {@code unsplit} parts run on this thread, as nothing
     * was large enough to split. Returns false if a part failed on a worker; the caller then has to
     * retry with new parts, which run on this thread from then on.
     */
    public static boolean run(List<Runnable> parts, int unsplit) {
        if (parts.size() <= unsplit || mostParts() < 2) {
            parts.forEach(Runnable::run);
            return true;
        }
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Runnable> guarded = new ArrayList<>(parts.size());
        for (Runnable part : parts) {
            guarded.add(() -> {
                try {
                    part.run();
                } catch (Throwable thrown) {
                    failure.compareAndSet(null, thrown);
                }
            });
        }
        RegionWorkers.runAllAndWait(guarded);
        if (failure.get() == null) {
            return true;
        }
        shared = false;
        LOGGER.error("tessellate: a read of the level failed on a worker; the main thread does"
            + " them alone from now on", failure.get());
        return false;
    }
}
