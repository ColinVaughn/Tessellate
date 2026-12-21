package org.texboobcat.tessellate.compat.voicechat;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.texboobcat.tessellate.region.EntityLeases;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Moves calls Simple Voice Chat makes on its voice thread to the server thread. Each goes through
 * {@link MinecraftServer#execute}, so they run in the order the voice thread made them.
 */
public final class VoiceChatHops {

    private VoiceChatHops() {
    }

    /**
     * Runs a call about {@code player} on the server thread, with the player leased. It gets the
     * player as online by then: a respawn replaces the ServerPlayer. Dropped if the player has
     * left: logout has already disconnected them from voice chat, and a late reconnect or
     * connected event would leave a stale secret or a connected state for a player who is gone.
     */
    public static void forPlayer(ServerPlayer player, Consumer<ServerPlayer> call) {
        MinecraftServer server = player.server;
        UUID id = player.getUUID();
        server.execute(() -> {
            ServerPlayer current = server.getPlayerList().getPlayer(id);
            if (current == null || current.hasDisconnected()) {
                return;
            }
            // A stopped server runs the task on the voice thread, where a lease is refused.
            if (server.isSameThread()) {
                EntityLeases.lease(current.serverLevel(), current);
            }
            call.accept(current);
        });
    }

    /**
     * Runs a call that names a player only by id, such as a disconnect, on the server thread. It
     * always runs, as it would have on the voice thread; a voice timeout usually leaves the player
     * online, and then they are leased first, since a listener may act on them.
     */
    public static void byId(MinecraftServer server, UUID id, Runnable call) {
        server.execute(() -> {
            ServerPlayer online = server.getPlayerList().getPlayer(id);
            if (online != null && !online.hasDisconnected() && server.isSameThread()) {
                EntityLeases.lease(online.serverLevel(), online);
            }
            call.run();
        });
    }
}
