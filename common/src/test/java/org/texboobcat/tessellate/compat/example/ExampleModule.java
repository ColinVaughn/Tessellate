package org.texboobcat.tessellate.compat.example;

import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.CompatModule;
import org.texboobcat.tessellate.compat.patch.Expect;
import org.texboobcat.tessellate.compat.patch.MethodQuery;
import org.texboobcat.tessellate.compat.patch.PatchOp;
import org.texboobcat.tessellate.compat.patch.RuntimeHook;

import java.util.List;

/**
 * Template for supporting another mod; copy this package (see "Supporting another mod" in
 * {@code docs/compat-patches.md}). The mod, {@code example}, is made up: its one class,
 * {@code com.example.widgets.WidgetCache}, exists only as a stand-in built in
 * {@link ExampleModuleTest}.
 *
 * A real mod splits this the way Sable does: constants and patches in {@code <Mod>Patches},
 * symbols in {@code <Mod>Symbols}, hooks in {@code <Mod>Hooks}, runtime hooks in
 * {@code <Mod>Compat}, and this class only listing them.
 */
public final class ExampleModule implements CompatModule {

    public static final String MOD_ID = "example";
    /** Releases the patches were audited against; the anchor mixin repeats it. */
    public static final String VERSIONS = "[1.0.0,1.2.0]";
    // The mod's classes are named, never referenced: Mixin is running when this is read.
    public static final String WIDGET_CACHE = "com.example.widgets.WidgetCache";
    static final String LISTENER_ID = "example.widgets.worker-listener";

    private static final List<ClassPatch> PATCHES = List.of(
        ClassPatch.builder("example.widget-cache.synchronized-clear")
            .mod(MOD_ID, VERSIONS)
            .target(WIDGET_CACHE)
            .describe("Clearing the widget cache takes its lock, so a region worker never sees "
                + "it half cleared.")
            .op(PatchOp.synchronize(MethodQuery.named("clear").args(), Expect.exactly(1)))
            .build()
    );

    @Override
    public String modId() {
        return MOD_ID;
    }

    @Override
    public String name() {
        return "Example";
    }

    @Override
    public String versions() {
        return VERSIONS;
    }

    @Override
    public List<ClassPatch> patches() {
        return PATCHES;
    }

    @Override
    public String anchorMixin() {
        return "org.texboobcat.tessellate.compat.example.ExampleAnchorMixin";
    }

    @Override
    public List<RuntimeHook> runtimeHooks() {
        // One static call in a lambda, so building this list loads nothing of the mod's.
        return List.of(new RuntimeHook(LISTENER_ID, "com.example.widgets.WidgetEvents",
            "WidgetEvents API not found", () -> ExampleCompat.installListener()));
    }
}
