package org.texboobcat.tessellate.mixin;

import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(PotentialCalculator.class)
public interface PotentialCalculatorAccessor {

    @Accessor("charges")
    List<?> tessellate$charges();
}
