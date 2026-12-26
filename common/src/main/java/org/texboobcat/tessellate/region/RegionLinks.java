package org.texboobcat.tessellate.region;

import net.minecraft.server.level.ServerLevel;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.guard.RegionThreadContext;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** What asks for {@link RegionLink}s, and the owners a region's worker may touch because of them. */
public final class RegionLinks {

    /**
     * Names a level's links. It calls {@link #lease} each tick before it moves what they stand for,
     * and {@link #update} after that. Both have to be at the start of the level tick, before
     * anything in the level ticks.
     */
    @FunctionalInterface
    public interface Source {
        void collect(ServerLevel level, int sectionShift, Consumer<RegionLink> links);
    }

    private static final CopyOnWriteArrayList<Source> SOURCES = new CopyOnWriteArrayList<>();

    private RegionLinks() {
    }

    public static void register(Source source) {
        SOURCES.addIfAbsent(source);
    }

    // Keeps the cells of a link that has hardly moved; see RegionLink.settle.
    static List<RegionLink> collect(ServerLevel level, int sectionShift, List<RegionLink> before) {
        if (SOURCES.isEmpty()) {
            return List.of();
        }
        Map<Object, RegionLink> known = new IdentityHashMap<>(before.size());
        for (RegionLink link : before) {
            known.put(link.owner(), link);
        }
        List<RegionLink> links = new ArrayList<>(before.size());
        for (Source source : SOURCES) {
            source.collect(level, sectionShift, link -> {
                RegionLink last = known.get(link.owner());
                links.add(last == null ? link : last.settle(link));
            });
        }
        return links;
    }

    /**
     * Main thread: waits for the regions that are near a link of the level. They stay idle until the
     * level starts its regions.
     */
    public static void lease(ServerLevel level) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !RegionWorkers.anyTaskInFlight()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index != null) {
            index.leaseLinkedRegions();
        }
    }

    /** As {@link #lease}, for every region of the level. */
    public static void leaseAll(ServerLevel level) {
        if (!Config.asyncRegionLoops || RegionWorkers.isWorkerThread()
            || !RegionWorkers.anyTaskInFlight()) {
            return;
        }
        LevelRegionIndex index = RegionTracker.index(level);
        if (index != null) {
            index.awaitAllRegions();
        }
    }

    /** Main thread: applies the level's links as they are now. */
    public static void update(ServerLevel level) {
        RegionTracker.updateLinks(level);
    }

    /**
     * The region that limits what this thread may touch, or null if nothing does. A region's worker
     * may only touch what {@link Region#isLinkedTo} its region: the main thread changes the rest
     * while it runs.
     */
    public static Region limit() {
        RegionThreadContext.Binding binding = RegionWorkers.isWorkerThread() && !SOURCES.isEmpty()
            ? RegionThreadContext.currentBinding() : null;
        return binding == null ? null : binding.region();
    }

    // Tests only.
    static void clear() {
        SOURCES.clear();
    }
}
