package org.texboobcat.tessellate.region;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.function.BooleanSupplier;

// Atomic global/local mob-cap reservations. Kept free of Minecraft types so the race-prone
// check-and-increment rule has a small deterministic unit test.
final class NaturalSpawnReservations {

    final class Reservation implements AutoCloseable {
        private final int category;
        private final int[] players;
        private final Runnable rollback;
        private boolean finished;

        private Reservation(int category, int[] players, Runnable rollback) {
            this.category = category;
            this.players = players;
            this.rollback = rollback;
        }

        void commit() {
            synchronized (NaturalSpawnReservations.this) {
                this.finished = true;
            }
        }

        @Override
        public void close() {
            synchronized (NaturalSpawnReservations.this) {
                if (this.finished) {
                    return;
                }
                this.finished = true;
                globalCounts.decrementAndGet(this.category);
                for (int player : this.players) {
                    localCounts[player][this.category]--;
                }
                this.rollback.run();
            }
        }
    }

    // Written only under this object's lock, but atomic so the full-cap check that rejects most
    // spawn attempts on a busy server can read it without the lock every spawn worker shares.
    private final AtomicIntegerArray globalCounts;
    private final int[] globalLimits;
    private final int[][] localCounts;
    private final int[] localLimits;

    NaturalSpawnReservations(int[] globalCounts, int[] globalLimits, int[][] localCounts,
                             int[] localLimits) {
        this.globalCounts = new AtomicIntegerArray(globalCounts);
        this.globalLimits = Arrays.copyOf(globalLimits, globalLimits.length);
        this.localCounts = Arrays.stream(localCounts).map(int[]::clone).toArray(int[][]::new);
        this.localLimits = Arrays.copyOf(localLimits, localLimits.length);
    }

    boolean canReserve(int category, int[] players) {
        if (globalFull(category)) {
            return false;
        }
        synchronized (this) {
            return canReserveLocked(category, players);
        }
    }

    private boolean globalFull(int category) {
        return this.globalCounts.get(category) >= this.globalLimits[category];
    }

    private boolean canReserveLocked(int category, int[] players) {
        if (globalFull(category)) {
            return false;
        }
        for (int player : players) {
            if (this.localCounts[player][category] < this.localLimits[category]) {
                return true;
            }
        }
        return false;
    }

    synchronized Reservation tryReserve(int category, int[] players,
                                        BooleanSupplier extraAdmission,
                                        Runnable extraReservation, Runnable extraRollback) {
        if (!canReserveLocked(category, players) || !extraAdmission.getAsBoolean()) {
            return null;
        }
        this.globalCounts.incrementAndGet(category);
        for (int player : players) {
            this.localCounts[player][category]++;
        }
        try {
            extraReservation.run();
        } catch (Throwable failure) {
            this.globalCounts.decrementAndGet(category);
            for (int player : players) {
                this.localCounts[player][category]--;
            }
            throw failure;
        }
        return new Reservation(category, Arrays.copyOf(players, players.length), extraRollback);
    }

    int globalCount(int category) {
        return this.globalCounts.get(category);
    }

    synchronized int localCount(int player, int category) {
        return this.localCounts[player][category];
    }
}
