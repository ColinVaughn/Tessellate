package org.texboobcat.tessellate.compat.sable;

import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.RuntimeHooks;
import org.texboobcat.tessellate.region.CarriedEntities;
import org.texboobcat.tessellate.region.RegionLinks;
import org.texboobcat.tessellate.region.TrackedEntityMap;

/**
 * Runtime half of the Sable compatibility; the bytecode half is {@link SablePatches}. Holds the
 * code {@link SableModule}'s runtime hook runs, which may use game types.
 */
public final class SableCompat {

    public static final String MOD_ID = SablePatches.MOD_ID;
    static final String PLOT_RESOLVER_ID = "sable.plot-chunks.worker-resolver";

    static final String REGION_LINKS_ID = "sable.sub-levels.region-links";

    static final String CARRY_ID = "sable.sub-levels.carry-late-entities";

    private SableCompat() {
    }

    public static void init(String version) {
        // Treat every chunk as far until the sub-level chunks are known.
        TrackedEntityMap.setFarChunks((level, chunkX, chunkZ) -> true);
        RuntimeHooks.install(new SableModule(), version);
    }

    static String installPlotResolver() throws ReflectiveOperationException {
        SablePlotChunks plots = SablePlotChunks.create();
        TessellateApi.registerWorkerChunkResolver(plots);
        TrackedEntityMap.setFarChunks(plots::isPlot);
        return "plot chunks readable from region workers";
    }

    static String installCarry() throws ReflectiveOperationException {
        CarriedEntities.register(SableCarry.create());
        return "entities of a slow region stay on their sub-level";
    }

    static String installRegionLinks() throws ReflectiveOperationException {
        RegionLinks.register(SableRegionLinks.create());
        return "a sub-level and the world around it are in one region";
    }
}
