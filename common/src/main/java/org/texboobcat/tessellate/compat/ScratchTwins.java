package org.texboobcat.tessellate.compat;

import org.joml.Vector3d;

import java.util.IdentityHashMap;
import java.util.Map;

/** Per-thread copies of the static scratch vectors some mods calculate in. */
public final class ScratchTwins {

    private static final ThreadLocal<Map<Vector3d, Vector3d>> TWINS =
        ThreadLocal.withInitial(IdentityHashMap::new);

    private ScratchTwins() {
    }

    /** This thread's copy of {@code shared}, initialized with its values. */
    public static Vector3d of(Vector3d shared) {
        return TWINS.get().computeIfAbsent(shared, Vector3d::new);
    }
}
