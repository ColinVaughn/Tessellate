package org.texboobcat.tessellate.compat.immersiveengineering;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;

/**
 * The entities moved by a conveyor this tick. Per thread is enough, as an entity meets all its
 * conveyors of a tick on one thread.
 */
public final class HandledEntities {

    private static final ThreadLocal<HandledEntities> CURRENT =
        ThreadLocal.withInitial(HandledEntities::new);

    private final IntSet ids = new IntOpenHashSet();
    private long tick = Long.MIN_VALUE;

    private HandledEntities() {
    }

    /** Returns false if a conveyor already moved the entity this tick. */
    public static boolean add(int entityId, long gameTime) {
        HandledEntities handled = CURRENT.get();
        if (handled.tick != gameTime) {
            handled.tick = gameTime;
            handled.ids.clear();
        }
        return handled.ids.add(entityId);
    }
}
