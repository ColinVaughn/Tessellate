package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.util.ClassTreeIdRegistry;
import org.spongepowered.asm.mixin.Mixin;

// Entity classes number their synched data here when they are first used, which can happen in two
// regions at once. A wrong number breaks the entity until the next restart.
@Mixin(ClassTreeIdRegistry.class)
public abstract class ClassTreeIdRegistryMixin {

    @WrapMethod(method = "define")
    private int tessellate$lockDefine(Class<?> type, Operation<Integer> original) {
        synchronized (this) {
            return original.call(type);
        }
    }

    @WrapMethod(method = "getCount")
    private int tessellate$lockCount(Class<?> type, Operation<Integer> original) {
        synchronized (this) {
            return original.call(type);
        }
    }
}
