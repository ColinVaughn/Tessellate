package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Set;

// The main thread copies the modifiers to send them, while the region of the entity may change
// them. The copy could find one gone and crash the server.
@Mixin(AttributeInstance.class)
public abstract class AttributeInstanceMixin {

    @WrapMethod(method = "getModifiers()Ljava/util/Set;")
    private Set<AttributeModifier> tessellate$lockCopy(Operation<Set<AttributeModifier>> original) {
        synchronized (this) {
            return original.call();
        }
    }

    @WrapMethod(method = "addModifier")
    private void tessellate$lockAdd(AttributeModifier modifier, Operation<Void> original) {
        synchronized (this) {
            original.call(modifier);
        }
    }

    @WrapMethod(method = "addOrUpdateTransientModifier")
    private void tessellate$lockUpdate(AttributeModifier modifier,
        Operation<Void> original) {
        synchronized (this) {
            original.call(modifier);
        }
    }

    @WrapMethod(method = "removeModifier(Lnet/minecraft/resources/ResourceLocation;)Z")
    private boolean tessellate$lockRemove(ResourceLocation id, Operation<Boolean> original) {
        synchronized (this) {
            return original.call(id);
        }
    }

    @WrapMethod(method = "replaceFrom")
    private void tessellate$lockReplace(AttributeInstance other, Operation<Void> original) {
        synchronized (this) {
            original.call(other);
        }
    }
}
