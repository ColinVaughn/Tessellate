package org.texboobcat.tessellate.compat.mixin.quark;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.quark.ConcurrentWeakHashMap;

import java.util.WeakHashMap;

@CompatMixin(mod = "quark", versions = "[4.1-488]")
@Pseudo
@Mixin(targets = "org.violetmoon.quark.content.automation.module.FeedingTroughModule", remap = false)
public class QuarkFeedingTroughMixin {

    @Redirect(
            method = "<clinit>",
            at = @At(value = "NEW", target = "java.util.WeakHashMap"),
            require = 0)
    private static WeakHashMap<?, ?> tessellate$concurrentTroughCache(){
        return new ConcurrentWeakHashMap<>();
    }
}
