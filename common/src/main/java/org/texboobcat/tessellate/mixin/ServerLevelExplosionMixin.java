package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.CrossRegionExplosions;

import java.util.List;

// An explosion that reaches chunks that are not loaded, such as that of a shell from a cannon,
// happens on the main thread, which loads them. A worker would take their blocks for air. Priority
// is below the default, so that this runs inside Sable's wrapper, which moves an explosion on a
// sub-level to where the sub-level is.
@Mixin(value = ServerLevel.class, priority = 900)
public abstract class ServerLevelExplosionMixin {

    @WrapMethod(method = "explode")
    private Explosion tessellate$explodeWhereChunksLoad(Entity source, DamageSource damage,
            ExplosionDamageCalculator calculator, double x, double y, double z, float radius,
            boolean fire, Level.ExplosionInteraction interaction, ParticleOptions smallParticles,
            ParticleOptions largeParticles, Holder<SoundEvent> sound,
            Operation<Explosion> original) {
        ServerLevel level = (ServerLevel) (Object) this;
        if (!CrossRegionExplosions.reachesMissingChunk(level, x, z, radius)) {
            return original.call(source, damage, calculator, x, y, z, radius, fire, interaction,
                smallParticles, largeParticles, sound);
        }
        CrossRegionExplosions.deferWhole(() -> original.call(source, damage, calculator, x, y, z,
            radius, fire, interaction, smallParticles, largeParticles, sound));
        // For the caller: one that has not hit anything.
        return new Explosion(level, source, x, y, z, radius, List.of(),
            Explosion.BlockInteraction.KEEP, smallParticles, largeParticles, sound);
    }
}
