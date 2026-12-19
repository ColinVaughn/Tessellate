package org.texboobcat.tessellate.compat.patch;

/**
 * Installs a {@link CompatModule}'s {@link RuntimeHook}s and records each in the
 * {@link PatchLedger}: disabled by {@code -Dtessellate.patches.disable}, unsupported outside the
 * module's version range, applied, or failed with the exception that stopped it.
 */
public final class RuntimeHooks {

    private RuntimeHooks() {
    }

    /** Installs every hook of a module whose mod is installed at {@code version}. */
    public static void install(CompatModule module, String version) {
        for (RuntimeHook hook : module.runtimeHooks()) {
            install(module, hook, version);
        }
    }

    private static void install(CompatModule module, RuntimeHook hook, String version) {
        String modId = module.modId();
        if (PatchSwitches.isDisabled(hook.id())) {
            PatchLedger.recordDisabled(hook.id(), modId, version, hook.target());
            return;
        }
        if (!VersionRange.parse(module.versions()).contains(version)) {
            PatchLedger.recordUnsupported(hook.id(), modId, version, hook.target(),
                module.name() + " " + version + " is outside " + module.versions());
            return;
        }
        String detail;
        try {
            detail = hook.installer().install();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            // A hook that cannot install leaves the mod as it was; never stop the game for it.
            PatchLedger.recordRuntime(hook.id(), modId, version, hook.target(), false,
                hook.failure() + ": " + e);
            return;
        }
        PatchLedger.recordRuntime(hook.id(), modId, version, hook.target(), true,
            detail == null ? "installed" : detail);
    }
}
