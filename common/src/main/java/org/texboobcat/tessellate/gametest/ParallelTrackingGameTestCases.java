package org.texboobcat.tessellate.gametest;

import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundMapItemDataPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetCameraPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.network.protocol.game.VecDeltaCodec;
import net.minecraft.server.level.ServerEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.Boat;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.EntityTracking;
import org.texboobcat.tessellate.region.TrackedEntityMap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/** What must stay as in vanilla while workers track entities. */
public final class ParallelTrackingGameTestCases {

    private static final int FAR = 480;

    private ParallelTrackingGameTestCases() {
    }

    @FunctionalInterface
    public interface Join {
        ServerPlayer join(ServerLevel level, String name, ChannelHandler client);
    }

    private record Sent(Packet<?> packet, Thread thread) {
    }

    /** Keeps what the server sends to a player, and which thread sends it. */
    private static final class Client extends ChannelOutboundHandlerAdapter {
        private final Queue<Sent> sent = new ConcurrentLinkedQueue<>();
        private final Map<Integer, VecDeltaCodec> known = new HashMap<>();
        private ServerPlayer self;
        private String wrong;

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            if (message instanceof Packet<?> packet) {
                this.sent.add(new Sent(packet, Thread.currentThread()));
            }
            promise.trySuccess();
        }

        @Override
        public void flush(ChannelHandlerContext context) {
            // Nothing is left to send.
        }

        private boolean mainThreadSent(ServerLevel level, Class<?> type) {
            List<Sent> all = this.sent.stream().filter(sent -> type.isInstance(sent.packet())).toList();
            return !all.isEmpty() && all.stream().allMatch(sent ->
                sent.thread() == level.getServer().getRunningThread());
        }

        // Follows entities as the game's client does.
        private void replay(ServerLevel level) {
            Sent next;
            while ((next = this.sent.poll()) != null) {
                replay(level, next.packet());
            }
        }

        private void replay(ServerLevel level, Packet<?> packet) {
            switch (packet) {
                case ClientboundBundlePacket bundle ->
                    bundle.subPackets().forEach(part -> replay(level, part));
                case ClientboundAddEntityPacket add -> add(add);
                case ClientboundRemoveEntitiesPacket remove ->
                    remove.getEntityIds().forEach((int id) -> remove(id));
                case ClientboundMoveEntityPacket move -> move(move, move.getEntity(level));
                case ClientboundTeleportEntityPacket teleport -> of(teleport.getId())
                    .setBase(new Vec3(teleport.getX(), teleport.getY(), teleport.getZ()));
                // Players are told about themselves without being added.
                case ClientboundSetEntityDataPacket data when data.id() != this.self.getId() ->
                    of(data.id());
                default -> {
                }
            }
        }

        private void add(ClientboundAddEntityPacket add) {
            VecDeltaCodec at = new VecDeltaCodec();
            at.setBase(new Vec3(add.getX(), add.getY(), add.getZ()));
            if (this.known.put(add.getId(), at) != null) {
                this.wrong = "added twice: " + add.getType();
            }
        }

        private void remove(int id) {
            if (this.known.remove(id) == null) {
                this.wrong = "removed what the client does not know";
            }
        }

        private void move(ClientboundMoveEntityPacket move, Entity entity) {
            if (entity != null && move.hasPosition()) {
                VecDeltaCodec at = of(entity.getId());
                at.setBase(at.decode(move.getXa(), move.getYa(), move.getZa()));
            }
        }

