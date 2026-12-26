package org.texboobcat.tessellate.compat.patch;

import org.texboobcat.tessellate.compat.create.CreateModule;
import org.texboobcat.tessellate.compat.sable.SableModule;

import java.util.List;

/**
 * Every mod Tessellate ships compatibility for. Supporting another mod means adding its
 * {@link CompatModule} here; {@link PatchRegistry} checks the list when it loads.
 */
public final class CompatModules {

    private static final List<CompatModule> MODULES = List.of(
        new SableModule(),
        new CreateModule()
    );

    private CompatModules() {
    }

    public static List<CompatModule> all() {
        return MODULES;
    }
}
