package org.texboobcat.tessellate.compat.patch;

import java.util.Objects;

/**
 * A change a {@link CompatModule} makes at startup rather than in bytecode, such as registering a
 * worker chunk resolver. It is recorded in the {@link PatchLedger} with the patches and honours the
 * same disable switch and version range; see {@link RuntimeHooks}.
 *
 * @param id      a patch-style id starting with the module's mod id and a dot
 * @param target  the mod class the hook relies on, for reports
 * @param failure what a failure means, such as {@code SubLevelContainer API not found}; the
 *                ledger records it followed by the exception
 * @param installer installs the hook; a lambda making one static call into a separate class, so
 *                  that building this record loads no game or mod class
 */
public record RuntimeHook(String id, String target, String failure, Installer installer) {

    public RuntimeHook {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(failure, "failure");
        Objects.requireNonNull(installer, "installer");
    }

    /**
     * Installs a hook and describes what it changed; throws when the mod lacks what it needs. A
     * {@link ReflectiveOperationException}, {@link LinkageError} or {@link RuntimeException} is
     * recorded as a failed hook; any other {@link Error} propagates.
     */
    @FunctionalInterface
    public interface Installer {
        String install() throws ReflectiveOperationException;
    }
}
