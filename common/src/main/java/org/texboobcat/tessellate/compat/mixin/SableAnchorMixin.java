package org.texboobcat.tessellate.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.patch.CompatMixin;
import org.texboobcat.tessellate.compat.sable.SablePatches;

/**
 * Anchor for {@link SablePatches}: adds nothing itself, but applying it gives
 * {@code CompatPatchPlugin} each Sable class to patch as it loads. List every class a Sable
 * patch targets here.
 */
@CompatMixin(mod = SablePatches.MOD_ID, versions = SablePatches.VERSIONS)
@Pseudo
@Mixin(targets = {
    SablePatches.LEVEL_ACCELERATOR,
    SablePatches.PHYSICS_SYSTEM,
    SablePatches.RAPIER_PIPELINE,
    SablePatches.VOXEL_NEIGHBORHOOD,
    SablePatches.COMMON_EVENTS,
    SablePatches.VOXEL_SOLID_MEMO,
    SablePatches.VOXEL_FULL_BLOCK_MEMO,
    SablePatches.TICKET_MANAGER,
    SablePatches.SUB_LEVEL_CONTAINER
}, remap = false)
public abstract class SableAnchorMixin {
}
