package org.texboobcat.tessellate.compat.patch;

import dev.architectury.injectables.annotations.ExpectPlatform;

import java.util.Optional;

/**
 * Loader queries that work while mixins are still being applied, before Architectury's
 * {@code Platform} is usable.
 */
public final class ModEnvironment {

    private ModEnvironment() {
    }

    /** The version of an installed mod, or empty when it is not installed. */
    @ExpectPlatform
    public static Optional<String> modVersion(String modId) {
        throw new AssertionError();
    }
}
