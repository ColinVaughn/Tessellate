package org.texboobcat.tessellate.neoforge.mixin;

import net.neoforged.neoforge.entity.PartEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.texboobcat.tessellate.region.PartIndex;

import javax.annotation.Nullable;

@Mixin(value = PartEntity.class, remap = false)
public abstract class PartEntityMixin implements PartIndex.Part {

    @Unique
    @Nullable
    private volatile PartIndex.Place tessellate$place;

    @Nullable
    @Override
    public PartIndex.Place tessellate$place() {
        return this.tessellate$place;
    }

    @Override
    public void tessellate$setPlace(@Nullable PartIndex.Place place) {
        this.tessellate$place = place;
    }
}
