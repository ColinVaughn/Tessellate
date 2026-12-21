package org.texboobcat.tessellate.compat.patch;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every {@link ClassPatch} Tessellate ships, gathered from {@link CompatModules} and checked when
 * this class loads: module ids are unique, each patch belongs to its module's mod and version
 * range, and every patch and runtime hook id is unique and starts with its mod id. A mistake fails
 * here, at startup and in tests, rather than as a patch that silently never runs.
 */
public final class PatchRegistry {

    private static final List<CompatModule> MODULES = List.copyOf(CompatModules.all());
    private static final List<ClassPatch> PATCHES = build(MODULES);

    private PatchRegistry() {
    }

    /** Every patch of every module, in module order. */
    public static List<ClassPatch> all() {
        return PATCHES;
    }

    public static List<CompatModule> modules() {
        return MODULES;
    }

    /** Checks {@code modules} and lists their patches; throws {@link IllegalStateException}. */
    static List<ClassPatch> build(List<CompatModule> modules) {
        Set<String> modIds = new HashSet<>();
        Set<String> ids = new HashSet<>();
        List<ClassPatch> patches = new ArrayList<>();
        for (CompatModule module : modules) {
            if (!modIds.add(module.modId())) {
                throw new IllegalStateException("duplicate compat module " + module.modId());
            }
            VersionRange versions = versions(module);
            for (ClassPatch patch : module.patches()) {
                checkPatch(module, versions, patch);
                claim(ids, module, patch.id());
                patches.add(patch);
            }
            for (RuntimeHook hook : module.runtimeHooks()) {
                claim(ids, module, hook.id());
            }
        }
        return List.copyOf(patches);
    }

    private static VersionRange versions(CompatModule module) {
        try {
            return VersionRange.parse(module.versions());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("compat module " + module.modId()
                + " has a bad version range: " + e.getMessage(), e);
        }
    }

    private static void checkPatch(CompatModule module, VersionRange versions, ClassPatch patch) {
        if (!module.modId().equals(patch.modId())) {
            throw new IllegalStateException("patch " + patch.id() + " is for mod " + patch.modId()
                + " but listed in compat module " + module.modId());
        }
        // Compared as written: the anchor mixin's @CompatMixin repeats the same string.
        if (!versions.toString().equals(patch.versions().toString())) {
            throw new IllegalStateException("patch " + patch.id() + " is written for "
                + patch.versions() + " but compat module " + module.modId() + " was audited for "
                + versions);
        }
    }

    // Patch and runtime hook ids share one namespace: the disable switch and the ledger.
    private static void claim(Set<String> ids, CompatModule module, String id) {
        if (!id.startsWith(module.modId() + ".")) {
            throw new IllegalStateException("compat id " + id + " must start with "
                + module.modId() + ".");
        }
        if (!ids.add(id)) {
            throw new IllegalStateException("duplicate compat patch id " + id);
        }
    }
}
