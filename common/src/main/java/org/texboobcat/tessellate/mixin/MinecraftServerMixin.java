package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.mojang.logging.LogUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.slf4j.Logger;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.MainThreadCalls;

// Save snapshots are rare global boundaries and must not observe a half-ticked region.
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void tessellate$beginServerTick(java.util.function.BooleanSupplier hasTimeLeft,
                                          CallbackInfo ci) {
        MinecraftServer self = (MinecraftServer) (Object) this;
        ServerTickRateManager rate = self.tickRateManager();
        // "tick sprint" and "tick step" ask for whole ticks, whatever time they take.
        RegionTracker.beginServerTick(rate.nanosecondsPerTick(),
            rate.isSprinting() || rate.isSteppingForward());
        MainThreadCalls.serve();
    }

    @Unique
    private boolean tessellate$inTask;

    // A task that blocks polls again from inside itself. Regions must not start then, because the
    // outer task is only half done.
    @WrapMethod(method = "pollTask")
    private boolean tessellate$serveRegions(Operation<Boolean> original) {
        MainThreadCalls.serve();
        boolean nested = this.tessellate$inTask;
        if (!nested) {
            RegionTracker.startLateTurns();
        }
        this.tessellate$inTask = true;
        try {
            return original.call();
        } finally {
            this.tessellate$inTask = nested;
        }
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void tessellate$endServerTick(java.util.function.BooleanSupplier hasTimeLeft,
                                        CallbackInfo ci) {
        RegionTracker.endServerTick();
    }

    @WrapMethod(method = "saveAllChunks")
    private boolean tessellate$runSaveBoundary(boolean suppressLogs, boolean flush, boolean force,
                                            Operation<Boolean> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            return MainThreadBoundaries.call(MainThreadBoundaries.Boundary.SAVE_BARRIER,
                "global/main", () -> {
                    RegionTracker.quiesceAndDrain();
                    return original.call(suppressLogs, flush, force);
                });
        }
        return original.call(suppressLogs, flush, force);
    }

    @WrapMethod(method = "stopServer")
    private void tessellate$runShutdownBoundary(Operation<Void> original) {
        if (Config.regionsEnabled && !RegionWorkers.isWorkerThread()) {
            MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.SHUTDOWN_BARRIER,
                "global/main", () -> {
                    RegionTracker.quiesceAndDrain();
                    original.call();
                });
            MainThreadBoundaries.Snapshot shutdown = MainThreadBoundaries.snapshot(
                MainThreadBoundaries.Boundary.SHUTDOWN_BARRIER);
            TESSELLATE$LOGGER.info("tessellate: shutdown boundary complete; calls={}, main={} ms, "
                    + "deferred pending={}", shutdown.directCalls(),
                shutdown.mainNanos() / 1_000_000.0,
                org.texboobcat.tessellate.region.DeferredMainThreadWork.pendingCount());
            return;
        }
        original.call();
    }
}
