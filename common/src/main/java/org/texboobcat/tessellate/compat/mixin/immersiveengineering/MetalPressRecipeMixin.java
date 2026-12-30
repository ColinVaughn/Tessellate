package org.texboobcat.tessellate.compat.mixin.immersiveengineering;

import com.google.common.collect.ArrayListMultimap;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// The first metal press after a reload sorts the recipes into a map that others can see before it
// is full. It never changes after that.
@CompatMixin(mod = "immersiveengineering", versions = "[12.0.0-182,12.4.2-194]")
@Pseudo
@Mixin(targets = "blusunrize.immersiveengineering.api.crafting.MetalPressRecipe", remap = false)
public abstract class MetalPressRecipeMixin {

    @Unique
    private static final Object TESSELLATE$SORTING = new Object();

    @WrapMethod(method = "getRecipesByMold")
    private static ArrayListMultimap<Object, Object> tessellate$sortOnce(Level level,
            Operation<ArrayListMultimap<Object, Object>> original) {
        synchronized (TESSELLATE$SORTING) {
            return original.call(level);
        }
    }
}
