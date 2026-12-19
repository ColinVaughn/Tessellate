package org.texboobcat.tessellate;

import com.mojang.logging.LogUtils;
import dev.architectury.event.events.common.CommandRegistrationEvent;
import dev.architectury.event.events.common.LifecycleEvent;
import dev.architectury.event.events.common.TickEvent;
import dev.architectury.platform.Platform;
import dev.architectury.utils.Env;
import org.slf4j.Logger;
import org.texboobcat.tessellate.compat.CompatRuntime;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRegistry;
import org.texboobcat.tessellate.region.MainThreadTypes;
import org.texboobcat.tessellate.command.TessellateCommand;
import org.texboobcat.tessellate.network.TessellateNetwork;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

import javax.annotation.Nullable;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class Tessellate {

    public static final String MODID = "tessellate";
    private static final Logger LOGGER = LogUtils.getLogger();
    private static boolean initialized;
    @Nullable
    private static volatile CompletableFuture<CompatibilityReporter.RemoteRules> pendingRemoteRules;

    private Tessellate() {
    }

    public static synchronized void init() {
        if (initialized) {
            return;
        }
        initialized = true;

        if (Platform.getEnvironment() == Env.SERVER) {
            TessellateNetwork.registerServerPayload();
        }
        CompatRuntime.init();

        LifecycleEvent.SERVER_LEVEL_LOAD.register(serverLevel -> {
            RegionTracker.onLevelLoad(serverLevel);
            LOGGER.info("tessellate: tracking regions in {}", serverLevel.dimension().location());
        });
        LifecycleEvent.SERVER_LEVEL_UNLOAD.register(RegionTracker::onLevelUnload);

        TickEvent.SERVER_LEVEL_PRE.register(serverLevel -> {
            RegionTracker.onLevelTick(serverLevel);
            TessellateCommand.tickVisualization(serverLevel);
        });

        // Fetched during world load and awaited before the first tick: these rules keep
        // known-incompatible mods off the workers, so they can't arrive late.
        LifecycleEvent.SERVER_BEFORE_START.register(server ->
            pendingRemoteRules = CompletableFuture.supplyAsync(
                CompatibilityReporter::loadRemoteRules));

        LifecycleEvent.SERVER_STARTED.register(server -> {
            CompatibilityReporter.setServer(server);
            applyRemoteCompatibilityRules();
            CompatRuntime.logSummary();
        });

        LifecycleEvent.SERVER_STOPPED.register(server -> {
            pendingRemoteRules = null;
            CompatibilityReporter.setServer(null);
            TessellateCommand.clearVisualizers();
            RegionWorkers.stop();
            RegionTracker.reset();
            MainThreadTypes.configureRemoteEntities(java.util.List.of());
            MainThreadTypes.configureRemoteBlockEntities(java.util.List.of());
            CompatibilityTicks.configureRemoteEntitySerialization(false);
        });

        CommandRegistrationEvent.EVENT.register((dispatcher, registry, selection) ->
            TessellateCommand.register(dispatcher));
    }

    private static CompatibilityReporter.RemoteRules takeRemoteRules() {
        CompletableFuture<CompatibilityReporter.RemoteRules> pending = pendingRemoteRules;
        pendingRemoteRules = null;
        if (pending == null) {
            return CompatibilityReporter.loadRemoteRules();
        }
        try {
            return pending.join();
        } catch (CompletionException | CancellationException failure) {
            LOGGER.warn("tessellate: could not load compatibility rules: {}", failure.toString());
            return CompatibilityReporter.RemoteRules.none();
        }
    }

    private static void applyRemoteCompatibilityRules() {
        var remoteRules = takeRemoteRules();
        MainThreadTypes.configureRemoteEntities(remoteRules.mainThreadEntities());
        MainThreadTypes.configureRemoteBlockEntities(
            remoteRules.mainThreadBlockEntities());
        CompatibilityTicks.configureRemoteEntitySerialization(
            !remoteRules.serializeEntityTickMods().isEmpty());
        if (!remoteRules.mainThreadEntities().isEmpty()) {
            LOGGER.info("tessellate: applying {} remote main-thread entity exclusion(s): {}",
                remoteRules.mainThreadEntities().size(),
                String.join(", ", remoteRules.mainThreadEntities()));
        }
        if (!remoteRules.mainThreadBlockEntities().isEmpty()) {
            LOGGER.info("tessellate: applying {} remote main-thread block-entity exclusion(s): {}",
                remoteRules.mainThreadBlockEntities().size(),
                String.join(", ", remoteRules.mainThreadBlockEntities()));
        }
        if (!remoteRules.serializeEntityTickMods().isEmpty()) {
            LOGGER.info("tessellate: serializing entity ticks for loaded mod(s): {}",
                String.join(", ", remoteRules.serializeEntityTickMods()));
        }
        if (!remoteRules.serialNaturalSpawningMods().isEmpty()) {
            ParallelNaturalSpawner.forceSerial("remote compatibility override for loaded mod(s): "
                + String.join(", ", remoteRules.serialNaturalSpawningMods()));
            LOGGER.info("tessellate: using serial natural spawning for loaded mod(s): {}",
                String.join(", ", remoteRules.serialNaturalSpawningMods()));
        }
        if (Config.regionsEnabled && Config.parallelTickingConfigured()) {
            applySerialRegionRules(remoteRules);
        }
    }

    private static void applySerialRegionRules(CompatibilityReporter.RemoteRules remoteRules) {
        var forcedSerialMods = new TreeSet<>(CompatibilityReporter.loadedForcedSerialMods());
        forcedSerialMods.addAll(remoteRules.serialRegionMods());
        List<String> unpatched = PatchLedger.missingForParallel(PatchRegistry.modules());
        if (!forcedSerialMods.isEmpty()) {
            RegionTracker.forceSerial("configured compatibility override for loaded mod(s): "
                + String.join(", ", forcedSerialMods));
        } else if (!unpatched.isEmpty()) {
            RegionTracker.forceSerial("a compat patch these mods need on region threads is not "
                + "applied: " + String.join(", ", unpatched));
        } else {
            RegionWorkers.start();
            LOGGER.info("tessellate: independent region ticking enabled; the server will fall "
                + "back to serial ticking for this session on the first unsafe access.");
        }
    }
}
