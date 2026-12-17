package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.functions.CommandFunction;
import net.minecraft.server.ServerFunctionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.CommandReplays;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// Functions run their commands through executeCommandInContext, not performCommand, so they miss
// CommandsMixin's barrier. Tick functions run before the levels tick, while the previous tick's
// async regions can still be in flight.
@Mixin(ServerFunctionManager.class)
public abstract class ServerFunctionManagerMixin {

    @WrapMethod(method = "execute")
    private void tessellate$runFunctionBoundary(CommandFunction<CommandSourceStack> function,
                                              CommandSourceStack source,
                                              Operation<Void> original) {
        if (!Config.regionsEnabled) {
            original.call(function, source);
            return;
        }
        if (RegionWorkers.isWorkerThread()) {
            // e.g. an advancement reward granted from an entity's death on a worker.
            ServerFunctionManager self = (ServerFunctionManager) (Object) this;
            CommandReplays.defer(() -> self.execute(function, source));
            return;
        }
        MainThreadBoundaries.measure(MainThreadBoundaries.Boundary.COMMAND_BARRIER,
            "global/main", () -> {
                RegionTracker.quiesceAndDrain();
                original.call(function, source);
            });
    }
}
