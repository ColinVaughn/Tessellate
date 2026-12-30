package org.texboobcat.tessellate.gametest;

import com.mojang.authlib.GameProfile;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityPersistentStorage;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.entity.LevelCallback;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

// State that only the main thread changes, read while regions run.
public final class SharedReadGameTestCases {

    private static final int READERS = 4;
    private static final long NANOS = 1_500_000_000L;

    private SharedReadGameTestCases() {
    }

    public static void loadedEntitiesStayLoaded(GameTestHelper helper) {
        PersistentEntitySectionManager<Entity> manager = new PersistentEntitySectionManager<>(
            Entity.class, new NoCallbacks(), new EmptyStorage());
        ChunkPos kept = new ChunkPos(500, 500);
        manager.updateChunkStatus(kept, Visibility.TICKING);
        manager.tick();
        readWhile(helper, "the entities of a loaded chunk",
            () -> manager.areEntitiesLoaded(kept.toLong()), () -> {
                for (int i = 1; i <= 100; i++) {
                    manager.updateChunkStatus(new ChunkPos(i, 0), Visibility.TICKING);
                }
                manager.tick();
                for (int i = 1; i <= 100; i++) {
                    manager.updateChunkStatus(new ChunkPos(i, 0), Visibility.HIDDEN);
                }
                manager.tick();
            });
    }

    public static void tickingEntitiesStayListed(GameTestHelper helper) {
        EntityTickList list = new EntityTickList();
        List<Entity> others = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            others.add(new ItemEntity(EntityType.ITEM, helper.getLevel()));
        }
        Entity kept = new ItemEntity(EntityType.ITEM, helper.getLevel());
        list.add(kept);
        readWhile(helper, "an entity that ticks", () -> list.contains(kept), () -> {
            others.forEach(list::add);
            others.forEach(list::remove);
        });
        if (list.contains(others.getFirst())) {
            helper.fail("a removed entity is still listed");
        }
    }

    public static void trackingPlayersStayListed(GameTestHelper helper) {
        PlayerMap map = new PlayerMap();
        List<ServerPlayer> others = players(helper.getLevel(), 30);
        ServerPlayer kept = others.removeFirst();
        map.addPlayer(kept, false);
        readWhile(helper, "a player", () -> {
            boolean found = false;
            for (ServerPlayer player : map.getAllPlayers()) {
                found |= player == kept;
            }
            return found;
        }, () -> {
            others.forEach(player -> map.addPlayer(player, false));
            others.forEach(map::removePlayer);
        });
        if (map.getAllPlayers().size() != 1) {
            helper.fail("removed players are still listed");
        }
    }

    public static void pendingChunksStayPending(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        PlayerChunkSender sender = new PlayerChunkSender(false);
        List<LevelChunk> others = new ArrayList<>();
        for (int i = 1; i <= 100; i++) {
            others.add(new LevelChunk(level, new ChunkPos(i, 0)));
        }
        ChunkPos kept = new ChunkPos(500, 500);
        sender.markChunkPendingToSend(new LevelChunk(level, kept));
        ServerPlayer player = players(level, 1).getFirst();
        readWhile(helper, "a chunk that waits to be sent", () -> sender.isPending(kept.toLong()),
            () -> {
                others.forEach(sender::markChunkPendingToSend);
                others.forEach(chunk -> sender.dropChunk(player, chunk.getPos()));
            });
    }

    private static List<ServerPlayer> players(ServerLevel level, int count) {
        List<ServerPlayer> players = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            players.add(new ServerPlayer(level.getServer(), level,
                new GameProfile(UUID.randomUUID(), "reader" + i),
                ClientInformation.createDefault()));
        }
        return players;
    }

    private static void readWhile(GameTestHelper helper, String what, BooleanSupplier isThere,
                                  Runnable changes) {
        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<String> failure = new AtomicReference<>();
        List<Thread> readers = new ArrayList<>();
        for (int i = 0; i < READERS; i++) {
            readers.add(Thread.ofPlatform().daemon().start(
                () -> read(what, isThere, done, failure)));
        }
        try {
            long end = System.nanoTime() + NANOS;
            while (System.nanoTime() < end && failure.get() == null) {
                changes.run();
            }
        } finally {
            done.set(true);
        }
        for (Thread reader : readers) {
            try {
                reader.join(5_000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (reader.isAlive()) {
                failure.compareAndSet(null, "reading " + what + " does not end");
            }
        }
        if (failure.get() != null) {
            helper.fail(failure.get());
        }
        helper.succeed();
    }

    private static void read(String what, BooleanSupplier isThere, AtomicBoolean done,
                             AtomicReference<String> failure) {
        try {
            while (!done.get()) {
                if (!isThere.getAsBoolean()) {
                    failure.compareAndSet(null, what + " was missing");
                }
            }
        } catch (Throwable thrown) {
            failure.compareAndSet(null, "reading " + what + " threw " + thrown);
        }
    }

    private static final class EmptyStorage implements EntityPersistentStorage<Entity> {
        @Override
        public CompletableFuture<ChunkEntities<Entity>> loadEntities(ChunkPos pos) {
            return CompletableFuture.completedFuture(new ChunkEntities<>(pos, List.of()));
        }

        @Override
        public void storeEntities(ChunkEntities<Entity> entities) {
        }

        @Override
        public void flush(boolean synchronize) {
        }
    }

    private static final class NoCallbacks implements LevelCallback<Entity> {
        @Override
        public void onCreated(Entity entity) {
        }

        @Override
        public void onDestroyed(Entity entity) {
        }

        @Override
        public void onTickingStart(Entity entity) {
        }

        @Override
        public void onTickingEnd(Entity entity) {
        }

        @Override
        public void onTrackingStart(Entity entity) {
        }

        @Override
        public void onTrackingEnd(Entity entity) {
        }

        @Override
        public void onSectionChange(Entity entity) {
        }
    }
}
