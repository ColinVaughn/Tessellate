package org.texboobcat.tessellate.region;

import java.util.List;

// Called by Regionizer.update() on the main thread, never from a region worker.
public interface RegionizerListener {

    RegionizerListener NOOP = new RegionizerListener() {
    };

    default void onRegionCreated(Region region) {
    }

    // The merged regions are dead, and the survivor already owns their sections.
    default void onRegionsMerged(Region survivor, List<Region> merged) {
    }

    // The original keeps the largest component. The regions in splitOff are new and already own
    // their sections.
    default void onRegionSplit(Region original, List<Region> splitOff) {
    }

    default void onRegionDestroyed(Region region) {
    }
}
