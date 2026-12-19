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
     * waits inside native Rapier for the step.
     */
    @Override
    public List<String> requiredForParallel() {
        return List.of(SablePatches.BATCH_PHYSICS_UPDATES, SablePatches.SERIALIZE_BLOCK_CHANGES,
            SablePatches.WORKER_BODY_CHANGES);
    }

    @Override
    public List<RuntimeHook> runtimeHooks() {
        // A lambda, not SableCompat::installPlotResolver: a method reference resolves its class
        // when the list is built.
        return List.of(new RuntimeHook(SableCompat.PLOT_RESOLVER_ID, SablePlotChunks.CONTAINER,
            "SubLevelContainer API not found", () -> SableCompat.installPlotResolver()));
    }
}
