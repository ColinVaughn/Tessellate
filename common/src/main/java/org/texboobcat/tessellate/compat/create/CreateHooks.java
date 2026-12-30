package org.texboobcat.tessellate.compat.create;

import com.google.common.collect.MapMaker;
import com.google.common.collect.Multimap;
import dev.architectury.utils.GameInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.region.EntityLeases;
import org.texboobcat.tessellate.region.RegionWorkers;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * What {@link CreatePatches} makes Create call. Off region workers and off the server's main
 * thread, as on a client, each leaves Create to do what it did.
 */
public final class CreateHooks {

    // How far a packager reaches: its inventory, signs, links and gauges.
    private static final int PACKAGER_REACH = 2;

    private static final ThreadLocal<DamageSource> DAMAGE_SOURCE = new ThreadLocal<>();
    // What a removed rail was connected to, while the main thread takes it off its network.
    private static final ThreadLocal<Collection<?>> CONNECTED = new ThreadLocal<>();
    // Packagers whose region is yet to count their items, and rails yet to be looked up.
    // A world that closes drops the work, so neither set may keep its blocks.
    private static final Set<Object> COUNTING = weakSet();
    private static final Set<Object> FINDING = weakSet();
    // The block that the thread is adding to a network, whose method is to run as it is.
    private static final ThreadLocal<Object> JOINING = new ThreadLocal<>();
    // Kinetic blocks whose region is yet to tell them the totals of their network.
    private static final Set<Object> TELLING = weakSet();
    private static final TagKey<Block> TRACKS =
        TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath("create", "tracks"));

    private CreateHooks() {
    }

    @SuppressWarnings("deprecation")
    public static RandomSource threadSafeRandom() {
        return RandomSource.createThreadSafe();
    }

    @Nullable
    public static DamageSource damageSource() {
        return DAMAGE_SOURCE.get();
    }

    public static void damageSource(@Nullable DamageSource source) {
        DAMAGE_SOURCE.set(source);
    }

    /**
     * What a queue of promises runs after a change, under its lock. It can mark a block entity
     * changed, for which the main thread waits for its region, so there it runs later.
     */
    public static void runChange(Runnable change) {
        MinecraftServer server = RegionWorkers.isWorkerThread() ? null : GameInstance.getServer();
        if (server != null && server.isSameThread()) {
            TessellateApi.executeOnMainThread(change);
        } else {
            change.run();
        }
    }

    public static boolean sendRequests(Object requests) {
        Collection<?> packagers = ((Multimap<?, ?>) requests).keySet();
        if (!RegionWorkers.isWorkerThread()) {
            for (Object packager : packagers) {
                leaseOnMainThread((BlockEntity) packager, PACKAGER_REACH);
            }
            return false;
        }
        for (Object packager : packagers) {
            if (!owns((BlockEntity) packager)) {
                Class<?> manager = classOf(CreatePatches.LOGISTICS_REQUESTS);
                TessellateApi.executeOnMainThread(() -> {
                    packagers.removeIf(each -> ((BlockEntity) each).isRemoved());
                    call(manager, null, "performPackageRequests", requests);
                });
                return true;
            }
        }
        return false;
    }

    /** Answers {@code PackagerBlockEntity.getAvailableItems} for a packager of another region. */
    @Nullable
    public static Object[] knownItems(Object object) {
        BlockEntity packager = (BlockEntity) object;
        if (!RegionWorkers.isWorkerThread()) {
            leaseOnMainThread(packager, PACKAGER_REACH);
            return null;
        }
        // Not whether the region owns all it reaches: at the edge of a region it never would.
        if (!(packager.getLevel() instanceof ServerLevel level)
            || TessellateApi.ownsCurrentRegion(level, packager.getBlockPos())) {
            return null;
        }
        if (COUNTING.add(packager)) {
            TessellateApi.executeOnRegion(level, packager.getBlockPos(), () -> {
                COUNTING.remove(packager);
                if (!packager.isRemoved()) {
                    callExactly(packager, classOf(CreatePatches.PACKAGER), "getAvailableItems",
                        classOf(CreatePatches.INVENTORY_SUMMARY));
                }
            });
        }
        Object known = read(classOf(CreatePatches.PACKAGER), packager, "availableItems");
        return new Object[] {known != null ? known
            : read(classOf(CreatePatches.INVENTORY_SUMMARY), null, "EMPTY")};
    }

    /**
     * What the rail that {@code TrackPropagator.onRailRemoved} removes was connected to. On a
     * worker that is nothing, and the main thread makes the call again with this result.
     */
    public static Collection<?> connectedRails(Collection<?> connected, LevelAccessor level,
                                               BlockPos pos, BlockState state) {
        Collection<?> before = CONNECTED.get();
        if (before != null) {
            CONNECTED.remove();
            return before;
        }
        if (!RegionWorkers.isWorkerThread()) {
            return connected;
        }
        Class<?> propagator = classOf(CreatePatches.TRACK_PROPAGATOR);
        BlockPos at = pos.immutable();
        TessellateApi.executeOnMainThread(() -> {
            CONNECTED.set(connected);
            try {
                call(propagator, null, "onRailRemoved", level, at, state);
            } finally {
                CONNECTED.remove();
            }
        });
        return List.of();
    }

    /**
     * The rail at the other end of a portal, or air where a worker cannot load it or the blocks
     * next to it, which Create looks at as well.
     */
    public static BlockState portalRail(ServerLevel level, BlockPos pos) {
        if (RegionWorkers.isWorkerThread()) {
            for (int x = pos.getX() - 1 >> 4; x <= pos.getX() + 1 >> 4; x++) {
                for (int z = pos.getZ() - 1 >> 4; z <= pos.getZ() + 1 >> 4; z++) {
                    if (!level.getChunkSource().hasChunk(x, z)) {
                        return Blocks.AIR.defaultBlockState();
                    }
                }
            }
        }
        return level.getBlockState(pos);
    }

    /**
     * The rail at the other end of a portal whose near end is being removed. A worker finds air,
     * and the main thread, which can load the chunk, breaks the rail instead.
     */
    public static BlockState leftPortalRail(ServerLevel level, BlockPos pos) {
        if (!RegionWorkers.isWorkerThread()) {
            return level.getBlockState(pos);
        }
        BlockPos at = pos.immutable();
        TessellateApi.executeOnMainThread(level, at, () -> {
            if (level.getBlockState(at).is(TRACKS)) {
                level.destroyBlock(at, false);
            }
        });
        return Blocks.AIR.defaultBlockState();
    }

    /** Answers {@code TrackPropagator.onRailAdded}, whose result nobody uses on a worker. */
    @Nullable
    public static Object[] addRail(LevelAccessor level, BlockPos pos, BlockState state) {
        if (!RegionWorkers.isWorkerThread()) {
            return null;
        }
        Class<?> propagator = classOf(CreatePatches.TRACK_PROPAGATOR);
        BlockPos at = pos.immutable();
        TessellateApi.executeOnMainThread(() ->
            call(propagator, null, "onRailAdded", level, at, level.getBlockState(at)));
        return new Object[] {null};
    }

    public static boolean connectToPortal(Object block, ServerLevel level, BlockPos pos,
                                          BlockState state) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        BlockPos at = pos.immutable();
        TessellateApi.executeOnMainThread(level, at, () -> {
            if (level.getBlockState(at) == state) {
                call(classOf(CreatePatches.TRACK_BLOCK), block, "connectToPortal", level, at,
                    state);
            }
        });
        return true;
    }

    /**
     * Stands in for {@code determineGraphLocation} where a station, signal or observer makes the
     * point for itself on its rail. On a worker it finds no rail, and the main thread ticks the
     * behaviour once instead, which makes the point.
     */
    @Nullable
    public static Object findRail(Object targeting) {
        if (!RegionWorkers.isWorkerThread()) {
            return call(classOf(CreatePatches.TRACK_TARGETING), targeting,
                "determineGraphLocation");
        }
        if (FINDING.add(targeting)) {
            BlockEntity owner = (BlockEntity) read(
                classOf(CreatePatches.TRACK_TARGETING), targeting, "blockEntity");
            TessellateApi.executeOnMainThread((ServerLevel) owner.getLevel(), owner.getBlockPos(),
                () -> {
                    FINDING.remove(targeting);
                    if (!owner.isRemoved()) {
                        call(classOf(CreatePatches.TRACK_TARGETING), targeting, "tick");
                    }
                });
        }
        return null;
    }

    public static boolean removeEdgePoint(Object targeting) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        TessellateApi.executeOnMainThread(() ->
            call(classOf(CreatePatches.TRACK_TARGETING), targeting, "destroy"));
        return true;
    }

    public static boolean applyAutoSchedule(Object object) {
        BlockEntity station = (BlockEntity) object;
        if (!RegionWorkers.isWorkerThread()
            || !(station.getLevel() instanceof ServerLevel level)) {
            return false;
        }
        TessellateApi.executeOnMainThread(level, station.getBlockPos(), () -> {
            if (!station.isRemoved()) {
                callExactly(station, classOf(CreatePatches.STATION), "applyAutoSchedule",
                    void.class);
            }
        });
        return true;
    }

    public static boolean leaseCarriages(Object train, Level level) {
        if (level instanceof ServerLevel && !RegionWorkers.isWorkerThread()) {
            Consumer<Entity> lease = CreateHooks::leaseOnMainThread;
            for (Object carriage : (List<?>) read(train.getClass(), train, "carriages")) {
                call(carriage.getClass(), carriage, "forEachPresentEntity", lease);
            }
        }
        return false;
    }

    public static boolean leaseCarts(Level level, Object carts) {
        if (level instanceof ServerLevel && !RegionWorkers.isWorkerThread()) {
            for (String side : List.of("getFirst", "getSecond")) {
                Object controller = call(carts.getClass(), carts, side);
                if (call(controller.getClass(), controller, "cart") instanceof Entity cart) {
                    leaseOnMainThread(cart);
                }
            }
        }
        return false;
    }

    public static boolean leaseContraption(Object contraption) {
        if (!RegionWorkers.isWorkerThread()) {
            leaseOnMainThread((Entity) contraption);
        }
        return false;
    }

    /** Has the fake player that all regions share cure a zombie villager with a golden apple. */
    public static InteractionResult cure(ZombieVillager villager, Player player,
                                         InteractionHand hand) {
        if (!RegionWorkers.isWorkerThread()) {
            leaseOnMainThread(villager);
        }
        synchronized (player) {
            // Another region can have used up the one that Create put there.
            player.setItemInHand(hand, new ItemStack(Items.GOLDEN_APPLE));
            return villager.mobInteract(player, hand);
        }
    }

    /** The first value wins when two regions fill a key at once. */
    public static Object cachedFirst(@Nullable Object first, Object value) {
        return first != null ? first : value;
    }

    // A kinetic network can have blocks in several regions, when only the ends of a long shaft
    // are loaded. Its totals change under its lock. Its blocks are told outside the lock, each by
    // the region that owns it.

    /** Stands in for a lookup that could wait for a region. The patch drops the result. */
    @Nullable
    public static BlockEntity noBlockEntity(Level level, BlockPos pos) {
        return null;
    }

    /** As {@link #noBlockEntity(Level, BlockPos)}, for a lookup that a mod redirected. */
    @Nullable
    public static BlockEntity noBlockEntity(Object network, Level level, BlockPos pos) {
        return null;
    }

    /** A kinetic block that is still in its level, or null. */
    @Nullable
    public static Object present(Object kineticBlock) {
        BlockEntity blockEntity = (BlockEntity) kineticBlock;
        MethodHandle parent = PARENT.get(blockEntity.getClass()).orElse(null);
        if (parent != null) {
            try {
                blockEntity = (BlockEntity) parent.invokeExact(blockEntity);
            } catch (Throwable e) {
                throw new IllegalStateException(e);
            }
        }
        return blockEntity.isRemoved() ? null : kineticBlock;
    }

    // Some Create Aeronautics blocks contain a second kinetic block, and only its parent knows when
    // it is removed.
    private static final ClassValue<Optional<MethodHandle>> PARENT = new ClassValue<>() {
        @Override
        protected Optional<MethodHandle> computeValue(Class<?> type) {
            try {
                Method parent = type.getMethod("getParentBlockEntity");
                parent.setAccessible(true);
                return Optional.of(MethodHandles.lookup().unreflect(parent)
                    .asType(MethodType.methodType(BlockEntity.class, BlockEntity.class)));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                // An addon's public methods can name classes of a mod that is not installed.
                return Optional.empty();
            }
        }
    };

    /** What a block adds to its network, which is nothing once another region took it out. */
    public static Object orZero(Map<?, ?> amounts, Object kineticBlock) {
        Object amount = amounts.get(kineticBlock);
        return amount != null ? amount : 0.0F;
    }

    /** Always true: {@link #networkFor} makes a missing one. */
    public static boolean hasNetwork(Map<?, ?> networks, Object id) {
        return true;
    }

    public static Object networkFor(Map<Object, Object> networks, Object id) {
        Object network = networks.get(id);
        if (network != null) {
            return network;
        }
        Object made = construct(classOf(CreatePatches.KINETIC_NETWORK));
        write(made.getClass(), made, "id", id);
        Object first = networks.putIfAbsent(id, made);
        return first != null ? first : made;
    }

    /**
     * What {@code KineticNetwork.remove} takes out of a map: a block, or the network once it has
     * no blocks. Such a network stays if a block of another region has just joined it.
     */
    @Nullable
    public static Object removeUnlessJoined(Map<?, ?> map, Object key) {
        if (key instanceof BlockEntity) {
            return map.remove(key);
        }
        Object network = map.get(key);
        if (network != null) {
            synchronized (network) {
                if (members(network).isEmpty()) {
                    map.remove(key, network);
                }
            }
        }
        return network;
    }

    public static boolean join(Object network, Object kineticBlock) {
        if (JOINING.get() == kineticBlock) {
            JOINING.remove();
            return false;
        }
        for (Object joined = network; joined != null; joined = whereToJoin(joined, kineticBlock)) {
            if (joined != network) {
                write(joined.getClass(), joined, "initialized", true);
            }
            joinNow(joined, "add", kineticBlock);
        }
        return true;
    }

    public static boolean joinSilently(Object network, Object kineticBlock, float capacity,
                                       float stress) {
        if (JOINING.get() == kineticBlock) {
            JOINING.remove();
            return false;
        }
        Object joined = network;
        while (true) {
            if (joined != network) {
                Class<?> type = kineticBlockEntity();
                initNetwork(joined, (float) read(type, kineticBlock, "capacity"),
                    (float) read(type, kineticBlock, "stress"),
                    (int) read(type, kineticBlock, "networkSize"));
            }
            Object current;
            // Before the block joins, which takes its share off the unloaded part of the totals.
            synchronized (joined) {
                current = currentNetwork(joined, kineticBlock);
                if (current == joined) {
                    joinNow(joined, "addSilently", kineticBlock, capacity, stress);
                    return true;
                }
            }
            joined = current;
        }
    }

    private static void joinNow(Object network, String method, Object... arguments) {
        JOINING.set(arguments[0]);
        try {
            call(network.getClass(), network, method, arguments);
        } finally {
            JOINING.remove();
        }
    }

    /** After a block joined a network: null, or the network it must join instead. */
    @Nullable
    private static Object whereToJoin(Object network, Object kineticBlock) {
        synchronized (network) {
            if (!members(network).containsKey(kineticBlock)) {
                return null;
            }
            Object current = currentNetwork(network, kineticBlock);
            if (current == network) {
                return null;
            }
            ((Map<?, ?>) read(network.getClass(), network, "sources")).remove(kineticBlock);
            members(network).remove(kineticBlock);
            return current;
        }
    }

    /**
     * The network that is in the map under this one's id. The last block of another region can
     * have left, which takes the network out. It goes back in, unless a third region has made a
     * new one by then. The caller holds the network's lock, as {@link #removeUnlessJoined} does.
     */
    private static Object currentNetwork(Object network, Object kineticBlock) {
        Object id = read(network.getClass(), network, "id");
        if (id == null) {
            return network;
        }
        Object current = networksOf(((BlockEntity) kineticBlock).getLevel())
            .putIfAbsent(id, network);
        return current != null ? current : network;
    }

    @SuppressWarnings("unchecked")
    private static Map<Object, Object> networksOf(Level level) {
        Map<Object, Map<Object, Object>> networks = (Map<Object, Map<Object, Object>>) read(
            classOf(CreatePatches.TORQUE_PROPAGATOR), null, "networks");
        return networks.computeIfAbsent(level, made -> new ConcurrentHashMap<>());
    }

    /** Guards {@code KineticNetwork.initFromTE}, which only the first block of a network makes. */
    public static boolean initNetwork(Object network, float capacity, float stress, int members) {
        synchronized (network) {
            if ((boolean) read(network.getClass(), network, "initialized")) {
                return true;
            }
            write(network.getClass(), network, "unloadedCapacity", capacity);
            write(network.getClass(), network, "unloadedStress", stress);
            write(network.getClass(), network, "unloadedMembers", members);
            write(network.getClass(), network, "initialized", true);
        }
        updateStress(network);
        updateCapacity(network);
        return true;
    }

    public static boolean updateNetwork(Object network) {
        return update(network, true, true);
    }

    public static boolean updateCapacity(Object network) {
        return update(network, true, false);
    }

    public static boolean updateStress(Object network) {
        return update(network, false, true);
    }

    private static boolean update(Object network, boolean capacity, boolean stress) {
        if (!RegionWorkers.isWorkerThread()) {
            // Before the totals are worked out: a region that takes a block out while the main
            // thread waits would have its mark on another block cleared with the old totals.
            for (Object member : members(network).keySet()) {
                leaseOnMainThread((BlockEntity) member, 0);
            }
        }
        boolean changed = false;
        synchronized (network) {
            if (stress) {
                changed = replace(network, "currentStress", "calculateStress");
            }
            if (capacity) {
                changed |= replace(network, "currentCapacity", "calculateCapacity");
            }
        }
        if (changed) {
            call(network.getClass(), network, "sync");
        }
        return true;
    }

    private static boolean replace(Object network, String field, String calculation) {
        float now = (float) call(network.getClass(), network, calculation);
        if ((float) read(network.getClass(), network, field) == now) {
            return false;
        }
        write(network.getClass(), network, field, now);
        return true;
    }

    /** Guards {@code KineticNetwork.updateFromNetwork}, which tells a block the totals. */
    public static boolean tellMember(Object network, Object kineticBlock) {
        BlockEntity member = (BlockEntity) kineticBlock;
        if (inOwnRegion(member)) {
            tell(network, member);
            return true;
        }
        if (TELLING.add(member)) {
            leaveToOwnRegion(member, () -> {
                TELLING.remove(member);
                // It can have moved to another network, whose totals wait for this as well.
                Object current = read(kineticBlockEntity(), member, "network") == null ? null
                    : call(kineticBlockEntity(), member, "getOrCreateNetwork");
                if (current != null && members(current).containsKey(member)) {
                    // Telling a block clears its mark, which can be newer than these totals.
                    boolean marked = (boolean) read(kineticBlockEntity(), member, "networkDirty");
                    tell(current, member);
                    if (marked) {
                        write(kineticBlockEntity(), member, "networkDirty", true);
                    }
                }
            });
        }
        return true;
    }

    // Reads the totals together, so that no block gets the new stress with the old capacity.
    private static void tell(Object network, BlockEntity member) {
        Object capacity;
        Object stress;
        Object size;
        synchronized (network) {
            capacity = read(network.getClass(), network, "currentCapacity");
            stress = read(network.getClass(), network, "currentStress");
            size = call(network.getClass(), network, "getSize");
        }
        call(kineticBlockEntity(), member, "updateFromNetwork", capacity, stress, size);
    }

    private static Map<?, ?> members(Object network) {
        return (Map<?, ?>) read(network.getClass(), network, "members");
    }

    // Not the class of the block at hand, which can be another mod's.
    private static Class<?> kineticBlockEntity() {
        return classOf(CreatePatches.KINETIC_BLOCK_ENTITY);
    }

    /** Answers the part of {@code KineticNetwork.remove} that makes a block left update it. */
    @Nullable
    public static Object[] markMember(Object kineticBlock) {
        BlockEntity member = (BlockEntity) kineticBlock;
        if (inOwnRegion(member)) {
            return null;
        }
        leaveToOwnRegion(member, () -> write(kineticBlockEntity(), member, "networkDirty", true));
        return new Object[] {true};
    }

    /**
     * What a windmill turns, or null. The totals of its network ask from another region too, in
     * which it can come apart at any moment.
     */
    @Nullable
    public static Object contraptionOf(@Nullable Object entity) {
        return entity == null ? null : call(entity.getClass(), entity, "getContraption");
    }

    public static int sailsOf(@Nullable Object contraption) {
        return contraption == null ? 0
            : (int) call(contraption.getClass(), contraption, "getSailBlocks");
    }

    /**
     * Before a redstone link tells its neighbours its strength. A strength that another region
     * sets from here on is told next tick. The lock is that of {@code setSignal}.
     */
    public static void tellingSignal(Object link) {
        synchronized (link) {
            write(classOf(CreatePatches.LINK_BLOCK_ENTITY), link, "receivedSignalChanged", false);
        }
    }

    // Whether the caller may change the block, for which the main thread waits.
    private static boolean inOwnRegion(BlockEntity blockEntity) {
        if (!RegionWorkers.isWorkerThread()) {
            leaseOnMainThread(blockEntity, 0);
            return true;
        }
        return !(blockEntity.getLevel() instanceof ServerLevel level)
            || TessellateApi.ownsCurrentRegion(level, blockEntity.getBlockPos());
    }

    private static void leaveToOwnRegion(BlockEntity blockEntity, Runnable work) {
        TessellateApi.executeOnRegion((ServerLevel) blockEntity.getLevel(),
            blockEntity.getBlockPos(), () -> {
                if (present(blockEntity) != null) {
                    work.run();
                }
            });
    }

    private static boolean owns(BlockEntity blockEntity) {
        return blockEntity.getLevel() instanceof ServerLevel level && TessellateApi
            .ownsCurrentRegion(level, blockEntity.getBlockPos(), PACKAGER_REACH);
    }

    private static void leaseOnMainThread(BlockEntity blockEntity, int reach) {
        if (blockEntity.getLevel() instanceof ServerLevel level
            && level.getServer().isSameThread()) {
            TessellateApi.leaseRegion(level, blockEntity.getBlockPos(), reach);
        }
    }

    private static void leaseOnMainThread(Entity entity) {
        if (entity.level() instanceof ServerLevel level && level.getServer().isSameThread()) {
            EntityLeases.lease(level, entity);
        }
    }

    private static Set<Object> weakSet() {
        return Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    }

    private record Member(Class<?> type, String name, int arguments) {
    }

    private static final ConcurrentHashMap<Member, Method> METHODS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Member, MethodHandle> HANDLES =
        new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Member, Field> FIELDS = new ConcurrentHashMap<>();

    private static Class<?> classOf(String name) {
        try {
            return Class.forName(name);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }

    @Nullable
    private static Object call(Class<?> type, @Nullable Object self, String name,
                               Object... arguments) {
        Method method = METHODS.computeIfAbsent(new Member(type, name, arguments.length),
            CreateHooks::findMethod);
        try {
            return method.invoke(self, arguments);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException thrown) {
                throw thrown;
            }
            if (e.getCause() instanceof Error thrown) {
                throw thrown;
            }
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Calls a method without arguments of a class that has peripherals for ComputerCraft. Listing
     * the methods of such a class fails if ComputerCraft is not installed.
     */
    private static void callExactly(Object self, Class<?> type, String name, Class<?> returns) {
        try {
            MethodHandle handle = HANDLES.computeIfAbsent(new Member(type, name, 0), member -> {
                try {
                    return MethodHandles.privateLookupIn(type, MethodHandles.lookup())
                        .findVirtual(type, name, MethodType.methodType(returns));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            });
            handle.invoke(self);
        } catch (RuntimeException | Error thrown) {
            throw thrown;
        } catch (Throwable thrown) {
            throw new IllegalStateException(thrown);
        }
    }

    private static Object construct(Class<?> type) {
        try {
            return type.getConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void write(Class<?> type, Object self, String name, Object value) {
        try {
            FIELDS.computeIfAbsent(new Member(type, name, 0), CreateHooks::findField)
                .set(self, value);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @Nullable
    private static Object read(Class<?> type, @Nullable Object self, String name) {
        try {
            return FIELDS.computeIfAbsent(new Member(type, name, 0), CreateHooks::findField)
                .get(self);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Method findMethod(Member member) {
        for (Class<?> type = member.type(); type != null; type = type.getSuperclass()) {
            for (Method method : type.getDeclaredMethods()) {
                if (method.getName().equals(member.name()) && !method.isBridge()
                    && method.getParameterCount() == member.arguments()) {
                    method.setAccessible(true);
                    return method;
                }
            }
        }
        throw new IllegalStateException("no method " + member);
    }

    private static Field findField(Member member) {
        for (Class<?> type = member.type(); type != null; type = type.getSuperclass()) {
            for (Field field : type.getDeclaredFields()) {
                if (field.getName().equals(member.name())) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        throw new IllegalStateException("no field " + member);
    }
}
