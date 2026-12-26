package org.texboobcat.tessellate.guard;

import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.Region;

import javax.annotation.Nullable;

// No current region means the main thread, which may touch anything.
public final class RegionThreadContext {

    private static final ThreadLocal<Binding> CURRENT = new ThreadLocal<>();

    private RegionThreadContext() {
    }

    // source is the boundary-accounting label, built once per region task rather than per deferral.
    // outer is the binding this one replaced, restored by exit(): a bound caller running a nested
    // bound task inline (runAllAndWait runs a single task on the calling thread) keeps its scope.
    public record Binding(Region region, String levelKey, String source, @Nullable Binding outer) {
        public Binding(Region region, String levelKey, @Nullable Binding outer) {
            this(region, levelKey, MainThreadBoundaries.source(levelKey, region.id()), outer);
        }
    }

    public static void enter(Region region, String levelKey) {
        CURRENT.set(new Binding(region, levelKey, CURRENT.get()));
    }

    public static void exit() {
        Binding binding = CURRENT.get();
        if (binding != null && binding.outer() != null) {
            CURRENT.set(binding.outer());
        } else {
            CURRENT.remove();
        }
    }

    public static void clear() {
        CURRENT.remove();
    }

    @Nullable
    public static Binding currentBinding() {
        return CURRENT.get();
    }

    @Nullable
    public static Region current() {
        Binding binding = CURRENT.get();
        return binding == null ? null : binding.region();
    }

    public static boolean onMainThread() {
        return CURRENT.get() == null;
    }
}
