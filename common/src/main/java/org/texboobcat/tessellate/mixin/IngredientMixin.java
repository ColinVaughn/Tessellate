package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.world.item.crafting.Ingredient;
import org.spongepowered.asm.mixin.Mixin;

// The first call publishes the list before it fills it.
@Mixin(Ingredient.class)
public abstract class IngredientMixin {

    @WrapMethod(method = "getStackingIds")
    private IntList tessellate$oneAtATime(Operation<IntList> original) {
        synchronized (this) {
            return original.call();
        }
    }
}
