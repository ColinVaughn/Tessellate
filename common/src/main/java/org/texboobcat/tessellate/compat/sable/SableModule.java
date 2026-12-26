package org.texboobcat.tessellate.compat.sable;

import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.CompatModule;
import org.texboobcat.tessellate.compat.patch.RuntimeHook;

import java.util.List;

/**
 * Read while Mixin runs, so loading this class must load neither {@link SableCompat} nor Sable:
 * the constants used here are compile-time strings, and the resolver's installer is a lambda.
 */
public final class SableModule implements CompatModule {

    static final String ANCHOR = "org.texboobcat.tessellate.compat.mixin.SableAnchorMixin";

    @Override
    public String modId() {
        return SablePatches.MOD_ID;
    }

    @Override
    public String name() {
        return "Sable";
    }

    @Override
    public String versions() {
        return SablePatches.VERSIONS;
    }

    @Override
    public List<ClassPatch> patches() {
        return SablePatches.all();
    }

    @Override
    public String anchorMixin() {
        return ANCHOR;
    }

    /**
     * The physics tick can wait for a region, so that region's worker must never wait for the tick.
     * It would without batching (for the system's lock), the body-change guard, the recorded
     * velocities or the wait for handles (for native Rapier). Without the lock, block changes reach
     * the native scene during the step. Without serialized native calls, two threads corrupt the
     * physics library's memory before Sable 2.0.
     *
     * The other two keep the main thread and other regions from changing a sub-level while a worker
     * is in the middle of it.
     */
    @Override
    public List<String> requiredForParallel() {
        return List.of(SablePatches.BATCH_PHYSICS_UPDATES, SablePatches.SERIALIZE_BLOCK_CHANGES,
            SablePatches.WORKER_BODY_CHANGES, SablePatches.WORKER_VELOCITIES,
            SablePatches.RECORD_VELOCITIES, SablePatches.LEASE_FOR_HANDLES,
            SablePatches.SERIALIZE_NATIVE_CALLS, SablePatches.LEASE_REGIONS,
            SableCompat.REGION_LINKS_ID);
    }

    @Override
    public List<RuntimeHook> runtimeHooks() {
        // A lambda, not SableCompat::installPlotResolver: a method reference resolves its class
        // when the list is built.
        return List.of(new RuntimeHook(SableCompat.PLOT_RESOLVER_ID, SablePlotChunks.CONTAINER,
            "SubLevelContainer API not found", () -> SableCompat.installPlotResolver()),
            new RuntimeHook(SableCompat.REGION_LINKS_ID, SablePlotChunks.CONTAINER,
                "sub-level API not found", () -> SableCompat.installRegionLinks()),
            new RuntimeHook(SableCompat.CARRY_ID, SablePlotChunks.CONTAINER,
                "sub-level pose API not found", () -> SableCompat.installCarry()));
    }
}
