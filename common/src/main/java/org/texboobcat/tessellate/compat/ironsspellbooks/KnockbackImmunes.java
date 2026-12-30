package org.texboobcat.tessellate.compat.ironsspellbooks;

import java.util.UUID;
import java.util.function.UnaryOperator;

/** Entities that ignore their next knockback, by the server tick they were hit in. */
final class KnockbackImmunes extends SharedHashMap<UUID, Integer> {

    private static final long serialVersionUID = 1L;

    KnockbackImmunes() {
        super(UnaryOperator.identity());
    }

    // The mod unboxes this after containsKey, and another region may have removed the entry since.
    @Override
    public Integer get(Object entity) {
        return this.getOrDefault(entity, 0);
    }
}
