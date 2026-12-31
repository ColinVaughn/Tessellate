package org.texboobcat.tessellate.compat;

import com.mojang.logging.LogUtils;
import dev.architectury.platform.Platform;
import org.slf4j.Logger;
import org.texboobcat.tessellate.compat.patch.CompatModule;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchRegistry;
import org.texboobcat.tessellate.compat.patch.RuntimeHooks;
import org.texboobcat.tessellate.region.EntityTracking;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.List;

/**
 * Runtime half of the built-in mod compatibility; {@code CompatPatchPlugin} is the bytecode half.
 */
public final class CompatRuntime {

    private static final Logger LOGGER = LogUtils.getLogger();
    // Mods with their own rules for which players see an entity.
    private static final List<String> OWN_ENTITY_TRACKING = List.of("vmp", "immersive_portals_core");

    private CompatRuntime() {
    }

    public static void init() {
        WorkerBatch.install();
        if (OWN_ENTITY_TRACKING.stream().anyMatch(Platform::isModLoaded)) {
            TrackedEntityMap.lookAtAllEntities();
            EntityTracking.disallow();
        }
        for (CompatModule module : PatchRegistry.modules()) {
            if (Platform.isModLoaded(module.modId())) {
                RuntimeHooks.install(module, Platform.getMod(module.modId()).getVersion());
            }
        }
    }

    /** Logs what was patched; call once the server has started and the patched classes loaded. */
    public static void logSummary() {
        for (String line : PatchLedger.summary()) {
            LOGGER.info("tessellate: compat patches: {}", line);
        }
        for (PatchRecord record : PatchLedger.records()) {
            if (record.isProblem()) {
                LOGGER.warn("tessellate: compat patch {} {}: {}", record.id(),
                    record.status().label(), record.detail());
            }
        }
    }
}
