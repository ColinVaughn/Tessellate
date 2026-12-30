package org.texboobcat.tessellate.compat.curios;

import com.google.common.collect.ForwardingMap;

import java.util.HashMap;
import java.util.Map;

/** A cache map with separate contents for each thread. */
public final class PerThreadMap<K, V> extends ForwardingMap<K, V> {

    private final ThreadLocal<Map<K, V>> maps = ThreadLocal.withInitial(HashMap::new);

    @Override
    protected Map<K, V> delegate() {
        return this.maps.get();
    }
}
