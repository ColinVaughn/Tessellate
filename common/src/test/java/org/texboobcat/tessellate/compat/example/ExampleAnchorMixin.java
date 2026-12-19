package org.texboobcat.tessellate.compat.example;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

/**
 * Anchor for {@link ExampleModule}, shaped like {@code SableAnchorMixin}. A real anchor lives in
 * {@code compat/mixin} and is listed under {@code mixins} in {@code tessellate.compat.mixins.json};
 * this one is never applied.
 */
@CompatMixin(mod = ExampleModule.MOD_ID, versions = ExampleModule.VERSIONS)
@Pseudo
@Mixin(targets = {
    ExampleModule.WIDGET_CACHE
}, remap = false)
public abstract class ExampleAnchorMixin {
}
