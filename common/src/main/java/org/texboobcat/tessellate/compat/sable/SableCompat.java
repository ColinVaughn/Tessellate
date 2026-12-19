package org.texboobcat.tessellate.compat.sable;

import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.RuntimeHooks;

/**
 * Runtime half of the Sable compatibility; the bytecode half is {@link SablePatches}. Holds the
 * code {@link SableModule}'s runtime hook runs, which may use game types.
 */
public final class SableCompat {

    public static final String MOD_ID = SablePatches.MOD_ID;
    static final String PLOT_RESOLVER_ID = "sable.plot-chunks.worker-resolver";

    private SableCompat() {
    }

    public static void init(String version) {
        RuntimeHooks.install(new SableModule(), version);
    }

    static String installPlotResolver() throws ReflectiveOperationException {
        TessellateApi.registerWorkerChunkResolver(SablePlotChunks.create());
        return "plot chunks readable from region workers";
    }
}
