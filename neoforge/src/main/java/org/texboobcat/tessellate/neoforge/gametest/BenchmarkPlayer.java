package org.texboobcat.tessellate.neoforge.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;

// A simulated player with a real server connection. Its client drops every packet and answers only
// keep-alives and chunk batches.
final class BenchmarkPlayer {

    private static final double WALK = 0.216;
    private static final double FLY = 0.55;
    private static final double EDGE = 3.0;
    private static final int RADIUS = 21;

    private final ServerPlayer player;
    private final Client client;
    private double way;

    private BenchmarkPlayer(ServerPlayer player, Client client) {
        this.player = player;
        this.client = client;
    }

    private static final class Client extends ChannelOutboundHandlerAdapter {
        private final AtomicLong packets = new AtomicLong();
        private final Queue<Packet<?>> toAnswer = new ConcurrentLinkedQueue<>();

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            this.packets.incrementAndGet();
            if (message instanceof ClientboundKeepAlivePacket
                || message instanceof ClientboundChunkBatchFinishedPacket) {
                this.toAnswer.add((Packet<?>) message);
            }
            promise.trySuccess();
        }

        @Override
        public void flush(ChannelHandlerContext context) {
            // Nothing is left to send.
        }
    }

    static BenchmarkPlayer join(ServerLevel level, GameProfile profile, BlockPos pos) {
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile,
            ClientInformation.createDefault());
        player.moveTo(pos, 0.0F, 0.0F);
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        Client client = new Client();
        new EmbeddedChannel(client, connection);
        NetworkRegistry.configureMockConnection(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player,
            CommonListenerCookie.createInitial(profile, false));
        player.setGameMode(GameType.CREATIVE);
        player.getAbilities().flying = true;
        level.getServer().getConnection().getConnections().add(connection);
        return new BenchmarkPlayer(player, client);
    }

    long packets() {
        return this.client.packets.get();
    }

    void walkAround(BlockPos center, long now) {
        answer(now);
        this.way += WALK;
        double angle = this.way / RADIUS;
        moveTo(center.getX() + Math.cos(angle) * RADIUS, center.getY(),
            center.getZ() + Math.sin(angle) * RADIUS);
    }

    void fly(long now) {
        answer(now);
        double x = this.player.getX() + FLY;
        ServerLevel level = this.player.serverLevel();
        // Stop short of missing terrain. Next to it, the player's collision check makes vanilla
        // block the whole server until the chunk is generated, which this benchmark does not
        // measure.
        if (missing(level, x + EDGE, this.player.getZ() - EDGE)
            || missing(level, x + EDGE, this.player.getZ() + EDGE)) {
            return;
        }
        moveTo(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) x,
            this.player.getBlockZ()) + 12.0, this.player.getZ());
    }

    private static boolean missing(ServerLevel level, double x, double z) {
        return level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(x),
            SectionPos.blockToSectionCoord(z)) == null;
    }

    private void moveTo(double x, double y, double z) {
        this.player.absMoveTo(x, y, z, this.player.getYRot() + 2.0F, 0.0F);
        this.player.serverLevel().getChunkSource().move(this.player);
    }

    private void answer(long now) {
        Packet<?> packet;
        while ((packet = this.client.toAnswer.poll()) != null) {
            if (packet instanceof ClientboundKeepAlivePacket alive) {
                this.player.connection.handleKeepAlive(new ServerboundKeepAlivePacket(alive.getId()));
            } else {
                this.player.connection.handleChunkBatchReceived(
                    new ServerboundChunkBatchReceivedPacket(20.0F));
            }
        }
    }
}
