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
     * Each of these keeps a worker from waiting for the physics tick, which can itself wait for
     * that worker's region. Without batching, a worker takes the physics system's lock for each
     * block change and waits for it while the tick holds it. Without the lock, block changes
     * reach the native scene during the step. Without the body-change guard, a worker's impulse
     * waits inside native Rapier for the step, and without the recorded velocities so does its
     * read of one, and a call it makes through a constraint, rope or box. Without serialized native calls, two threads corrupt the memory of the physics
     * library before Sable 2.0.
     *
     * The other two keep the main thread from moving and ticking a sub-level, and another region
     * from changing it, while a worker is in the middle of it.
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
