package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.TeleportCommand;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.CarriedEntities;

import java.util.Set;

@Mixin(TeleportCommand.class)
public abstract class TeleportCommandMixin {

    @WrapOperation(method = "performTeleport", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/Entity;teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z"))
    private static boolean tessellate$noteTeleport(Entity entity, ServerLevel level, double x,
            double y, double z, Set<RelativeMovement> relative, float yaw, float pitch,
            Operation<Boolean> original, @Local(argsOnly = true) CommandSourceStack source) {
        // Relative to the place that the command runs at. That can be a little off the entity, as in
        // "at @s positioned ^ ^ ^0.2 run tp @s ~ ~ ~".
        double off = source.getPosition().distanceToSqr(entity.position());
        boolean toItself = relative.contains(RelativeMovement.X)
            && relative.contains(RelativeMovement.Z)
            && (off == 0.0 || off <= 1.0 && source.getEntity() == entity);
        boolean[] teleported = new boolean[1];
        CarriedEntities.teleporting(entity, toItself, () ->
            teleported[0] = original.call(entity, level, x, y, z, relative, yaw, pitch));
        return teleported[0];
    }
}
