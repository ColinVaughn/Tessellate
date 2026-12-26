package org.texboobcat.tessellate.compat.mixin.fastsuite;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.compat.fastsuite.RecipeIndex;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

// FastSuite has its own thread pool search its thread-safe recipes and waits for that, which is slow
// while regions use the processors. A region looks them up in an index instead.
@CompatMixin(mod = "fastsuite", versions = "[6.0.7]")
@Pseudo
@Mixin(targets = "dev.shadowsoffire.fastsuite.CachedRecipeList", remap = false)
public abstract class CachedRecipeListMixin {

    @Shadow
    @Final
    private List<RecipeHolder<?>> parallelRecipes;

    @Unique
    private volatile RecipeIndex tessellate$index;

    @WrapOperation(method = "getRecipeFor", at = @At(value = "INVOKE",
        target = "Ldev/shadowsoffire/fastsuite/StreamUtils;executeUntil"))
    private Object tessellate$findInRegion(Callable<?> search, long maxTime, TimeUnit unit,
                                           Object fallback, Supplier<String> timeoutMessage,
                                           Operation<Object> original, @Local RecipeInput input,
                                           @Local Level level) {
        return RegionWorkers.isWorkerThread() ? tessellate$index().first(input, level)
            : original.call(search, maxTime, unit, fallback, timeoutMessage);
    }

    @WrapOperation(method = "getRecipesFor", at = @At(value = "INVOKE",
        target = "Ldev/shadowsoffire/fastsuite/StreamUtils;executeUntil"))
    private Object tessellate$findAllInRegion(Callable<?> search, long maxTime, TimeUnit unit,
                                              Object fallback, Supplier<String> timeoutMessage,
                                              Operation<Object> original, @Local RecipeInput input,
                                              @Local Level level) {
        return RegionWorkers.isWorkerThread() ? tessellate$index().all(input, level)
            : original.call(search, maxTime, unit, fallback, timeoutMessage);
    }

    @Unique
    private RecipeIndex tessellate$index() {
        RecipeIndex index = this.tessellate$index;
        if (index == null) {
            synchronized (this) {
                index = this.tessellate$index;
                if (index == null) {
                    index = new RecipeIndex(this.parallelRecipes, PlatformHooks::listsAllItems);
                    this.tessellate$index = index;
                }
            }
        }
        return index;
    }
}
