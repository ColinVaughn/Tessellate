package org.texboobcat.tessellate.compat.naturalist;

import org.texboobcat.tessellate.compat.AddedFields;

import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Set;

/**
 * Replaces the set of large animals' parts that Naturalist adds to each level, so it can change
 * while other regions search it. Compares by identity: entities are equal by id, and a part's id
 * changes. Some Naturalist releases use a plain HashSet.
 */
public final class MobParts<T> extends AbstractSet<T> {

    private static final String FIELD = "naturalist$mobParts";

    private volatile Object[] parts = new Object[0];

    /** Replaces a new level's set, if Naturalist added one. */
    public static void install(Object level, Class<?> levelClass) {
        AddedFields.replace(level, levelClass, FIELD, Set.class, new MobParts<>());
    }

    @Override
    public synchronized boolean add(T part) {
        Object[] old = this.parts;
        if (indexOf(old, part) >= 0) {
            return false;
        }
        Object[] next = Arrays.copyOf(old, old.length + 1);
        next[old.length] = part;
        this.parts = next;
        return true;
    }

    @Override
    public synchronized boolean remove(Object part) {
        Object[] old = this.parts;
        int index = indexOf(old, part);
        if (index < 0) {
            return false;
        }
        Object[] next = Arrays.copyOf(old, old.length - 1);
        System.arraycopy(old, index + 1, next, index, next.length - index);
        this.parts = next;
        return true;
    }

    @Override
    public boolean contains(Object part) {
        return indexOf(this.parts, part) >= 0;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Iterator<T> iterator() {
        return (Iterator<T>) Arrays.asList(this.parts).iterator();
    }

    @Override
    public int size() {
        return this.parts.length;
    }

    private static int indexOf(Object[] parts, Object part) {
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == part) {
                return i;
            }
        }
        return -1;
    }
}
