package org.texboobcat.tessellate.compat;

import com.mojang.logging.LogUtils;
import dev.architectury.platform.Platform;
import org.slf4j.Logger;
import org.texboobcat.tessellate.compat.patch.CompatModule;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchRegistry;
import org.texboobcat.tessellate.compat.patch.RuntimeHooks;

/**
 * Starts the runtime half of Tessellate's built-in mod compatibility (the bytecode half runs
 * through {@code CompatPatchPlugin} as classes load) and reports what was patched.
 */
public final class CompatRuntime {

    private static final Logger LOGGER = LogUtils.getLogger();

    private CompatRuntime() {
    }

    /** Installs the runtime hooks of every compat module whose mod is installed. */
    public static void init() {
        WorkerBatch.install();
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
