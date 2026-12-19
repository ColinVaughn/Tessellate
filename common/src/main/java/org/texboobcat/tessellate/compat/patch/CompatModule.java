package org.texboobcat.tessellate.compat.patch;

import java.util.List;

/**
 * Everything Tessellate ships to make one other mod work on region workers: its bytecode patches,
 * the anchor mixin that gives them a place to run, and any hooks installed once the game is up.
 * Register an instance in {@link CompatModules}; see {@code docs/compat-patches.md}.
 *
 * Modules are read by {@link CompatPatchPlugin} while Mixin is transforming classes, so a
 * module, and everything it loads to answer these methods, must not load a Minecraft class or a
 * class of the mod it patches: no class literals, and name classes by string. A
 * {@link RuntimeHook} installer must be a lambda that makes one static call into a separate class
 * (as {@code SableModule} calls {@code SableCompat}); that class may use game types, since it
 * loads only when the hook is installed.
 */
public interface CompatModule {

    /** The mod's id, such as {@code sable}. Every patch and hook id starts with it and a dot. */
    String modId();

    /** The mod's name as players know it, for messages; defaults to {@link #modId()}. */
    default String name() {
        return this.modId();
    }

    /**
     * A {@link VersionRange} of the releases every patch and hook here was audited against. Each
     * patch declares the same range, as does the anchor mixin's {@link CompatMixin}.
     */
    String versions();

    /** The bytecode patches, in the order they apply to a shared target. */
    List<ClassPatch> patches();

    /**
     * Binary name of the anchor mixin: an empty {@code @Pseudo} mixin in
     * {@code tessellate.compat.mixins.json} whose targets are every patch's target class. A
     * string, never a class literal.
     */
    String anchorMixin();

    /** Hooks installed when Tessellate starts, recorded with the patches; none by default. */
    default List<RuntimeHook> runtimeHooks() {
        return List.of();
    }

    /**
     * Ids of patches without which the mod is not safe on region workers at all, so that region
     * ticking stays serial for the session when one of them is turned off, outside its version
     * range or fails; none by default. Name a patch here when leaving it out would not just cost
     * performance but could deadlock or corrupt the mod, even with the other patches applied.
     */
    default List<String> requiredForParallel() {
        return List.of();
    }

    /**
     * The id {@code -Dtessellate.patches.disable} uses for the anchor mixin,
     * {@code <mod>.<anchor simple name>}. Disabling it disables every patch of this module.
     */
    default String anchorId() {
        String anchor = this.anchorMixin();
        return this.modId() + "." + anchor.substring(anchor.lastIndexOf('.') + 1);
    }
}
