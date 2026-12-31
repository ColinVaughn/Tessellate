package org.texboobcat.tessellate.region;

/** Added to {@code EntityTickList} by EntityTickListMixin. */
public interface RegionalEntityPass {

    /**
     * Runs {@code pass}, in which the first {@code forEach} of the list ticks by region. The level
     * still makes that call, so that other mods can change it and the consumer it takes.
     */
    void tessellate$tickByRegion(LevelRegionIndex index, Runnable pass);
}
