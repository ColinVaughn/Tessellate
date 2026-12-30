package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.entity.PartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PartMap;

import java.util.Collection;

// NeoForge checks every part in the level on each search, however far away.
@Mixin(Level.class)
public abstract class PartSearchMixin {

    @ModifyExpressionValue(
        method = {
            "getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;"
                + "Ljava/util/function/Predicate;)Ljava/util/List;",
            "getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;"
                + "Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;"
                + "Ljava/util/List;I)V"
        },
        at = @At(value = "INVOKE", remap = false,
            target = "Lnet/minecraft/world/level/Level;getPartEntities()Ljava/util/Collection;"))
    private Collection<PartEntity<?>> tessellate$onlyNear(Collection<PartEntity<?>> parts,
                                                          @Local(argsOnly = true) AABB box) {
        return PartMap.near(parts, box);
    }
}
