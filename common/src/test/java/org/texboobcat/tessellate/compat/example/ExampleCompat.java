package org.texboobcat.tessellate.compat.example;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Runtime half of {@link ExampleModule}, like {@code SableCompat}: the code its runtime hook
 * runs. Only loaded when the hook is installed, so it may use game and mod types; a missing API
 * should surface as a {@link ReflectiveOperationException}, {@link LinkageError} or
 * {@link RuntimeException}, which the ledger records as a failed hook.
 */
final class ExampleCompat {

    static final AtomicInteger INSTALLS = new AtomicInteger();

    private ExampleCompat() {
    }

    static String installListener() {
        // A real hook would look up the mod's API and register with it here.
        INSTALLS.incrementAndGet();
        return "widget changes reported from region workers";
    }
}
