package org.texboobcat.tessellate.region;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

// Gives every thread its own generator. Level.random is a LegacyRandomSource, which is not
// thread-safe, and all region workers draw from it. RandomSource.createThreadSafe() would be
// correct too, but every draw would contend on one AtomicLong.
//
// Values cannot be reproduced from a seed. Vanilla seeds Level.random randomly, so they never
// could.
public final class ThreadLocalRandomSource implements RandomSource {

    public interface BlockRandomAccess {
        int tessellate$nextBlockRandomBits();
    }

    private final ThreadLocal<RandomSource> delegate =
        ThreadLocal.withInitial(RandomSource::createNewThreadLocalInstance);
    // The server thread builds the level and makes most draws; it skips the ThreadLocal lookup.
    private final Thread owner = Thread.currentThread();
    private final RandomSource ownerRandom = this.delegate.get();

    private RandomSource get() {
        return Thread.currentThread() == this.owner ? this.ownerRandom : this.delegate.get();
    }

    @Override
    public RandomSource fork() {
        return get().fork();
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        return get().forkPositional();
    }

    // Seeds only the calling thread's generator. Vanilla seeds and then draws on the same thread;
    // reseeding the generators of other threads would be a data race.
    @Override
    public void setSeed(long seed) {
        get().setSeed(seed);
    }

    @Override
    public int nextInt() {
        return get().nextInt();
    }

    @Override
    public int nextInt(int bound) {
        return get().nextInt(bound);
    }

    @Override
    public long nextLong() {
        return get().nextLong();
    }

    @Override
    public boolean nextBoolean() {
        return get().nextBoolean();
    }

    @Override
    public float nextFloat() {
        return get().nextFloat();
    }

    @Override
    public double nextDouble() {
        return get().nextDouble();
    }

    @Override
    public double nextGaussian() {
        return get().nextGaussian();
    }
}
