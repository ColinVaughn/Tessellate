package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalIntRef;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.minecraft.stats.Stat;
import net.minecraft.stats.StatsCounter;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

// Two regions can add to one stat of a player at once, such as for the hits of their arrows. The
// second one to write adds what the first did since it read the stat. No lock covers both steps:
// NeoForge fires an event between them, whose listeners may wait for a region.
@Mixin(StatsCounter.class)
public abstract class StatsCounterMixin {

    // What increment read, for the setValue it calls.
    @Unique
    private static final ThreadLocal<Integer> tessellate$HANDED_OVER = new ThreadLocal<>();
    // The same for the setValue that is running, or null if increment did not call it.
    @Unique
    private static final ThreadLocal<Integer> tessellate$READ = new ThreadLocal<>();

    @WrapOperation(method = "increment", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/stats/StatsCounter;getValue(Lnet/minecraft/stats/Stat;)I"))
    private int tessellate$readStat(StatsCounter counter, Stat<?> stat,
                                    Operation<Integer> original,
                                    @Share("read") LocalIntRef read) {
        int value = original.call(counter, stat);
        read.set(value);
        return value;
    }

    @WrapOperation(method = "increment", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/stats/StatsCounter;setValue(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/stats/Stat;I)V"))
    private void tessellate$handOver(StatsCounter counter, Player player, Stat<?> stat, int value,
                                     Operation<Void> original, @Share("read") LocalIntRef read) {
        tessellate$HANDED_OVER.set(read.get());
        try {
            original.call(counter, player, stat, value);
        } finally {
            tessellate$HANDED_OVER.remove();
        }
    }

    // A listener of the event can count or set other stats, or this one, meanwhile.
    @WrapMethod(method = "setValue")
    private void tessellate$takeOver(Player player, Stat<?> stat, int value,
                                     Operation<Void> original) {
        Integer outer = tessellate$READ.get();
        tessellate$READ.set(tessellate$HANDED_OVER.get());
        tessellate$HANDED_OVER.remove();
        try {
            original.call(player, stat, value);
        } finally {
            if (outer != null) {
                tessellate$READ.set(outer);
            } else {
                tessellate$READ.remove();
            }
        }
    }

    @WrapOperation(method = "setValue", at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/objects/Object2IntMap;put(Ljava/lang/Object;I)I"))
    private int tessellate$addToWhatIsThere(Object2IntMap<?> stats, Object key, int value,
                                            Operation<Integer> original,
                                            Player player, Stat<?> stat, int asked) {
        Integer read = tessellate$READ.get();
        // A listener can have the event count another stat.
        if (read == null || key != stat) {
            return original.call(stats, key, value);
        }
        // The map is its own lock.
        synchronized (stats) {
            long added = (long) stats.getInt(key) - read;
            return original.call(stats, key, (int) Math.min(value + added, Integer.MAX_VALUE));
        }
    }
}
