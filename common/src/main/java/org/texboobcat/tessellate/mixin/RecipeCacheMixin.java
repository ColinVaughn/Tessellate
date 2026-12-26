package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.RecipeCache;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;

// All crafters on the server share one.
@Mixin(RecipeCache.class)
public abstract class RecipeCacheMixin {

    @WrapMethod(method = "get")
    private Optional<RecipeHolder<CraftingRecipe>> tessellate$oneAtATime(Level level, CraftingInput input,
        Operation<Optional<RecipeHolder<CraftingRecipe>>> original) {
        synchronized (this) {
            return original.call(level, input);
        }
    }
}
