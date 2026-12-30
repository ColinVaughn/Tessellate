package org.texboobcat.tessellate.compat.create;

import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.texboobcat.tessellate.compat.patch.CallEdit;
import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.Expect;
import org.texboobcat.tessellate.compat.patch.MemberRef;
import org.texboobcat.tessellate.compat.patch.MethodQuery;
import org.texboobcat.tessellate.compat.patch.PatchContext;
import org.texboobcat.tessellate.compat.patch.PatchOp;
import org.texboobcat.tessellate.compat.patch.Sym;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Patches for what Create shares between regions: networks of kinetic blocks, redstone links,
 * stock links and rails, caches, and static scratch space.
 *
 * No lock taken here is held on the main thread while it can wait for a region: a region that
 * waits for that lock would never finish.
 */
public final class CreatePatches {

    public static final String MOD_ID = "create";
    /** Versions every patch and mixin for Create was audited against. */
    public static final String VERSIONS = "[6.0.10]";

    private static final String ROOT = "com.simibubi.create.";
    public static final String TORQUE_PROPAGATOR = ROOT + "content.kinetics.TorquePropagator";
    public static final String KINETIC_NETWORK = ROOT + "content.kinetics.KineticNetwork";
    public static final String KINETIC_BLOCK_ENTITY =
        ROOT + "content.kinetics.base.KineticBlockEntity";
    public static final String LINK_HANDLER =
        ROOT + "content.redstone.link.RedstoneLinkNetworkHandler";
    public static final String LINK_FREQUENCY =
        ROOT + "content.redstone.link.RedstoneLinkNetworkHandler$Frequency";
    public static final String LINK_BLOCK_ENTITY =
        ROOT + "content.redstone.link.RedstoneLinkBlockEntity";
    public static final String WINDMILL =
        ROOT + "content.contraptions.bearing.WindmillBearingBlockEntity";
    public static final String LINK_BEHAVIOUR = ROOT + "content.redstone.link.LinkBehaviour";
    public static final String POTION_MIXING =
        ROOT + "content.fluids.potion.PotionMixingRecipes";
    public static final String CURE_ZOMBIE_VILLAGER = ROOT
        + "content.equipment.potatoCannon.AllPotatoProjectileEntityHitActions$CureZombieVillager";
    public static final String BELT_HELPER = ROOT + "content.kinetics.belt.BeltHelper";
    public static final String BELT_SHAPES = ROOT + "content.kinetics.belt.BeltShapes";
    public static final String CHUTE_SHAPES = ROOT + "content.logistics.chute.ChuteShapes";
    public static final String PACKAGER_LINK =
        ROOT + "content.logistics.packagerLink.PackagerLinkBlockEntity";
    public static final String BRASS_TUNNEL =
        ROOT + "content.logistics.tunnel.BrassTunnelBlockEntity";
    public static final String DEPLOYER_HANDLER =
        ROOT + "content.kinetics.deployer.DeployerHandler";
    public static final String COBBLE_GEN = ROOT + "content.kinetics.drill.CobbleGenOptimisation";
    public static final String EXTENDO_GRIP =
        ROOT + "content.equipment.extendoGrip.ExtendoGripItem";
    public static final String ENCHANT_POWER =
        ROOT + "content.redstone.displayLink.source.EnchantPowerDisplaySource";
    public static final String REGISTRY = ROOT + "impl.registry.SimpleRegistryImpl$SingleImpl";
    public static final String CRITERION_TRIGGER =
        ROOT + "foundation.advancement.CriterionTriggerBase";
    public static final String TICK_CACHE = ROOT + "foundation.utility.TickBasedCache";
    public static final String LOGISTICS =
        ROOT + "content.logistics.packagerLink.GlobalLogisticsManager";
    public static final String LOGISTICS_DATA =
        ROOT + "content.logistics.packagerLink.LogisticsNetworkSavedData";
    public static final String LOGISTICS_NETWORK =
        ROOT + "content.logistics.packagerLink.LogisticsNetwork";
    public static final String PROMISES =
        ROOT + "content.logistics.packagerLink.RequestPromiseQueue";
    public static final String LOGISTICS_REQUESTS =
        ROOT + "content.logistics.packagerLink.LogisticsManager";
    public static final String PACKAGER = ROOT + "content.logistics.packager.PackagerBlockEntity";
    public static final String INVENTORY_SUMMARY =
        ROOT + "content.logistics.packager.InventorySummary";
    public static final String RAILWAYS = ROOT + "content.trains.GlobalRailwayManager";
    public static final String RAILWAY_DATA = ROOT + "content.trains.RailwaySavedData";
    public static final String EDGE_POINTS = ROOT + "content.trains.graph.EdgePointStorage";
    public static final String SIGNAL_BOUNDARY = ROOT + "content.trains.signal.SignalBoundary";
    public static final String TRACK_PROPAGATOR = ROOT + "content.trains.track.TrackPropagator";
    public static final String TRACK_BLOCK = ROOT + "content.trains.track.TrackBlock";
    public static final String TRACK_BLOCK_ENTITY =
        ROOT + "content.trains.track.TrackBlockEntity";
    public static final String TRACK_TARGETING =
        ROOT + "content.trains.track.TrackTargetingBehaviour";
    public static final String GLOBAL_STATION = ROOT + "content.trains.station.GlobalStation";
    public static final String STATION = ROOT + "content.trains.station.StationBlockEntity";
    public static final String TRAIN_DISPLAY =
        ROOT + "content.trains.display.GlobalTrainDisplayData";
    public static final String TRAIN = ROOT + "content.trains.entity.Train";
    public static final String CONTRAPTION_COLLIDER =
        ROOT + "content.contraptions.ContraptionCollider";
    public static final String COUPLINGS = ROOT + "content.contraptions.minecart.CouplingPhysics";

