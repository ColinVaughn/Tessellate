package org.texboobcat.tessellate.region;

/** Implemented by {@code EntityTickList}. */
public interface RegionalEntityPass {

    /**
     * Makes the first {@code forEach} in {@code pass} tick by region. The level still makes that
     * call, so that other mods can change it.
     */
    void tessellate$tickByRegion(LevelRegionIndex index, Runnable pass);
}
