package org.texboobcat.tessellate.compat.mixin.aeronautics;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.ConcurrentObjectSet;
import org.texboobcat.tessellate.compat.ControllerPlaced;
import org.texboobcat.tessellate.compat.patch.CompatMixin;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Consumer;

// Create Aeronautics: every block change searches a level's balloons from its region, while burners
// and the main thread add and remove them. The main thread also owns the balloons' regions while it
// ticks, rebuilds and merges them.
@CompatMixin(mod = "aeronautics", versions = "[1.0.2,1.3.3]")
@Pseudo
@Mixin(targets = "dev.eriksonn.aeronautics.content.blocks.hot_air.balloon.map.BalloonMap",
    remap = false)
public abstract class BalloonMapMixin {

    @Shadow
    @Final
    private Level level;

    @Shadow
    @Final
    @Mutable
    private ObjectSet<Object> balloons;

    @Shadow
    @Final
    @Mutable
    private ObjectSet<Object> unloadedBalloons;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void tessellate$shareBalloons(CallbackInfo ci) {
        this.balloons = new ConcurrentObjectSet<>(this.balloons);
        this.unloadedBalloons = new ConcurrentObjectSet<>(this.unloadedBalloons);
    }

    // Runs at the end of the server tick, when regions without players can still be running.
    @Inject(method = "tick()V", at = @At("HEAD"), require = 0)
    private void tessellate$haveTheBalloons(CallbackInfo ci) {
        if (!(this.level instanceof ServerLevel server) || !server.getServer().isSameThread()) {
            return;
        }
        this.balloons.forEach(balloon -> tessellate$have(server, balloon));
    }

    // The balloons ticked so far this tick; only these may be removed or merged.
    @Unique
    @Nullable
    private ConcurrentObjectSet<Object> tessellate$ticked;

    // A balloon added by a region during the tick has no volume yet, so the mod would remove it as
    // empty and lose its gas. It waits for the next tick.
    @WrapOperation(method = "tick()V", require = 0, at = @At(value = "INVOKE",
        target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;forEach(Ljava/util/function/Consumer;)V"))
    private void tessellate$haveNewOnes(ObjectSet<Object> all, Consumer<Object> tick,
                                        Operation<Void> original) {
        if (this.level instanceof ServerLevel server && server.getServer().isSameThread()) {
            ConcurrentObjectSet<Object> ticked = new ConcurrentObjectSet<>(List.of());
            Consumer<Object> tickOwned = balloon -> {
                tessellate$have(server, balloon);
                tick.accept(balloon);
                ticked.add(balloon);
            };
            original.call(all, tickOwned);
            this.tessellate$ticked = ticked;
        } else {
            original.call(all, tick);
        }
    }

    @WrapOperation(method = {"removeBalloons", "mergeBalloons"}, require = 0, at = @At(
        value = "INVOKE", target = "Lit/unimi/dsi/fastutil/objects/ObjectSet;"
            + "iterator()Lit/unimi/dsi/fastutil/objects/ObjectIterator;"))
    private ObjectIterator<Object> tessellate$onlyTicked(ObjectSet<Object> all,
            Operation<ObjectIterator<Object>> original) {
        ConcurrentObjectSet<Object> ticked = this.tessellate$ticked;
        return ticked == null ? original.call(all) : ticked.partOf(all);
    }

    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void tessellate$forgetTicked(CallbackInfo ci) {
        this.tessellate$ticked = null;
    }

    @Unique
    private static void tessellate$have(ServerLevel server, Object balloon) {
        BlockPos pos = ((ControllerPlaced) balloon).tessellate$controllerPos();
        if (pos != null) {
            TessellateApi.leaseRegion(server, pos, 0);
        }
    }
}
