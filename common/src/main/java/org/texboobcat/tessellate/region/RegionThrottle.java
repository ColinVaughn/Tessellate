package org.texboobcat.tessellate.region;

import org.texboobcat.tessellate.Config;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

// Doubles the most expensive region's divisor until projected work fits the tick budget, and then
// hands back the budget that left unused.
// Parallel projection uses max(largest region, total work / worker lanes); serial uses total work.
// Regions below minThrottleMillis remain unthrottled to avoid reacting to measurement noise.
public final class RegionThrottle {

    private RegionThrottle() {
    }

    // Main thread, once per level tick, before any subsystem runs, so that all of them see the same
    // decision. The policy takes its inputs as arguments because Config cannot be loaded in unit
    // tests.
    public static void apply(Collection<Region> regions, boolean asyncLoops) {
        int lanes = parallelLanes(regions.size());
        long target = (long) (Config.targetTickMillis * 1_000_000.0);
        long floor = (long) (Config.regionBudgetMillis * 1_000_000.0);
        // Async regions run beside the main thread rather than inside its tick, so main-thread
        // overhead does not compete with them; each lane just has to keep up with the tick rate.
        long budget = asyncLoops ? Math.max(floor, target)
            : effectiveBudgetNanos(RegionTracker.serverTickNanos(),
                mainThreadRegionNanos(regions, lanes), target, floor);
        apply(regions, Config.adaptiveThrottling, budget,
            (long) (Config.minThrottleMillis * 1_000_000.0), Config.maxTickDivisor, lanes);
    }

    // How long the main thread spent waiting on this level's region work last tick. Serially that
    // is all of it; with parallel lanes it is only the longest lane, the same makespan estimate the
    // projection uses. Only this level's regions: the projection covers only them, so other levels'
    // cost must count as overhead rather than vanish from both.
    static long mainThreadRegionNanos(Collection<Region> regions, int lanes) {
        long sum = 0L;
        long largest = 0L;
        for (Region region : regions) {
            long work = region.lastTickNanos() + region.lastBlockEntityNanos();
            sum += work;
            largest = Math.max(largest, work);
        }
        return lanes <= 1 ? sum : Math.max(largest, sum / lanes);
    }

    // What is left of the target tick time after the overhead that regions cannot control: chunks,
    // networking and block entities outside regions. A fixed budget would slow regions down on a
    // server that still keeps 20 TPS.
    //
    // Regions always get at least floorNanos, however large the overhead.
    static long effectiveBudgetNanos(long serverTickNanos, long regionWorkNanos, long targetNanos,
                                     long floorNanos) {
        // Before any tick has been measured, fall back to the floor rather than inventing headroom.
        if (serverTickNanos <= 0L) {
            return floorNanos;
        }
        long overhead = Math.max(0L, serverTickNanos - regionWorkNanos);
        return Math.max(floorNanos, targetNanos - overhead);
    }

    static void apply(Collection<Region> regions, boolean adaptive, long budgetNanos,
                      long floorNanos, int maxDivisor, int lanes) {
        if (!adaptive) {
            for (Region region : regions) {
                region.setTickDivisor(1);
            }
            return;
        }

        List<Region> all = new ArrayList<>(regions);
        List<Region> candidates = resetAndFindCandidates(regions, floorNanos);

        long projected = projectedTickNanos(all, lanes);
        if (projected <= budgetNanos || candidates.isEmpty()) {
            return;
        }

        // Most expensive contributor first; re-sorted each pass because doubling changes the order.
        candidates.sort(Comparator.comparingLong(RegionThrottle::contribution).reversed());
        throttle(all, new ArrayList<>(candidates), projected, budgetNanos, maxDivisor, lanes);
        giveBack(all, candidates, budgetNanos, lanes);
    }

    private static List<Region> resetAndFindCandidates(Collection<Region> regions,
                                                         long floorNanos) {
        List<Region> candidates = new ArrayList<>(regions.size());
        for (Region region : regions) {
            region.setTickDivisor(1);
            if (region.costNanos() > floorNanos) {
                candidates.add(region);
            }
        }
        return candidates;
    }

    private static void throttle(List<Region> all, List<Region> candidates, long projected,
                                 long budgetNanos, int maxDivisor, int lanes) {
        while (projected > budgetNanos && !candidates.isEmpty()) {
            Region worst = candidates.get(0);
            int divisor = worst.tickDivisor();
            if (divisor >= maxDivisor) {
                candidates.remove(0);
                continue;
            }

            worst.setTickDivisor(Math.min(maxDivisor, divisor * 2));
            // Recomputed rather than adjusted: under a makespan estimate, halving one region's
            // cost does not reduce the projection by that amount when a different region is now
            // the tallest lane.
            projected = projectedTickNanos(all, lanes);

            candidates.sort(Comparator.comparingLong(RegionThrottle::contribution).reversed());
        }
    }

    private static void giveBack(List<Region> all, List<Region> candidates, long budgetNanos,
                                 int lanes) {
        long sum = 0L;
        for (Region region : all) {
            sum += contribution(region);
        }
        for (Region region : candidates) {
            if (region.tickDivisor() <= 1) {
                continue;
            }
            long own = contribution(region);
            long left = budgetNanos * lanes - (sum - own);
            double share = Math.min(1.0, Math.min(budgetNanos, left) / (double) region.costNanos());
            if (share > region.tickShare()) {
                region.setTickShare(share);
                sum += contribution(region) - own;
            }
        }
    }

    private static long contribution(Region region) {
        return (long) (region.costNanos() * region.tickShare());
    }

    // Serially the sum. In parallel an estimate of the longest lane: the larger of the most
    // expensive region and the total spread evenly over the lanes.
    static long projectedTickNanos(List<Region> regions, int lanes) {
        long sum = 0;
        long largest = 0;
        for (Region region : regions) {
            long contribution = contribution(region);
            sum += contribution;
            largest = Math.max(largest, contribution);
        }
        return lanes <= 1 ? sum : Math.max(largest, sum / lanes);
    }

    // Never more than the regions: eight idle workers do not make one region cheaper.
    static int parallelLanes(int regionCount) {
        if (!Config.parallelTickingConfigured()
            || !RegionTracker.parallelAllowed()
            || !RegionWorkers.isRunning()) {
            return 1;
        }
        return Math.max(1, Math.min(RegionWorkers.poolSize(), regionCount));
    }
}