        private VecDeltaCodec of(int id) {
            VecDeltaCodec at = this.known.get(id);
            if (at == null) {
                at = new VecDeltaCodec();
                this.wrong = "changes come before the entity "
                    + this.self.level().getEntity(id) + " for " + this.self;
            }
            return at;
        }
    }

    private static List<ArmorStand> crowd(ServerLevel level, BlockPos here) {
        List<ArmorStand> crowd = new ArrayList<>();
        for (int i = 0; i < 3 * EntityTracking.SMALLEST_PART; i++) {
            ArmorStand stand = EntityType.ARMOR_STAND.create(level);
            stand.setNoGravity(true);
            stand.setPos(here.getX() + 0.5, here.getY(), here.getZ() + 0.5);
            level.addFreshEntity(stand);
            crowd.add(stand);
        }
        return crowd;
    }

    private static void leave(ServerLevel level, List<ServerPlayer> players) {
        players.forEach(level.getServer().getPlayerList()::remove);
    }

    // Everything moves and changes all the time, and players come and go.
    public static void clientsKeepUp(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        List<ArmorStand> crowd = crowd(level, here);
        List<Client> clients = new ArrayList<>();
        List<ServerPlayer> players = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Client client = new Client();
            clients.add(client);
            client.self = join.join(level, "test-client-" + i, client);
            players.add(client.self);
        }
        Random random = new Random(7);
        long looks = EntityTracking.looksByWorkers();
        long sends = EntityTracking.sendsByWorkers();
        int[] tick = new int[1];
        helper.onEachTick(() -> {
            tick[0]++;
            boolean settled = tick[0] > 160;
            for (int i = 0; i < players.size(); i++) {
                boolean away = !settled && i % 2 == 1 && tick[0] / 12 % 2 == 1;
                EntityTrackingGameTestCases.go(level, players.get(i),
                    here.offset(away ? FAR : random.nextInt(9) - 4, 0, 0));
            }
            if (!settled) {
                crowd.forEach(stand -> change(stand, random));
            }
            clients.forEach(client -> {
                client.replay(level);
                helper.assertTrue(client.wrong == null, client.wrong);
            });
        });
        helper.runAfterDelay(200, () -> {
            clients.forEach(client ->
                crowd.forEach(stand -> checkPosition(helper, client, stand)));
            helper.assertTrue(EntityTracking.looksByWorkers() > looks, "no worker looked");
            helper.assertTrue(EntityTracking.sendsByWorkers() > sends, "no worker sent");
            leave(level, players);
            for (ArmorStand stand : crowd) {
                helper.assertTrue(viewers(level, stand).isEmpty(), "seen by players who left");
                stand.discard();
            }
            helper.succeed();
        });
    }

    private static void change(ArmorStand stand, Random random) {
        stand.setPos(stand.getX() + (random.nextDouble() - 0.5) * 0.4,
            stand.getY() + (random.nextDouble() - 0.5) * 0.1,
            stand.getZ() + (random.nextDouble() - 0.5) * 0.4);
        stand.setGlowingTag(random.nextBoolean());
    }

    private static void checkPosition(GameTestHelper helper, Client client, ArmorStand stand) {
        ServerLevel level = helper.getLevel();
        VecDeltaCodec at = client.known.get(stand.getId());
        helper.assertTrue(at != null, "a client does not see all entities");
        // Vanilla sends no moves from chunks that do not tick yet.
        Vec3 sent = level.isPositionEntityTicking(stand.blockPosition())
            ? stand.trackingPosition()
            : tracked(level, stand).tessellate$serverEntity().getPositionBase();
        double off = at.delta(sent).length();
        helper.assertTrue(off < 0.01, "a client sees an entity " + off + " blocks off");
    }

    private static TrackedEntityMap.Tracked tracked(ServerLevel level, Entity entity) {
        return (TrackedEntityMap.Tracked) EntityTrackingGameTestCases.tracked(level)
            .get(entity.getId());
    }

    private static Set<?> viewers(ServerLevel level, Entity entity) {
        return tracked(level, entity).tessellate$seenBy();
    }

    // Two frames share the data of a map, and a player who gets off a boat is teleported.
    public static void theMainThreadSendsWhatIsShared(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        List<ArmorStand> crowd = crowd(level, here);
        Client client = new Client();
        ServerPlayer player = join.join(level, "test-shared-player", client);
        ItemStack map = MapItem.create(level, here.getX(), here.getZ(), (byte) 0, true, false);
        List<ItemFrame> frames = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            BlockPos wall = here.offset(i, 0, 2);
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            ItemFrame frame = new ItemFrame(level, wall.north(), Direction.NORTH);
            frame.setItem(map.copy());
            level.addFreshEntity(frame);
            frames.add(frame);
        }
        Boat boat = EntityType.BOAT.create(level);
        boat.setNoGravity(true);
        boat.setPos(here.getX() + 0.5, here.getY() + 1.0, here.getZ() + 0.5);
        level.addFreshEntity(boat);
        helper.onEachTick(() -> {
            EntityTrackingGameTestCases.go(level, player, here);
            crowd.forEach(stand -> stand.setGlowingTag(!stand.hasGlowingTag()));
        });
        helper.startSequence()
            .thenIdle(20)
            .thenExecute(() -> player.startRiding(boat, true))
            .thenIdle(10)
            .thenExecute(() -> {
                client.sent.removeIf(sent -> sent.packet() instanceof ClientboundPlayerPositionPacket);
                player.removeVehicle();
            })
            .thenIdle(10)
            .thenExecute(() -> {
                helper.assertTrue(client.mainThreadSent(level, ClientboundPlayerPositionPacket.class),
                    "a worker teleported a player who got off, or nothing did");
                helper.assertTrue(client.mainThreadSent(level, ClientboundMapItemDataPacket.class),
                    "a worker sent a framed map, or nothing did");
                leave(level, List.of(player));
                crowd.forEach(Entity::discard);
                frames.forEach(Entity::discard);
                boat.discard();
            })
            .thenSucceed();
    }

    // The client ignores the camera if it does not know the entity yet.
    public static void aCameraEntityIsKnownFirst(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        // Test players see entities up to 32 blocks away, but get chunks from farther away.
        ItemEntity item = new ItemEntity(level, here.getX() + 0.5, here.getY(), here.getZ() + 0.5,
            new ItemStack(Items.STONE), 0.0, 0.0, 0.0);
        item.setNoGravity(true);
        item.setNeverPickUp();
        level.addFreshEntity(item);
        Client client = new Client();
        ServerPlayer player = join.join(level, "test-camera-player", client);
        client.self = player;
        BlockPos aside = here.offset(40, 0, 0);
        helper.onEachTick(() -> {
            if (player.getCamera() == player) {
                EntityTrackingGameTestCases.go(level, player, aside);
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(player.getChunkTrackingView()
                    .contains(item.chunkPosition().x, item.chunkPosition().z)
                && !player.connection.chunkSender.isPending(item.chunkPosition().toLong())
                && !EntityTrackingGameTestCases.sees(level, player, item), "chunk not sent yet"))
            .thenExecute(() -> {
                client.replay(level);
                player.setCamera(item);
                boolean known = false;
                for (Sent sent : client.sent) {
                    known |= sent.packet() instanceof ClientboundBundlePacket;
                    helper.assertTrue(known || !(sent.packet() instanceof ClientboundSetCameraPacket),
                        "the camera comes before its entity");
                }
                helper.assertTrue(known, "the camera entity was not sent");
                player.setCamera(player);
                leave(level, List.of(player));
                item.discard();
            })
            .thenSucceed();
    }

    // A move is looked at in the next tick, and the player may be somewhere else by then.
    public static void nothingFollowsAPlayerToAnotherLevel(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        ServerLevel other = level.getServer().getLevel(Level.END);
        helper.assertTrue(other != null, "no other level");
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        List<ArmorStand> crowd = crowd(level, here);
        ServerPlayer player = join.join(level, "test-level-player", new Client());
        helper.onEachTick(() -> {
            if (player.level() == level) {
                EntityTrackingGameTestCases.go(level, player, here);
            }
        });
        helper.startSequence()
            .thenWaitUntil(() -> helper.assertTrue(
                EntityTrackingGameTestCases.sees(level, player, crowd.get(0)), "not seen yet"))
            .thenExecute(() -> {
                level.getChunkSource().move(player);
                player.teleportTo(other, here.getX(), here.getY(), here.getZ(), 0.0F, 0.0F);
            })
            .thenIdle(5)
            .thenExecute(() -> {
                helper.assertTrue(player.level() == other, "did not change levels");
                for (ArmorStand stand : crowd) {
                    helper.assertTrue(viewers(level, stand).isEmpty(), "seen from another level");
                    stand.discard();
                }
                leave(level, List.of(player));
            })
            .thenSucceed();
    }

    // Vanilla logs what fails while it handles a player's move. It must not end the server.
    public static void aBrokenEntityHidesNothingElse(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        boolean[] failed = new boolean[1];
        ArmorStand broken = new ArmorStand(level, here.getX() + 0.5, here.getY(), here.getZ() + 0.5) {
            @Override
            public Packet<ClientGamePacketListener> getAddEntityPacket(ServerEntity sender) {
                failed[0] = true;
                throw new IllegalStateException("cannot be sent, as this test wants");
            }
        };
        broken.setNoGravity(true);
        ServerPlayer player = join.join(level, "test-broken-player", new Client());
        EntityTrackingGameTestCases.go(level, player, here.offset(FAR, 0, 0));
        level.addFreshEntity(broken);
        List<ArmorStand> crowd = crowd(level, here);
        helper.succeedWhen(() -> {
            EntityTrackingGameTestCases.go(level, player, here);
            helper.assertTrue(failed[0], "the entity was not sent");
            crowd.forEach(stand -> helper.assertTrue(
                EntityTrackingGameTestCases.sees(level, player, stand), "not seen"));
            leave(level, List.of(player));
            crowd.forEach(Entity::discard);
            broken.discard();
        });
    }

    public static void itCanBeTurnedOff(GameTestHelper helper, Join join) {
        ServerLevel level = helper.getLevel();
        BlockPos here = helper.absolutePos(BlockPos.ZERO).above(2);
        List<ArmorStand> crowd = crowd(level, here);
        ServerPlayer player = join.join(level, "test-off-player", new Client());
        Config.parallelEntityTracking = false;
        long before = EntityTracking.sendsByWorkers() + EntityTracking.looksByWorkers();
        helper.onEachTick(() -> {
            EntityTrackingGameTestCases.go(level, player, here);
            crowd.forEach(stand -> stand.setGlowingTag(!stand.hasGlowingTag()));
        });
        helper.runAfterDelay(20, () -> {
            Config.parallelEntityTracking = true;
            boolean seen = EntityTrackingGameTestCases.sees(level, player, crowd.get(0));
            leave(level, List.of(player));
            crowd.forEach(Entity::discard);
            helper.assertTrue(seen, "the player sees nothing");
            helper.assertTrue(EntityTracking.sendsByWorkers() + EntityTracking.looksByWorkers()
                == before, "workers still track entities");
            helper.succeed();
        });
    }
}
