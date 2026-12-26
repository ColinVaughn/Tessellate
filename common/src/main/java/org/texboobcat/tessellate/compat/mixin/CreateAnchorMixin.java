package org.texboobcat.tessellate.compat.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.compat.create.CreatePatches;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

/** Makes Mixin load the classes that {@link CreatePatches} changes; adds nothing itself. */
@CompatMixin(mod = CreatePatches.MOD_ID, versions = CreatePatches.VERSIONS)
@Pseudo
@Mixin(targets = {
    CreatePatches.TORQUE_PROPAGATOR,
    CreatePatches.KINETIC_NETWORK,
    CreatePatches.WINDMILL,
    CreatePatches.LINK_HANDLER,
    CreatePatches.LINK_BLOCK_ENTITY,
    CreatePatches.LINK_FREQUENCY,
    CreatePatches.LINK_BEHAVIOUR,
    CreatePatches.POTION_MIXING,
    CreatePatches.CURE_ZOMBIE_VILLAGER,
    CreatePatches.BELT_HELPER,
    CreatePatches.BELT_SHAPES,
    CreatePatches.CHUTE_SHAPES,
    CreatePatches.PACKAGER_LINK,
    CreatePatches.BRASS_TUNNEL,
    CreatePatches.DEPLOYER_HANDLER,
    CreatePatches.COBBLE_GEN,
    CreatePatches.EXTENDO_GRIP,
    CreatePatches.ENCHANT_POWER,
    CreatePatches.REGISTRY,
    CreatePatches.CRITERION_TRIGGER,
    CreatePatches.TICK_CACHE,
    CreatePatches.LOGISTICS,
    CreatePatches.LOGISTICS_DATA,
    CreatePatches.LOGISTICS_NETWORK,
    CreatePatches.PROMISES,
    CreatePatches.LOGISTICS_REQUESTS,
    CreatePatches.PACKAGER,
    CreatePatches.INVENTORY_SUMMARY,
    CreatePatches.RAILWAYS,
    CreatePatches.RAILWAY_DATA,
    CreatePatches.EDGE_POINTS,
    CreatePatches.SIGNAL_BOUNDARY,
    CreatePatches.TRACK_PROPAGATOR,
    CreatePatches.TRACK_BLOCK,
    CreatePatches.TRACK_BLOCK_ENTITY,
    CreatePatches.TRACK_TARGETING,
    CreatePatches.GLOBAL_STATION,
    CreatePatches.STATION,
    CreatePatches.TRAIN_DISPLAY,
    CreatePatches.TRAIN,
    CreatePatches.CONTRAPTION_COLLIDER,
    CreatePatches.COUPLINGS
}, remap = false)
public abstract class CreateAnchorMixin {
}