    private static final Sym HOOK_CONCURRENT_MAP = symbol("hookConcurrentMap");
    private static final Sym HOOK_CONCURRENT_SET = symbol("hookConcurrentSet");
    private static final Sym HOOK_LEVEL_MAP = symbol("hookLevelMap");
    private static final Sym HOOK_THREAD_MAP = symbol("hookThreadMap");
    private static final Sym HOOK_THREAD_IDENTITY_MAP = symbol("hookThreadIdentityMap");
    private static final Sym HOOK_THREAD_SET = symbol("hookThreadSet");
    private static final Sym HOOK_THREAD_SAFE_RANDOM = symbol("hookThreadSafeRandom");
    private static final Sym HOOK_RUN_CHANGE = symbol("hookRunChange");
    private static final Sym HOOK_GET_DAMAGE_SOURCE = symbol("hookGetDamageSource");
    private static final Sym HOOK_SET_DAMAGE_SOURCE = symbol("hookSetDamageSource");
    private static final Sym HOOK_SEND_REQUESTS = symbol("hookSendRequests");
    private static final Sym HOOK_KNOWN_ITEMS = symbol("hookKnownItems");
    private static final Sym HOOK_CONNECTED_RAILS = symbol("hookConnectedRails");
    private static final Sym HOOK_ADD_RAIL = symbol("hookAddRail");
    private static final Sym HOOK_CONNECT_PORTAL = symbol("hookConnectPortal");
    private static final Sym HOOK_FIND_RAIL = symbol("hookFindRail");
    private static final Sym HOOK_REMOVE_EDGE_POINT = symbol("hookRemoveEdgePoint");
    private static final Sym HOOK_AUTO_SCHEDULE = symbol("hookAutoSchedule");
    private static final Sym HOOK_LEASE_CARRIAGES = symbol("hookLeaseCarriages");
    private static final Sym HOOK_LEASE_CARTS = symbol("hookLeaseCarts");
    private static final Sym HOOK_LEASE_CONTRAPTION = symbol("hookLeaseContraption");
    private static final Sym HOOK_PORTAL_RAIL = symbol("hookPortalRail");
    private static final Sym HOOK_LEFT_PORTAL_RAIL = symbol("hookLeftPortalRail");
    private static final Sym HOOK_NETWORK_FOR = symbol("hookNetworkFor");
    private static final Sym HOOK_REMOVE_UNLESS_JOINED = symbol("hookRemoveUnlessJoined");
    private static final Sym HOOK_JOIN = symbol("hookJoin");
    private static final Sym HOOK_JOIN_SILENTLY = symbol("hookJoinSilently");
    private static final Sym HOOK_CONTRAPTION_OF = symbol("hookContraptionOf");
    private static final Sym HOOK_SAILS_OF = symbol("hookSailsOf");
    private static final Sym HOOK_TELLING_SIGNAL = symbol("hookTellingSignal");
    private static final Sym MAP_REMOVE = symbol("mapRemove");
    private static final Sym HOOK_CACHED_FIRST = symbol("hookCachedFirst");
    private static final Sym HOOK_HAS_NETWORK = symbol("hookHasNetwork");
    private static final Sym HOOK_NO_BLOCK_ENTITY = symbol("hookNoBlockEntity");
    private static final Sym HOOK_NO_BLOCK_ENTITY_OF_NETWORK =
        symbol("hookNoBlockEntityOfNetwork");
    private static final Sym HOOK_PRESENT = symbol("hookPresent");
    private static final Sym HOOK_OR_ZERO = symbol("hookOrZero");
    private static final Sym HOOK_INIT_NETWORK = symbol("hookInitNetwork");
    private static final Sym HOOK_UPDATE_NETWORK = symbol("hookUpdateNetwork");
    private static final Sym HOOK_UPDATE_CAPACITY = symbol("hookUpdateCapacity");
    private static final Sym HOOK_UPDATE_STRESS = symbol("hookUpdateStress");
    private static final Sym HOOK_TELL_MEMBER = symbol("hookTellMember");
    private static final Sym HOOK_MARK_MEMBER = symbol("hookMarkMember");
    private static final Sym HOOK_CURE = symbol("hookCure");
    private static final Sym ZOMBIE_VILLAGER_INTERACT = symbol("zombieVillagerInteract");
    private static final Sym MAP_GET = symbol("mapGet");
    private static final Sym SERVER_LEVEL_GET_BLOCK_STATE = symbol("serverLevelGetBlockState");
    private static final Sym RUNNABLE_RUN = symbol("runnableRun");
    private static final Sym RANDOM_CREATE = symbol("randomCreate");
    private static final Sym LEVEL_GET_BLOCK_ENTITY = symbol("levelGetBlockEntity");

