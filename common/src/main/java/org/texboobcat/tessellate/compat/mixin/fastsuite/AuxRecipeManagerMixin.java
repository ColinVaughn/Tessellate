package org.texboobcat.tessellate.compat.mixin.fastsuite;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.compat.fastsuite.RecipeIndex;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

// FastSuite's unsafe mode, in which the pool tries every recipe. A recipe that reads the level there
// waits for the main thread, which may be waiting for the region.
@CompatMixin(mod = "fastsuite", versions = "[6.0.7]")
@Pseudo
@Mixin(targets = "dev.shadowsoffire.fastsuite.AuxRecipeManager", remap = false)
public abstract class AuxRecipeManagerMixin {

    @Unique
    private final Map<RecipeType<?>, RecipeIndex> tessellate$indexes = new ConcurrentHashMap<>();

    @WrapOperation(method = "getRecipeFor", at = @At(value = "INVOKE",
        target = "Ldev/shadowsoffire/fastsuite/StreamUtils;executeUntil"))
    private Object tessellate$findInRegion(Callable<?> search, long maxTime, TimeUnit unit,
                                           Object fallback, Supplier<String> timeoutMessage,
                                           Operation<Object> original, @Local RecipeType<?> type,
                                           @Local RecipeInput input, @Local Level level) {
        return RegionWorkers.isWorkerThread() ? tessellate$index(type).first(input, level)
            : original.call(search, maxTime, unit, fallback, timeoutMessage);
    }

    @WrapOperation(method = "getRecipesFor", at = @At(value = "INVOKE",
        target = "Ldev/shadowsoffire/fastsuite/StreamUtils;executeUntil"))
    private Object tessellate$findAllInRegion(Callable<?> search, long maxTime, TimeUnit unit,
                                              Object fallback, Supplier<String> timeoutMessage,
                                              Operation<Object> original, @Local RecipeType<?> type,
                                              @Local RecipeInput input, @Local Level level) {
        return RegionWorkers.isWorkerThread() ? tessellate$index(type).allByName(input, level)
            : original.call(search, maxTime, unit, fallback, timeoutMessage);
    }

    @Unique
    @SuppressWarnings({"unchecked", "rawtypes"})
    private RecipeIndex tessellate$index(RecipeType<?> type) {
        RecipeIndex index = this.tessellate$indexes.get(type);
        return index != null ? index : this.tessellate$indexes.computeIfAbsent(type,
            key -> new RecipeIndex(((RecipeManager) (Object) this).getAllRecipesFor((RecipeType) key),
                PlatformHooks::listsAllItems));
    }
}
