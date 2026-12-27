package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

// The constructor can wait for the main thread, so it must not run while the map is locked.
@Mixin(FakePlayerFactory.class)
public abstract class FakePlayerFactoryMixin {

    @Shadow
    @Final
    @Mutable
    private static Map<Object, FakePlayer> fakePlayers;

    @Inject(method = "<clinit>", at = @At("TAIL"))
    private static void tessellate$concurrentPlayers(CallbackInfo ci) {
        fakePlayers = new ConcurrentHashMap<>();
    }

    @WrapOperation(method = "get", at = @At(value = "INVOKE",
        target = "Ljava/util/Map;computeIfAbsent(Ljava/lang/Object;Ljava/util/function/Function;)"
            + "Ljava/lang/Object;"))
    private static Object tessellate$makeOutsideOfTheMap(Map<Object, Object> players, Object key,
                                                         Function<Object, Object> maker,
                                                         Operation<Object> original) {
        Object player = players.get(key);
        if (player != null) {
            return player;
        }
        Object made = maker.apply(key);
        Object first = players.putIfAbsent(key, made);
        return first != null ? first : made;
    }
}
