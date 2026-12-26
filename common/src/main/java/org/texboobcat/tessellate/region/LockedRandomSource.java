package org.texboobcat.tessellate.region;

import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;

/**
 * A generator whose state several threads share and the world saves, such as that of a loot table's
 * random sequence. {@link ThreadLocalRandomSource} would lose the state. Each draw locks the
 * generator, not this object, as every use of a sequence has a wrapper of its own.
 */
public record LockedRandomSource(RandomSource source) implements RandomSource {

    @Override
    public RandomSource fork() {
        synchronized (this.source) {
            return this.source.fork();
        }
    }

    @Override
    public PositionalRandomFactory forkPositional() {
        synchronized (this.source) {
            return this.source.forkPositional();
        }
    }

    @Override
    public void setSeed(long seed) {
        synchronized (this.source) {
            this.source.setSeed(seed);
        }
    }

    @Override
    public int nextInt() {
        synchronized (this.source) {
            return this.source.nextInt();
        }
    }

    @Override
    public int nextInt(int bound) {
        synchronized (this.source) {
            return this.source.nextInt(bound);
        }
    }

    @Override
    public long nextLong() {
        synchronized (this.source) {
            return this.source.nextLong();
        }
    }

    @Override
    public boolean nextBoolean() {
        synchronized (this.source) {
            return this.source.nextBoolean();
        }
    }

    @Override
    public float nextFloat() {
        synchronized (this.source) {
            return this.source.nextFloat();
        }
    }

    @Override
    public double nextDouble() {
        synchronized (this.source) {
            return this.source.nextDouble();
        }
    }

    @Override
    public double nextGaussian() {
        synchronized (this.source) {
            return this.source.nextGaussian();
        }
    }
}
