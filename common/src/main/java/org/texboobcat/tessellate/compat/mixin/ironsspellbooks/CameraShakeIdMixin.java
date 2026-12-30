package org.texboobcat.tessellate.compat.mixin.ironsspellbooks;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

// Spells in any region take ids here, and two shakes with one id would end together. Older releases
// have no ids.
@CompatMixin(mod = "irons_spellbooks", versionPrefix = "1.21.1-", versions = "[3.14.8,3.16.5]")
@Pseudo
@Mixin(targets = "io.redspace.ironsspellbooks.api.util.CameraShakeManager", remap = false)
public abstract class CameraShakeIdMixin {

    @Unique
    private static final Object TESSELLATE$NUMBERING = new Object();

    @WrapMethod(method = "getNextId")
    private static int tessellate$numberAlone(Operation<Integer> original) {
        synchronized (TESSELLATE$NUMBERING) {
            return original.call();
        }
    }
}
