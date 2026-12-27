package org.texboobcat.tessellate.compat.quark;

import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.Stream;

// Quark takes a player with stream().findAny() and calls remove() only if it keeps it. The thread owns
// the player from stream() on, so that no other region gets the same one in between.
public final class FreePlayers<E> extends AbstractSet<E> {

    private final Queue<E> free = new ConcurrentLinkedQueue<>();
    private final ThreadLocal<Hold<E>> holds = ThreadLocal.withInitial(Hold::new);

    private static final class Hold<E> {
        private E player;
        private boolean making;
    }

    @Override
    public Stream<E> stream() {
        Hold<E> hold = this.holds.get();
        if (hold.player == null) {
            hold.player = this.free.poll();
        }
        hold.making = hold.player == null;
        return Stream.ofNullable(hold.player);
    }

    @Override
    public boolean add(E player) {
        Hold<E> hold = this.holds.get();
        if (!hold.making) {
            return this.free.add(player);
        }
        hold.making = false;
        hold.player = player;
        return true;
    }

    @Override
    public boolean remove(Object player) {
        Hold<E> hold = this.holds.get();
        if (hold.player != player) {
            return this.free.remove(player);
        }
        hold.player = null;
        return player != null;
    }

    @Override
    public Iterator<E> iterator() {
        return this.free.iterator();
    }

    @Override
    public int size() {
        return this.free.size();
    }
}
