package org.texboobcat.tessellate.region;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

// A list a region works through, possibly over several of its turns.
public final class WorkCursor<T> {

    private Supplier<List<T>> source;
    private List<T> items;
    private int next;

    public WorkCursor(List<T> items) {
        this.items = items;
    }

    // The list is made by the first worker that needs it.
    public WorkCursor(Supplier<List<T>> source) {
        this.source = source;
    }

    // Goes on until the list is done or the region has to stop; true if it is done. Always does at
    // least one item, so that a region gets somewhere in every turn.
    public boolean advance(Consumer<T> work) {
        List<T> list = items();
        while (this.next < list.size()) {
            work.accept(list.get(this.next++));
            if (RegionWorkers.shouldStop()) {
                break;
            }
        }
        return this.next >= list.size();
    }

    public boolean finished() {
        return this.next >= items().size();
    }

    List<T> remaining() {
        return items().subList(this.next, items().size());
    }

    // Removes and returns the items left that match.
    List<T> take(Predicate<T> wanted) {
        List<T> taken = new ArrayList<>();
        List<T> kept = new ArrayList<>();
        for (T item : remaining()) {
            (wanted.test(item) ? taken : kept).add(item);
        }
        replace(kept);
        return taken;
    }

    void add(List<T> more) {
        List<T> all = new ArrayList<>(remaining());
        all.addAll(more);
        replace(all);
    }

    private void replace(List<T> list) {
        this.items = list;
        this.next = 0;
    }

    private List<T> items() {
        if (this.items == null) {
            this.items = this.source.get();
            this.source = null;
        }
        return this.items;
    }
}
