package org.texboobcat.tessellate.compat.immersiveengineering;

import com.google.common.collect.MapMaker;
import net.minecraft.world.level.Level;
import org.texboobcat.tessellate.region.MainThreadCalls;

import java.util.Map;
import java.util.function.Supplier;

/**
 * The wire network of each level. Immersive Engineering caches only the last one and its level in
 * two separate fields, so concurrent lookups for two levels can mix them up.
 */
public final class WireNetworks {

    private static final Map<Object, Object> NETWORKS =
        new MapMaker().weakKeys().weakValues().makeMap();

    private WireNetworks() {
    }

    public static Object of(Level level, Supplier<Object> find) {
        return get(level, find);
    }

    /**
     * Changes a network on the main thread without answering worker calls meanwhile. The change can
     * wait for a region, and a call answered then could remove a wire it is about to use.
     */
    public static void change(Runnable change) {
        MainThreadCalls.changeOnMainThread(() -> MainThreadCalls.undisturbed(() -> {
            change.run();
            return null;
        }));
    }

    /** As {@link #change}, for a lookup that can modify the network. */
    public static Object find(Supplier<Object> find) {
        return MainThreadCalls.onMainThread(() -> MainThreadCalls.undisturbed(find));
    }

    static Object get(Object level, Supplier<Object> find) {
        Object known = NETWORKS.get(level);
        if (known == null) {
            known = find.get();
            NETWORKS.put(level, known);
        }
        return known;
    }
}
