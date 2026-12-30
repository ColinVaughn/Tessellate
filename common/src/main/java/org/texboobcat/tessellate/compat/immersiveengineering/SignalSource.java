package org.texboobcat.tessellate.compat.immersiveengineering;

/** A redstone connector, whose signal the main thread reads when it is marked as changed. */
public interface SignalSource {

    /** Call before reading the signal, so that a later change marks it again. */
    void tessellate$markRead();
}
