package org.texboobcat.tessellate.region;

import com.google.common.collect.Iterables;
import it.unimi.dsi.fastutil.ints.IntCollection;
import it.unimi.dsi.fastutil.ints.IntIterator;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.texboobcat.tessellate.PlatformHooks;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongFunction;

/**
 * Records which entities vanilla counts towards the mob caps, so the parallel spawner need not read
 * every entity again. Not thread-safe, and good for one count.
 */
public final class SpawnCount implements NaturalSpawner.ChunkGetter {

    private final LongFunction<LevelChunk> chunks;
    @Nullable private final ParallelNaturalSpawner.Tally tally;
    private final List<ChunkPos> mobChunks = new ArrayList<>();
    private final List<MobCategory> mobCategories = new ArrayList<>();
    private int counted;
    @Nullable private Entity current;

    /** {@code tally} is null if the parallel spawner will not run. */
    public SpawnCount(LongFunction<LevelChunk> chunks,
                      @Nullable ParallelNaturalSpawner.Tally tally) {
        this.chunks = chunks;
        this.tally = tally;
    }

    public Iterable<Entity> watch(Iterable<Entity> entities) {
        return Iterables.transform(entities, entity -> this.current = entity);
    }

    // Vanilla asks for an entity's chunk only once it knows that the entity counts.
    @Override
    public void query(long chunkPos, Consumer<LevelChunk> consumer) {
        LevelChunk chunk = this.chunks.apply(chunkPos);
        if (chunk == null) {
            return;
        }
        Entity entity = this.current;
        if (entity != null) {
            this.counted++;
            MobCategory category = PlatformHooks.getClassification(entity, true);
            boolean mob = entity instanceof Mob;
            if (mob) {
                this.mobChunks.add(chunk.getPos());
                this.mobCategories.add(category);
            }
            if (this.tally != null) {
                this.tally.add(entity.getType(), entity.blockPosition(), category, mob, chunk);
            }
        }
        consumer.accept(chunk);
    }

    /** False if a mod made vanilla count entities without asking for their chunk here. */
    public boolean isComplete(IntCollection vanillaCounts) {
        int vanilla = 0;
        for (IntIterator each = vanillaCounts.iterator(); each.hasNext(); ) {
            vanilla += each.nextInt();
        }
        return this.counted >= vanilla;
    }

    /** Replays the calls vanilla would have made to {@code caps} during the count. */
    public void addMobsTo(LocalMobCapCalculator caps) {
        for (int i = 0; i < this.mobChunks.size(); i++) {
            caps.addMob(this.mobChunks.get(i), this.mobCategories.get(i));
        }
    }

    @Nullable
    ParallelNaturalSpawner.Tally tally() {
        return this.tally;
    }
}
