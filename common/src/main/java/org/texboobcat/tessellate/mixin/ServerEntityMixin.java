package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

// Vanilla sends the changed attributes and then clears the set. A change that the entity's region
// makes in between would never be sent, so this takes out what it sends.
@Mixin(ServerEntity.class)
public abstract class ServerEntityMixin {

    @WrapOperation(method = "sendDirtyEntityData", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/entity/ai/attributes/AttributeMap;getAttributesToSync()Ljava/util/Set;"))
    private Set<AttributeInstance> tessellate$takeAttributes(
        AttributeMap attributes, Operation<Set<AttributeInstance>> original) {
        Set<AttributeInstance> changed = original.call(attributes);
        if (changed.isEmpty()) {
            return Collections.emptySet();
        }
        Set<AttributeInstance> taken = new HashSet<>();
        for (Iterator<AttributeInstance> each = changed.iterator(); each.hasNext(); ) {
            taken.add(each.next());
            each.remove();
        }
        return taken;
    }
}
