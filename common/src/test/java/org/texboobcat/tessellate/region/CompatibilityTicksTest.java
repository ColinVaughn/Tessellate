package org.texboobcat.tessellate.region;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.Config;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompatibilityTicksTest {

    @BeforeAll
    static void bootstrapMinecraft() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void restoreDefaults() {
        Config.reset();
        CompatibilityTicks.configureRemoteEntitySerialization(false);
    }

    @Test
    void entityTicksRemainParallelByDefault() throws Exception {
        Config.reset();
        CountDownLatch bothEntered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<?> first = workers.submit(() -> runBlockingTick(bothEntered, release));
            Future<?> second = workers.submit(() -> runBlockingTick(bothEntered, release));

            assertTrue(bothEntered.await(1, TimeUnit.SECONDS));
            release.countDown();
            first.get(1, TimeUnit.SECONDS);
            second.get(1, TimeUnit.SECONDS);
        } finally {
            release.countDown();
        }
    }

    @Test
    void remoteCompatibilityModeSerializesOnlyEntityTicks() throws Exception {
        Config.reset();
        CompatibilityTicks.configureRemoteEntitySerialization(true);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch unrelatedWorkRan = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        CountDownLatch secondEntered = new CountDownLatch(1);
        try (ExecutorService workers = Executors.newFixedThreadPool(2)) {
            Future<?> first = workers.submit(() -> runBlockingTick(firstEntered, releaseFirst));
            assertTrue(firstEntered.await(1, TimeUnit.SECONDS));

            workers.submit(unrelatedWorkRan::countDown);
            assertTrue(unrelatedWorkRan.await(1, TimeUnit.SECONDS));

            Future<?> second = workers.submit(() -> {
                secondStarted.countDown();
                CompatibilityTicks.runEntityTick(secondEntered::countDown);
            });
            assertTrue(secondStarted.await(1, TimeUnit.SECONDS));
            assertFalse(secondEntered.await(50, TimeUnit.MILLISECONDS));

            releaseFirst.countDown();
            assertTrue(secondEntered.await(1, TimeUnit.SECONDS));
            first.get(1, TimeUnit.SECONDS);
            second.get(1, TimeUnit.SECONDS);
        } finally {
            releaseFirst.countDown();
        }
    }

    @Test
    void failedEntityTypeSurvivesWorkerFailureWrapping() {
        RuntimeException entityFailure = CompatibilityTicks.entityTickFailure(
            "example:unsafe", new IllegalStateException("mod failure"));

        assertEquals("example:unsafe", CompatibilityTicks.failedEntityTypeId(
            new IllegalStateException("region failure", entityFailure)));
    }

    @Test
    void failedBlockEntityTypeSurvivesWorkerFailureWrapping() {
        RuntimeException blockEntityFailure = CompatibilityTicks.blockEntityTickFailure(
            "example:machine", new IllegalStateException("mod failure"));

        assertEquals("example:machine", CompatibilityTicks.failedBlockEntityTypeId(
            new IllegalStateException("region failure", blockEntityFailure)));
    }

    // The main thread ticks an entity no region owns, whose search waits for a region that is itself
    // about to tick an entity.
    @Test
    void aMainThreadEntityTickCanWaitForARegionThatTicksEntities() {
        Config.reset();
        CompatibilityTicks.configureRemoteEntitySerialization(true);
        RegionTickState state = new RegionTickState(1);
        CountDownLatch mainInsideTick = new CountDownLatch(1);
        RegionWorkers.start();
        try {
            assertTrue(state.tryClaim());
            RegionWorkers.submit(() -> {
                try {
                    // Times out once the main thread waits for the region before its tick.
                    mainInsideTick.await(200, TimeUnit.MILLISECONDS);
                    CompatibilityTicks.runEntityTick(() -> { });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    state.release();
                }
            }, failure -> { });
            assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                CompatibilityTicks.runEntityTick(() -> {
                    mainInsideTick.countDown();
                    state.awaitIdle();
                }));
        } finally {
            RegionWorkers.stop(1);
        }
    }

    @Test
    void configuredEntityTickDefersFromWorker() {
        AtomicBoolean deferred = new AtomicBoolean();
        AtomicBoolean ran = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Config.reset();
        MainThreadTypes.configureEntities(List.of("minecraft:armadillo"));
        RegionWorkers.start();
        try {
            RegionWorkers.submit(() -> deferred.set(CompatibilityTicks.deferEntity(
                EntityType.ARMADILLO, () -> ran.set(true))), failure::set);
            RegionWorkers.awaitIdle();

            assertNull(failure.get());
            assertTrue(deferred.get());
            assertFalse(ran.get());
            assertEquals(1, DeferredMainThreadWork.pendingCount());
            assertEquals(1, MainThreadBoundaries.snapshot(
                MainThreadBoundaries.Boundary.MOD_COMPATIBILITY).pending());

            DeferredMainThreadWork.drain();
            assertTrue(ran.get());
        } finally {
            RegionWorkers.stop();
            DeferredMainThreadWork.reset();
            MainThreadBoundaries.reset();
            MainThreadTypes.configureEntities(List.of());
        }
    }

    private static void runBlockingTick(CountDownLatch entered, CountDownLatch release) {
        CompatibilityTicks.runEntityTick(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(failure);
            }
        });
    }
}