    private static final List<ClassPatch> PATCHES = List.of(
        patch("torque-propagator.shared-networks", TORQUE_PROPAGATOR,
            "Kinetic blocks in every region join and leave networks in one map per "
                + "level. Two that ask for a new network at once get the same one.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashMap",
                HOOK_LEVEL_MAP, Expect.exactly(1)))
            .op(PatchOp.custom("look the network up once in getOrCreateNetworkFor",
                CreatePatches::skipSeparateCreation))
            .op(PatchOp.redirectCalls(MethodQuery.named("getOrCreateNetworkFor"),
                List.of(MAP_GET), HOOK_NETWORK_FOR, Expect.exactly(1)))
            .build(),

        patch("kinetic-network.shared-members", KINETIC_NETWORK,
            "A long shaft of which only the ends are loaded is one network in two "
                + "regions. Its totals change under a lock, and each region tells its own "
                + "blocks about them. A block that joins as the last one of another region "
                + "leaves keeps the network.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .op(PatchOp.guard(MethodQuery.named("add"), HOOK_JOIN, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("addSilently"), HOOK_JOIN_SILENTLY,
                Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.named("remove"), List.of(MAP_REMOVE),
                HOOK_REMOVE_UNLESS_JOINED, Expect.exactly(3)))
            .op(PatchOp.redirectCalls(MethodQuery.named("getActualCapacityOf"), List.of(MAP_GET),
                HOOK_OR_ZERO, Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.named("getActualStressOf"), List.of(MAP_GET),
                HOOK_OR_ZERO, Expect.exactly(1)))
            .op(PatchOp.custom("trust the removed flag in calculateCapacity and calculateStress",
                CreatePatches::trustRemovedMembers))
            .op(PatchOp.guard(MethodQuery.named("initFromTE"), HOOK_INIT_NETWORK, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("updateNetwork"), HOOK_UPDATE_NETWORK,
                Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("updateCapacity"), HOOK_UPDATE_CAPACITY,
                Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("updateStress"), HOOK_UPDATE_STRESS,
                Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("updateFromNetwork"), HOOK_TELL_MEMBER,
                Expect.exactly(1)))
            .op(PatchOp.answer(MethodQuery.named("lambda$remove$0").includingSynthetic(),
                HOOK_MARK_MEMBER, Expect.exactly(1)))
            .build(),

        patch("windmill.sails-once", WINDMILL,
            "The totals of a network can ask for the speed of a windmill in another "
                + "region that comes apart at that moment.")
            .op(PatchOp.custom("read the contraption once in getGeneratedSpeed",
                CreatePatches::readSailsOnce))
            .build(),

        patch("link-handler.shared-networks", LINK_HANDLER,
            "Redstone links of one frequency form a network across regions. Adding, "
                + "removing and updating one takes a lock, and a link that reads a "
                + "network without it sees no change half made.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.IdentityHashMap",
                HOOK_LEVEL_MAP, Expect.exactly(1)))
            .op(PatchOp.redirectConstructions(MethodQuery.named("getNetworkOf"), "java.util.LinkedHashSet",
                HOOK_CONCURRENT_SET, Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("getNetworkOf"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("addToNetwork"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("removeFromNetwork"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("updateNetworkOf"), Expect.exactly(1)))
            .build(),

        patch("link-block-entity.late-signals", LINK_BLOCK_ENTITY,
            "A strength that another region sets while a redstone link tells its "
                + "neighbours the last one is told next tick, and not forgotten.")
            .op(PatchOp.synchronize(MethodQuery.named("setSignal"), Expect.exactly(1)))
            .op(PatchOp.custom("clear the mark first in updateSelfAndAttached",
                CreatePatches::clearMarkFirst))
            .build(),

        patch("link-behaviour.alive-without-block-entity", LINK_BEHAVIOUR,
            "A link that is neither removed nor unloaded is alive. Looking its "
                + "block entity up as well would make the main thread wait for the link's "
                + "region while it holds the lock above.")
            .op(PatchOp.custom("trust the removed flag in isAlive", CreatePatches::trustRemovedFlag))
            .build(),

        patch("link-frequency.shared-cache", LINK_FREQUENCY,
            "Links in every region look their items up in one map of frequencies.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.IdentityHashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(1)))
            .build(),

        patch("potion-mixing.shared-recipes", POTION_MIXING,
            "The first mixer that holds a potion container works out the recipes for "
                + "potions, which two regions can do at once.")
            .op(PatchOp.synchronize(MethodQuery.named("createRecipes"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("sortRecipesByItem"), Expect.exactly(2)))
            .build(),

        patch("cure-zombie-villager.own-apple", CURE_ZOMBIE_VILLAGER,
            "Potato cannons in every region cure zombie villagers with the golden apple "
                + "of one fake player. Each hit gets an apple of its own.")
            .op(PatchOp.redirectCalls(MethodQuery.named("execute"),
                List.of(ZOMBIE_VILLAGER_INTERACT), HOOK_CURE, Expect.exactly(1)))
            .build(),

        patch("belt-helper.shared-cache", BELT_HELPER,
            "Belts in every region fill one map of which items stand upright.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"),
                "it.unimi.dsi.fastutil.objects.Object2BooleanOpenHashMap", HOOK_CONCURRENT_MAP,
                Expect.exactly(1)))
            .build(),

        patch("belt-shapes.shared-cache", BELT_SHAPES,
            "The shapes of belts are cached in maps that every region fills.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .build(),

        patch("chute-shapes.shared-cache", CHUTE_SHAPES,
            "The shapes of chutes are cached in maps that every region fills.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .build(),

        patch("packager-link.shared-cache", PACKAGER_LINK,
            "Stock links in every region fill one map of where their bulb is.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(1)))
            .build(),

        patch("brass-tunnel.own-scratch", BRASS_TUNNEL,
            "A brass tunnel works out where its items go in two static collections. "
                + "Each thread gets its own, or two tunnels would send each other's "
                + "items.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.IdentityHashMap",
                HOOK_THREAD_IDENTITY_MAP, Expect.exactly(1)))
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashSet",
                HOOK_THREAD_SET, Expect.exactly(1)))
            .build(),

        patch("deployer-handler.own-drops", DEPLOYER_HANDLER,
            "The drops that a deployer catches are listed by position in a static "
                + "map. Each thread gets its own.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<clinit>"), "java.util.HashMap",
                HOOK_THREAD_MAP, Expect.exactly(1)))
            .build(),

        patch("cobble-gen.locked-level", COBBLE_GEN,
            "Drills on cobblestone generators work out what they dig in one shared "
                + "stand-in level.")
            .op(PatchOp.synchronize(MethodQuery.named("determineOutput"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("invalidateWorld"), Expect.exactly(1)))
            .build(),

        patch("extendo-grip.own-damage-source", EXTENDO_GRIP,
            "The source of the damage being dealt is kept in a static field from "
                + "the damage event to the knockback event. Each thread gets its own.")
            .op(PatchOp.custom("keep lastActiveDamageSource per thread", CreatePatches::ownDamageSource))
            .build(),

        patch("enchant-power-source.thread-safe-random", ENCHANT_POWER,
            "Display links in every region draw from one random source.")
            .op(PatchOp.redirectCalls(MethodQuery.named("<clinit>"), List.of(RANDOM_CREATE),
                HOOK_THREAD_SAFE_RANDOM, Expect.exactly(1)))
            .build(),

        patch("registry.locked-invalidate", REGISTRY,
            "Reading one of Create's registries takes a lock; so does clearing its "
                + "cache.")
            .op(PatchOp.synchronize(MethodQuery.named("invalidate"), Expect.exactly(1)))
            .build(),

        patch("criterion-trigger.shared-listeners", CRITERION_TRIGGER,
            "Machines in every region award advancements, which changes who listens "
                + "for them.")
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(), "java.util.HashSet",
                HOOK_CONCURRENT_SET, Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("addPlayerListener"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("removePlayerListener"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("removePlayerListeners"), Expect.exactly(1)))
            .build(),

        patch("tick-cache.shared-timestamps", TICK_CACHE,
            "Stock links, stock summaries and schematics are kept in caches that "
                + "every region uses. Two regions that fill one at once get the same entry.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(1)))
            .op(PatchOp.custom("keep the first entry in get", CreatePatches::keepFirstEntry))
            .build(),

        patch("logistics.shared-networks", LOGISTICS,
            "Stock links of one network can be in many regions, which add and "
                + "remove them while the main thread goes through the networks.")
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .op(PatchOp.synchronize(MethodQuery.named("linkAdded"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("linkLoaded"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("linkRemoved"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("linkInvalidated"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("getQueuedPromises"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("hasQueuedPromises"), Expect.exactly(1)))
            .build(),

        patch("logistics-data.shared-networks", LOGISTICS_DATA,
            "The networks read from the save are in a map as above.")
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .build(),

        patch("logistics-network.shared-links", LOGISTICS_NETWORK,
            "The links of a network are in sets that every region changes.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"), "java.util.HashSet",
                HOOK_CONCURRENT_SET, Expect.exactly(2)))
            .build(),

        patch("request-promises.locked", PROMISES,
            "Factory gauges and packagers change the promises of a network while "
                + "the main thread ages them. All of it takes the queue's lock, and on "
                + "the main thread what follows a change waits until the lock is free.")
            .op(PatchOp.synchronize(MethodQuery.named("add"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("getTotalPromisedAndRemoveExpired"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("forceClear"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("itemEnteredSystem"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("flatten"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("tick"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("isEmpty"), Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(RUNNABLE_RUN), HOOK_RUN_CHANGE,
                Expect.exactly(4)))
            .build(),

        patch("inventory-summary.locked-order", INVENTORY_SUMMARY,
            "A summary sorts its stacks when they are first asked for, which two "
                + "regions can do at once.")
            .op(PatchOp.synchronize(MethodQuery.named("getStacks"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("getStacksByCount"), Expect.exactly(1)))
            .build(),

        patch("logistics-requests.lease-packagers", LOGISTICS_REQUESTS,
            "A request takes items out of packagers anywhere in the network. If "
                + "their regions are not the caller's, the main thread makes it, with "
                + "those regions leased.")
            .op(PatchOp.guard(MethodQuery.named("performPackageRequests"), HOOK_SEND_REQUESTS,
                Expect.exactly(1)))
            .build(),

        patch("packager.known-items", PACKAGER,
            "A region that asks a packager of another for its stock gets what that "
                + "packager counted last, and the packager's own region counts again. A "
                + "count that others may be reading is copied before it is changed.")
            .op(PatchOp.answer(MethodQuery.named("getAvailableItems"), HOOK_KNOWN_ITEMS,
                Expect.exactly(1)))
            .op(PatchOp.custom("copy the last count in submitNewArrivals",
                CreatePatches::copyLastCount))
            .build(),

        patch("railways.shared-maps", RAILWAYS,
            "Regions look up trains and rail networks while the main thread changes "
                + "them.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("cleanUp"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(3)))
            .build(),

        patch("railway-data.shared-maps", RAILWAY_DATA,
            "The railways read from the save are in maps as above.")
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(6)))
            .build(),

        patch("edge-points.shared-maps", EDGE_POINTS,
            "Stations, signals and observers look themselves up in their rail "
                + "network.")
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(2)))
            .build(),

        patch("signal-boundary.shared-signals", SIGNAL_BOUNDARY,
            "A signal reads which signals share its place while the main thread "
                + "adds and removes them.")
            .op(PatchOp.custom("make concurrent maps of signals", CreatePatches::concurrentSignals))
            .build(),

        patch("track-propagator.main-thread-rails", TRACK_PROPAGATOR,
            "Rail networks change on the main thread, which moves trains through "
                + "them. What a removed rail was connected to is looked up at once, "
                + "before the rail is gone.")
            .op(PatchOp.custom("hand removed rails over in onRailRemoved",
                CreatePatches::handOverRemovedRails))
            .op(PatchOp.answer(MethodQuery.named("onRailAdded"), HOOK_ADD_RAIL, Expect.exactly(1)))
            .build(),

        patch("track-block.main-thread-portals", TRACK_BLOCK,
            "A rail that is placed at a portal places its other end in another "
                + "level, which the main thread does. A worker that takes one away does "
                + "not load the other end.")
            .op(PatchOp.guard(MethodQuery.named("connectToPortal"), HOOK_CONNECT_PORTAL,
                Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.named("getConnected"),
                List.of(SERVER_LEVEL_GET_BLOCK_STATE), HOOK_PORTAL_RAIL, Expect.exactly(1)))
            .build(),

        patch("track-block-entity.main-thread-portals", TRACK_BLOCK_ENTITY,
            "A rail at a portal that is removed breaks its other end in another "
                + "level, which the main thread does.")
            .op(PatchOp.redirectCalls(MethodQuery.named("remove"),
                List.of(SERVER_LEVEL_GET_BLOCK_STATE), HOOK_LEFT_PORTAL_RAIL, Expect.exactly(1)))
            .build(),

        patch("track-targeting.main-thread-edge-points", TRACK_TARGETING,
            "Stations, signals and observers are put on and taken off their rail "
                + "network on the main thread.")
            .op(PatchOp.custom("look rails up on the main thread in createEdgePoint",
                CreatePatches::findRailOnMainThread))
            .op(PatchOp.guard(MethodQuery.named("destroy"), HOOK_REMOVE_EDGE_POINT, Expect.exactly(1)))
            .build(),

        patch("global-station.shared-ports", GLOBAL_STATION,
            "Postboxes join a station while a train there exchanges its mail.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"), "java.util.HashMap",
                HOOK_CONCURRENT_MAP, Expect.exactly(1)))
            .build(),

        patch("station.main-thread-schedule", STATION,
            "A station gives a train its schedule on the main thread, which is "
                + "following it.")
            .op(PatchOp.guard(MethodQuery.named("applyAutoSchedule"), HOOK_AUTO_SCHEDULE,
                Expect.exactly(1)))
            .build(),

        patch("train-display.locked-arrivals", TRAIN_DISPLAY,
            "Display links read the arrivals of trains while the main thread works "
                + "them out again.")
            .op(PatchOp.synchronize(MethodQuery.named("refresh"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("prepare"), Expect.exactly(1)))
            .build(),

        patch("train.lease-carriages", TRAIN,
            "The main thread moves, saves and removes the carriages of a train, and "
                + "waits for the regions that tick them first.")
            .op(PatchOp.guard(MethodQuery.named("earlyTick"), HOOK_LEASE_CARRIAGES, Expect.exactly(1)))
            .build(),

        patch("contraption-collider.lease-contraption", CONTRAPTION_COLLIDER,
            "The main thread pushes entities off a contraption, and waits for the "
                + "region that moves it first.")
            .op(PatchOp.guard(MethodQuery.named("collideEntities"), HOOK_LEASE_CONTRAPTION,
                Expect.exactly(1)))
            .build(),

        patch("coupling-physics.lease-carts", COUPLINGS,
            "The main thread moves coupled minecarts, and waits for the regions "
                + "that tick them first.")
            .op(PatchOp.guard(MethodQuery.named("tickCoupling"), HOOK_LEASE_CARTS, Expect.exactly(1)))
            .build()
    );

    private CreatePatches() {
    }

    static List<ClassPatch> all() {
        return PATCHES;
    }

    private static Sym symbol(String name) {
        return Sym.of(CreateSymbols.TABLE, name);
    }

    private static ClassPatch.Builder patch(String id, String target, String description) {
        return ClassPatch.builder(MOD_ID + "." + id).mod(MOD_ID, VERSIONS).target(target)
            .describe(description);
    }

    // level.getBlockEntity(pos) == this.blockEntity becomes true.
    private static void trustRemovedFlag(ClassNode node, PatchContext context) {
        MethodInsnNode call = onlyCall(node, context, "isAlive",
            context.resolve(LEVEL_GET_BLOCK_ENTITY)::matches);
        if (call == null) {
            return;
        }
        if (!(call.getNext() instanceof VarInsnNode self) || self.getOpcode() != Opcodes.ALOAD
            || self.var != 0 || !(self.getNext() instanceof FieldInsnNode field)
            || field.getOpcode() != Opcodes.GETFIELD) {
            context.fail("isAlive does not compare the block entity with a field");
            return;
        }
        MemberRef hook = context.resolve(HOOK_NO_BLOCK_ENTITY);
        context.stage(() -> {
            CallEdit.retarget(node, call, hook);
            find(node, "isAlive").instructions.insert(call, code(new InsnNode(Opcodes.POP),
                new VarInsnNode(Opcodes.ALOAD, 0),
                new FieldInsnNode(Opcodes.GETFIELD, field.owner, field.name, field.desc)));
        });
        context.note("isAlive no longer looks the block entity up");
    }

    // level.getBlockEntity(pos) != member becomes present(member) != member.
    private static void trustRemovedMembers(ClassNode node, PatchContext context) {
        MemberRef lookup = context.resolve(LEVEL_GET_BLOCK_ENTITY);
        // A redirect of the lookup, such as Create Aeronautics', takes the level as an argument.
        String redirected = "(L" + lookup.owner() + ";" + lookup.desc().substring(1);
        MemberRef none = context.resolve(HOOK_NO_BLOCK_ENTITY);
        MemberRef noneOfNetwork = context.resolve(HOOK_NO_BLOCK_ENTITY_OF_NETWORK);
        MemberRef present = context.resolve(HOOK_PRESENT);
        for (String name : List.of("calculateCapacity", "calculateStress")) {
            MethodInsnNode call = onlyCall(node, context, name,
                insn -> lookup.matches(insn) || insn instanceof MethodInsnNode method
                    && method.getOpcode() != Opcodes.INVOKESTATIC && method.owner.equals(node.name)
                    && method.desc.equals(redirected));
            if (call == null) {
                return;
            }
            if (!(call.getNext() instanceof VarInsnNode member)
                || member.getOpcode() != Opcodes.ALOAD
                || member.getNext().getOpcode() != Opcodes.IF_ACMPEQ
                    && member.getNext().getOpcode() != Opcodes.IF_ACMPNE) {
                context.fail(name + " does not compare the block entity with a member");
                return;
            }
            context.stage(() -> {
                CallEdit.retarget(node, call, lookup.matches(call) ? none : noneOfNetwork);
                find(node, name).instructions.insert(call, code(new InsnNode(Opcodes.POP),
                    new VarInsnNode(Opcodes.ALOAD, member.var), present.toInsn()));
            });
        }
        context.note("calculateCapacity and calculateStress no longer look blocks up");
    }

    // if (!map.containsKey(id)) makes no network any more: map.get(id), a hook, does.
    private static void skipSeparateCreation(ClassNode node, PatchContext context) {
        MethodInsnNode call = onlyCall(node, context, "getOrCreateNetworkFor",
            insn -> isCall(insn, "java/util/Map", "containsKey"));
        if (call == null) {
            return;
        }
        if (call.getNext().getOpcode() != Opcodes.IFNE) {
            context.fail("getOrCreateNetworkFor does not make a network if there is none");
            return;
        }
        MemberRef hook = context.resolve(HOOK_HAS_NETWORK);
        context.stage(() -> CallEdit.retarget(node, call, hook));
        context.note("getOrCreateNetworkFor looks the network up once");
    }

    // A missing contraption counts as one without sails.
    private static void readSailsOnce(ClassNode node, PatchContext context) {
        MethodInsnNode sails = onlyCall(node, context, "getGeneratedSpeed",
            insn -> insn instanceof MethodInsnNode method && method.name.equals("getSailBlocks")
                && method.desc.equals("()I"));
        if (sails == null) {
            return;
        }
        AbstractInsnNode cast = sails.getPrevious();
        AbstractInsnNode contraption = cast.getPrevious();
        AbstractInsnNode moved = contraption == null ? null : contraption.getPrevious();
        if (cast.getOpcode() != Opcodes.CHECKCAST
            || !(contraption instanceof MethodInsnNode getContraption)
            || !getContraption.name.equals("getContraption")
            || !(moved instanceof FieldInsnNode field) || !field.name.equals("movedContraption")) {
            context.fail("getGeneratedSpeed does not count the sails of movedContraption");
            return;
        }
        MemberRef contraptionOf = context.resolve(HOOK_CONTRAPTION_OF);
        MemberRef sailsOf = context.resolve(HOOK_SAILS_OF);
        context.stage(() -> {
            CallEdit.retarget(node, getContraption, contraptionOf);
            CallEdit.retarget(node, sails, sailsOf);
        });
        context.note("getGeneratedSpeed reads the contraption once");
    }

    // this.receivedSignalChanged = false moves to the start, as tellingSignal(this). The
    // old write goes to a field that nothing reads.
    private static void clearMarkFirst(ClassNode node, PatchContext context) {
        AbstractInsnNode clear = only(node, context, "updateSelfAndAttached",
            insn -> insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTFIELD
                && field.name.equals("receivedSignalChanged"));
        if (clear == null) {
            return;
        }
        if (clear.getPrevious().getOpcode() != Opcodes.ICONST_0) {
            context.fail("updateSelfAndAttached does not clear receivedSignalChanged");
            return;
        }
        MethodInsnNode hook = context.resolve(HOOK_TELLING_SIGNAL).toInsn();
        MethodNode method = find(node, "updateSelfAndAttached");
        context.stage(() -> {
            FieldInsnNode unread = (FieldInsnNode) clear;
            unread.name = "tessellate$" + unread.name;
            node.fields.add(new FieldNode(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, unread.name,
                unread.desc, null, null));
            method.instructions.insert(code(new VarInsnNode(Opcodes.ALOAD, 0), hook));
        });
        context.note("updateSelfAndAttached clears the mark first");
    }

    // map.put(key, entry); becomes entry = cachedFirst(map.putIfAbsent(key, entry), entry);
    private static void keepFirstEntry(ClassNode node, PatchContext context) {
        MethodInsnNode put = onlyCall(node, context, "get",
            insn -> isCall(insn, "java/util/concurrent/ConcurrentHashMap", "put"));
        if (put == null) {
            return;
        }
        if (!(put.getPrevious() instanceof VarInsnNode entry)
            || entry.getOpcode() != Opcodes.ALOAD || put.getNext().getOpcode() != Opcodes.POP) {
            context.fail("get does not put a local and drop the result");
            return;
        }
        MethodInsnNode hook = context.resolve(HOOK_CACHED_FIRST).toInsn();
        MethodNode method = find(node, "get");
        context.stage(() -> {
            put.name = "putIfAbsent";
            method.instructions.insert(put, code(new VarInsnNode(Opcodes.ALOAD, entry.var), hook,
                new InsnNode(Opcodes.DUP), new VarInsnNode(Opcodes.ASTORE, entry.var)));
        });
        context.note("get keeps the first entry");
    }

    private static void addDamageSourceHook(MethodNode method, FieldInsnNode field,
                                            MethodInsnNode hook) {
        if (field.getOpcode() == Opcodes.GETSTATIC) {
            method.instructions.insert(field, code(new InsnNode(Opcodes.POP), hook));
        } else {
            method.instructions.insertBefore(field, code(new InsnNode(Opcodes.DUP), hook));
            method.maxStack++;
        }
    }

    private static void ownDamageSource(ClassNode node, PatchContext context) {
        MemberRef get = context.resolve(HOOK_GET_DAMAGE_SOURCE);
        MemberRef set = context.resolve(HOOK_SET_DAMAGE_SOURCE);
        int found = 0;
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof FieldInsnNode field) || !field.owner.equals(node.name)
                    || !field.name.equals("lastActiveDamageSource")) {
                    continue;
                }
                MemberRef hook = field.getOpcode() == Opcodes.GETSTATIC ? get : set;
                if (!hook.desc().contains(field.desc)) {
                    context.fail("lastActiveDamageSource is a " + field.desc);
                    return;
                }
                found++;
                context.stage(() -> addDamageSourceHook(method, field, hook.toInsn()));
            }
        }
        if (found != 4) {
            context.fail("expected 4 uses of lastActiveDamageSource, found " + found);
            return;
        }
        context.note("lastActiveDamageSource is kept per thread");
    }

    // Before going through after.getStacks() to subtract it: before = before.copy();
    private static void copyLastCount(ClassNode node, PatchContext context) {
        MethodNode method = find(node, "submitNewArrivals");
        String summary = INVENTORY_SUMMARY.replace('.', '/');
        AbstractInsnNode call = only(node, context, "submitNewArrivals",
            insn -> isCall(insn, summary, "getStacks")
                && insn.getPrevious() instanceof VarInsnNode after && after.var == 2);
        if (call == null) {
            return;
        }
        context.stage(() -> method.instructions.insertBefore(call.getPrevious(), code(
            new VarInsnNode(Opcodes.ALOAD, 1),
            new MethodInsnNode(Opcodes.INVOKEVIRTUAL, summary, "copy", "()L" + summary + ";"),
            new VarInsnNode(Opcodes.ASTORE, 1))));
        context.note("submitNewArrivals copies the last count");
    }

    // Couple.create(HashMap::new), in the constructor and when a boundary is read from the save.
    private static void concurrentSignals(ClassNode node, PatchContext context) {
        List<InvokeDynamicInsnNode> makers = new ArrayList<>();
        for (MethodNode method : node.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof InvokeDynamicInsnNode dynamic && dynamic.bsmArgs.length == 3
                    && dynamic.bsmArgs[1] instanceof Handle handle
                    && handle.getOwner().equals("java/util/HashMap")) {
                    makers.add(dynamic);
                }
            }
        }
        if (makers.size() != 2) {
            context.fail("expected 2 makers of maps, found " + makers.size());
            return;
        }
        context.stage(() -> makers.forEach(maker -> maker.bsmArgs[1] = new Handle(
            Opcodes.H_NEWINVOKESPECIAL, "java/util/concurrent/ConcurrentHashMap", "<init>", "()V",
            false)));
        context.note("the signals of a boundary are in concurrent maps");
    }

    // connected = track.getConnected(...) becomes hook(track.getConnected(...), level, pos, state).
    private static void handOverRemovedRails(ClassNode node, PatchContext context) {
        AbstractInsnNode call = only(node, context, "onRailRemoved",
            insn -> insn instanceof MethodInsnNode method && method.name.equals("getConnected")
                && Type.getReturnType(method.desc).getClassName().equals("java.util.Collection"));
        if (call == null) {
            return;
        }
        MethodInsnNode hook = context.resolve(HOOK_CONNECTED_RAILS).toInsn();
        MethodNode method = find(node, "onRailRemoved");
        context.stage(() -> {
            method.instructions.insert(call, code(new VarInsnNode(Opcodes.ALOAD, 0),
                new VarInsnNode(Opcodes.ALOAD, 1), new VarInsnNode(Opcodes.ALOAD, 2), hook));
            method.maxStack = Math.max(method.maxStack, 4);
        });
        context.note("onRailRemoved hands removed rails over to the main thread");
    }

    // loc = this.determineGraphLocation() is null, for no rail, on a worker.
    private static void findRailOnMainThread(ClassNode node, PatchContext context) {
        MethodInsnNode call = onlyCall(node, context, "createEdgePoint",
            insn -> isCall(insn, node.name, "determineGraphLocation"));
        if (call == null) {
            return;
        }
        MemberRef hook = context.resolve(HOOK_FIND_RAIL);
        context.stage(() -> CallEdit.retarget(node, call, hook));
        context.note("createEdgePoint looks rails up on the main thread");
    }

    private static boolean isCall(AbstractInsnNode insn, String owner, String name) {
        return insn instanceof MethodInsnNode method && method.owner.equals(owner)
            && method.name.equals(name);
    }

    private static MethodNode find(ClassNode node, String name) {
        MethodNode found = null;
        for (MethodNode method : node.methods) {
            if (method.name.equals(name) && (method.access & Opcodes.ACC_BRIDGE) == 0) {
                if (found != null) {
                    return null;
                }
                found = method;
            }
        }
        return found;
    }

    /** The one instruction like this in the one method of this name; otherwise fails the patch. */
    private static AbstractInsnNode only(ClassNode node, PatchContext context, String name,
                                         Predicate<AbstractInsnNode> wanted) {
        MethodNode method = find(node, name);
        if (method == null) {
            context.fail("expected one method " + name);
            return null;
        }
        List<AbstractInsnNode> found = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (wanted.test(insn)) {
                found.add(insn);
            }
        }
        if (found.size() != 1) {
            context.fail("expected 1 match in " + name + ", found " + found.size());
            return null;
        }
        return found.get(0);
    }

    private static MethodInsnNode onlyCall(ClassNode node, PatchContext context, String name,
                                           Predicate<AbstractInsnNode> wanted) {
        return (MethodInsnNode) only(node, context, name, wanted);
    }

    private static InsnList code(AbstractInsnNode... insns) {
        InsnList code = new InsnList();
        for (AbstractInsnNode insn : insns) {
            code.add(insn);
        }
        return code;
    }
}
