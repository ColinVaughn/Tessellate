package org.texboobcat.tessellate.mixin;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.PotentialCalculator;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NaturalSpawner.SpawnState.class)
public interface NaturalSpawnerSpawnStateInvoker {

    @Invoker("afterSpawn")
    void tessellate$afterSpawn(Mob mob, ChunkAccess chunk);

    @Accessor("mobCategoryCounts")
    Object2IntOpenHashMap<MobCategory> tessellate$counts();

    @Accessor("localMobCapCalculator")
    LocalMobCapCalculator tessellate$localCaps();

    @Accessor("spawnPotential")
    PotentialCalculator tessellate$potential();
}
