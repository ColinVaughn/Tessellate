package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.ScoreAccess;
import net.minecraft.world.scores.Scoreboard;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.ConcurrentObject2ObjectMap;
import org.texboobcat.tessellate.region.LockedScoreAccess;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// The whole server shares it. Kills and statistics add scores in any region, and the main thread
// removes those of entities that are gone.
@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin {

    @Shadow
    @Final
    @Mutable
    private Map<String, ?> playerScores;

    @Shadow
    @Final
    @Mutable
    private Object2ObjectMap<String, PlayerTeam> teamsByPlayer;

    @Unique
    private final Object tessellate$scoreLock = new Object();

    @Inject(method = "<init>", at = @At("RETURN"))
    private void tessellate$makeConcurrent(CallbackInfo ci) {
        this.playerScores = new ConcurrentHashMap<>();
        this.teamsByPlayer = new ConcurrentObject2ObjectMap<>();
    }

    @ModifyReturnValue(method = "getOrCreatePlayerScore(Lnet/minecraft/world/scores/ScoreHolder;"
        + "Lnet/minecraft/world/scores/Objective;Z)Lnet/minecraft/world/scores/ScoreAccess;",
        at = @At("RETURN"))
    private ScoreAccess tessellate$lockScore(ScoreAccess score) {
        return new LockedScoreAccess(score, this.tessellate$scoreLock);
    }
}
