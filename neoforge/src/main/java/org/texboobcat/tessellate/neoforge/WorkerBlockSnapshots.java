package org.texboobcat.tessellate.neoforge;

import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.ArrayList;

/**
 * NeoForge records the blocks an item places in fields of the level, so that an event can take the
 * placement back. A block that another region changes meanwhile would be recorded with them: it
 * would not update its neighbours or clients, and would be taken back too. So a worker has its own.
 */
public final class WorkerBlockSnapshots {

    private static final ThreadLocal<WorkerBlockSnapshots> OWN =
        ThreadLocal.withInitial(WorkerBlockSnapshots::new);

    private boolean capturing;
    private boolean restoring;
    private final ArrayList<BlockSnapshot> captured = new ArrayList<>();

    private WorkerBlockSnapshots() {
    }

    // At the end of a region task. NeoForge does not reset the fields if an item throws.
    static void reset() {
        WorkerBlockSnapshots own = OWN.get();
        own.capturing = false;
        own.restoring = false;
        own.captured.clear();
    }

    public static boolean capturing(boolean levelCaptures) {
        return RegionWorkers.isWorkerThread() ? OWN.get().capturing : levelCaptures;
    }

    public static boolean restoring(boolean levelRestores) {
        return RegionWorkers.isWorkerThread() ? OWN.get().restoring : levelRestores;
    }

    public static ArrayList<BlockSnapshot> captured(ArrayList<BlockSnapshot> levelCaptured) {
        return RegionWorkers.isWorkerThread() ? OWN.get().captured : levelCaptured;
    }

    public static void setCapturing(Level level, boolean capturing) {
        if (RegionWorkers.isWorkerThread()) {
            OWN.get().capturing = capturing;
        } else {
            level.captureBlockSnapshots = capturing;
        }
    }

    public static void setRestoring(Level level, boolean restoring) {
        if (RegionWorkers.isWorkerThread()) {
            OWN.get().restoring = restoring;
        } else {
            level.restoringBlockSnapshots = restoring;
        }
    }
}
