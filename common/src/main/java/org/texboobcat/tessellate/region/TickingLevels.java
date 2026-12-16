package org.texboobcat.tessellate.region;

// Implemented by TickingTrackerMixin. Workers check ticking range constantly, and in async mode
// they can do so while the main thread's distance-manager update rehashes the level map, so they
// read a copy published after each update instead.
public interface TickingLevels {

    int tessellate$tickingLevel(long chunkPos);
}
