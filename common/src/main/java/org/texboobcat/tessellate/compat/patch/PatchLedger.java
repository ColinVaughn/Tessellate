package org.texboobcat.tessellate.compat.patch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Outcome of every compatibility patch for an installed mod. Written by {@link CompatPatchPlugin}
 * while classes load; read by {@code /tessellate compat}, the startup log and compatibility
 * reports.
 */
public final class PatchLedger {

    private static final Map<String, PatchRecord> RECORDS = new ConcurrentHashMap<>();
    private static final Map<String, String> MOD_VERSIONS = new ConcurrentHashMap<>();

    private PatchLedger() {
    }

    static void record(PatchRecord record) {
        RECORDS.put(record.id(), record);
    }

    /**
     * Records a hook installed at runtime rather than into bytecode, such as a worker chunk
     * resolver, so it is reported with the patches.
     */
    public static void recordRuntime(String id, String modId, String version, String target,
                                     boolean applied, String detail) {
        modVersion(modId, version);
        record(new PatchRecord(id, modId, target,
            applied ? PatchRecord.Status.APPLIED : PatchRecord.Status.FAILED,
            applied ? "" : detail, applied ? java.util.List.of(detail) : java.util.List.of()));
    }

    /** Records a runtime hook left out because the mod's version is outside its range. */
    public static void recordUnsupported(String id, String modId, String version, String target,
                                         String detail) {
        modVersion(modId, version);
        record(new PatchRecord(id, modId, target, PatchRecord.Status.UNSUPPORTED_VERSION, detail,
            java.util.List.of()));
    }

    /** Records a runtime hook turned off with {@code -Dtessellate.patches.disable}. */
    public static void recordDisabled(String id, String modId, String version, String target) {
        modVersion(modId, version);
        record(new PatchRecord(id, modId, target, PatchRecord.Status.DISABLED, "",
            java.util.List.of()));
    }

    static void modVersion(String modId, String version) {
        MOD_VERSIONS.put(modId, version);
    }

    public static List<PatchRecord> records() {
        List<PatchRecord> records = new ArrayList<>(RECORDS.values());
        records.sort(Comparator.comparing(PatchRecord::modId).thenComparing(PatchRecord::id));
        return records;
    }

    /**
     * One line per patch or hook that {@link CompatModule#requiredForParallel()} names and that was
     * turned off, is outside its version range or failed, such as
     * {@code Sable 2.0.7 (sable.common-events.batch-physics-updates unsupported version)}. Empty
     * when region ticking may run in parallel. A patch whose class has not loaded yet does not
     * count, nor does a module whose mod is not installed.
     */
    public static List<String> missingForParallel(List<CompatModule> modules) {
        List<String> missing = new ArrayList<>();
        for (CompatModule module : modules) {
            for (String id : module.requiredForParallel()) {
                PatchRecord record = RECORDS.get(id);
                if (record != null && record.status() != PatchRecord.Status.APPLIED
                        && record.status() != PatchRecord.Status.PENDING) {
                    missing.add(module.name() + " " + modVersion(module.modId()) + " (" + id + " "
                        + record.status().label() + ")");
                }
            }
        }
        return missing;
    }

    public static String modVersion(String modId) {
        return MOD_VERSIONS.getOrDefault(modId, "unknown");
    }

    /**
     * One line per patched mod, such as {@code sable 2.0.6: 4/4 applied}. Patches whose class has
     * not loaded yet are counted separately, since Mixin only patches a class on first use.
     */
    public static List<String> summary() {
        // {applied, total, pending}
        Map<String, int[]> counts = new TreeMap<>();
        Map<String, List<String>> problems = new TreeMap<>();
        for (PatchRecord record : records()) {
            int[] count = counts.computeIfAbsent(record.modId(), id -> new int[3]);
            count[1]++;
            switch (record.status()) {
                case APPLIED -> count[0]++;
                case PENDING -> count[2]++;
                default -> problems.computeIfAbsent(record.modId(), id -> new ArrayList<>())
                    .add(record.id() + " " + record.status().label());
            }
        }
        List<String> lines = new ArrayList<>();
        counts.forEach((modId, count) -> {
            StringBuilder line = new StringBuilder(modId).append(' ').append(modVersion(modId))
                .append(": ").append(count[0]).append('/').append(count[1]).append(" applied");
            if (count[2] > 0) {
                line.append(", ").append(count[2]).append(" not loaded yet");
            }
            List<String> notApplied = problems.get(modId);
            if (notApplied != null) {
                line.append(" (").append(String.join(", ", notApplied)).append(')');
            }
            lines.add(line.toString());
        });
        return lines;
    }

    // Tests only.
    static void clear() {
        RECORDS.clear();
        MOD_VERSIONS.clear();
    }
}
