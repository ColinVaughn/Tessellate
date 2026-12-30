package org.texboobcat.tessellate.compat.ae2;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EnergyLockTest {

    private final EnergyLock lock = new EnergyLock();
    private final AtomicReference<String> got = new AtomicReference<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    @BeforeEach
    void startWorkers() {
        RegionWorkers.start();
    }

    @AfterEach
    void stopWorkers() {
        RegionWorkers.awaitIdle();
        RegionWorkers.stop();
    }

    private void callOnWorker() {
        RegionWorkers.submit(() -> this.got.set(this.lock.call(() -> "moved", () -> "nothing")),
            this.failure::set);
        RegionWorkers.awaitIdle();
        assertNull(this.failure.get());
    }

    // As when a storage changes its block.
    @Test
    void aRegionGoesOnWhileTheMainThreadWaitsForItWithTheLock() {
        this.lock.call(() -> {
            callOnWorker();
            return null;
        }, () -> null);
        assertEquals("nothing", this.got.get());

        callOnWorker();
        assertEquals("moved", this.got.get());
    }

    @Test
    void aStorageCanUseTheNetworkAgain() {
        assertFalse(EnergyLock.isHeld());
        assertTrue(this.lock.call(() -> this.lock.call(EnergyLock::isHeld, () -> false)
            && EnergyLock.isHeld(), () -> false));
        assertFalse(EnergyLock.isHeld());
    }
}
