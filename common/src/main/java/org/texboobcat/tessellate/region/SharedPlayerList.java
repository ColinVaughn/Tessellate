package org.texboobcat.tessellate.region;

import javax.annotation.Nullable;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The players of a level or of the server. Workers look through them all the time, for the nearest
 * one or to send something, while the main thread adds and removes some.
 *
 * Vanilla also goes through them by index. The last one can be gone by the time such a loop gets
 * it, so then it gets the player that was removed last, as if it had been faster.
 */
public final class SharedPlayerList<E> extends CopyOnWriteArrayList<E> {

    @Nullable
    private transient volatile E lastRemoved;

    @Override
    public E get(int index) {
        try {
            return super.get(index);
        } catch (IndexOutOfBoundsException e) {
            E removed = this.lastRemoved;
            if (index < 0 || removed == null) {
                throw e;
            }
            return removed;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public boolean remove(Object player) {
        // Set first: whoever no longer finds the player in the list must find it here.
        if (this.contains(player)) {
            this.lastRemoved = (E) player;
        }
        return super.remove(player);
    }

    @Override
    public E remove(int index) {
        this.lastRemoved = super.get(index);
        return super.remove(index);
    }
}
