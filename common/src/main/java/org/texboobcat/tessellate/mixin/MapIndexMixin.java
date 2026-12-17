package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapIndex;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

// New map ids are a read-increment-write on a plain map. Region workers allocate them for
// explorer maps (cartographer trades on villager level-up, chest loot pulled by hoppers) while
// the main thread does for cartography tables, so two maps could share one id and draw over
// each other.
@Mixin(MapIndex.class)
public abstract class MapIndexMixin {

    @Unique
    private final Object tessellate$lock = new Object();

    @WrapMethod(method = "getFreeAuxValueForMap")
    private MapId tessellate$lockAllocation(Operation<MapId> original) {
        synchronized (this.tessellate$lock) {
            return original.call();
        }
    }
}
