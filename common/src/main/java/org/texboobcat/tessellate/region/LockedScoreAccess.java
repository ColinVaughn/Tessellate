package org.texboobcat.tessellate.region;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.world.scores.ScoreAccess;

import javax.annotation.Nullable;

/** A score that several regions can add to at once. Vanilla reads it, adds, and writes it. */
public record LockedScoreAccess(ScoreAccess score, Object monitor) implements ScoreAccess {

    @Override
    public int get() {
        return this.score.get();
    }

    @Override
    public void set(int value) {
        synchronized (this.monitor) {
            this.score.set(value);
        }
    }

    @Override
    public int add(int increment) {
        synchronized (this.monitor) {
            return this.score.add(increment);
        }
    }

    @Override
    public boolean locked() {
        return this.score.locked();
    }

    @Override
    public void unlock() {
        this.score.unlock();
    }

    @Override
    public void lock() {
        this.score.lock();
    }

    @Override
    @Nullable
    public Component display() {
        return this.score.display();
    }

    @Override
    public void display(@Nullable Component value) {
        this.score.display(value);
    }

    @Override
    public void numberFormatOverride(@Nullable NumberFormat format) {
        this.score.numberFormatOverride(format);
    }
}
