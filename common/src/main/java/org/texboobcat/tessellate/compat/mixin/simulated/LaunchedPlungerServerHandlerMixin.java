package org.texboobcat.tessellate.compat.mixin.simulated;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import java.util.Collection;
import java.util.concurrent.ConcurrentHashMap;

// Create Aeronautics: plungers join and leave in their regions while the main thread iterates them
// for physics.
@CompatMixin(mod = "simulated", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.entities.launched_plunger"
    + ".LaunchedPlungerServerHandler", remap = false)
public abstract class LaunchedPlungerServerHandlerMixin {

    // Creates the plunger set of a level.
    @WrapMethod(method = "lambda$static$0")
    private static Collection<Object> tessellate$sharedPlungers(LevelAccessor level,
            Operation<Collection<Object>> original) {
        return ConcurrentHashMap.newKeySet();
    }
}
