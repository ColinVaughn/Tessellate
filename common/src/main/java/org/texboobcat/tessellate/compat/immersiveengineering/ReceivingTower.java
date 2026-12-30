package org.texboobcat.tessellate.compat.immersiveengineering;

/** The state of a radio tower, which other towers and its own wires mark as dirty. */
public interface ReceivingTower {

    /** Returns and clears the mark for new signals from other towers. */
    boolean tessellate$takeReceivingDirty();

    /** Returns and clears the mark for new signals to send. */
    boolean tessellate$takeSendingDirty();
}
