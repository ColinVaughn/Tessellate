package org.texboobcat.tessellate.region;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;

// A behavior that searches for a point of interest, such as a free bed, in every chunk section
// within 48 blocks. Vanilla lets 20 to 39 ticks go by between two searches of a mob.
//
// It goes by the game time for that, and in a slow region the game time goes up by more than one from
// tick to tick. Its mobs would search in more and more of their ticks, which slows the region down
// further. So once a mob has missed a tick, its own ticks count as well.
public final class PausedSearch<E extends LivingEntity> implements BehaviorControl<E> {

    private static final int SHORTEST_PAUSE = 20;

    private final BehaviorControl<E> search;
    // The mob's tick count.
    private int notBefore;
    // How far the mob's tick count was behind the game time. Grows with each tick it misses.
    private long behind;

    private PausedSearch(BehaviorControl<E> search) {
        this.search = search;
    }

    public static <E extends LivingEntity> BehaviorControl<E> of(BehaviorControl<E> search) {
        return new PausedSearch<>(search);
    }

    @Override
    public Behavior.Status getStatus() {
        return this.search.getStatus();
    }

    // The search returns true if it has looked, whether it found anything or not.
    @Override
    public boolean tryStart(ServerLevel level, E mob, long gameTime) {
        boolean missedTicks = gameTime - mob.tickCount > this.behind;
        if (missedTicks && mob.tickCount < this.notBefore
            || !this.search.tryStart(level, mob, gameTime)) {
            return false;
        }
        this.notBefore = mob.tickCount + SHORTEST_PAUSE + mob.getRandom().nextInt(SHORTEST_PAUSE);
        this.behind = gameTime - mob.tickCount;
        return true;
    }

    @Override
    public void tickOrStop(ServerLevel level, E mob, long gameTime) {
        this.search.tickOrStop(level, mob, gameTime);
    }

    @Override
    public void doStop(ServerLevel level, E mob, long gameTime) {
        this.search.doStop(level, mob, gameTime);
    }

    @Override
    public String debugString() {
        return this.search.debugString();
    }
}
