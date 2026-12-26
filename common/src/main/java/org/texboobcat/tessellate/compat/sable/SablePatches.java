package org.texboobcat.tessellate.compat.sable;

import org.objectweb.asm.Type;
import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.Expect;
import org.texboobcat.tessellate.compat.patch.MethodQuery;
import org.texboobcat.tessellate.compat.patch.PatchOp;
import org.texboobcat.tessellate.compat.patch.Sym;

import java.util.List;

/**
 * Patches that let Sable run on region workers (issue #31).
 *
 * Sable's {@code LevelAccelerator} loads missing chunks (stalling on the main thread) and
 * caches the last chunk in two unsynchronized fields, and block changes reach the native physics
 * engine from whichever thread made them. These patches make worker reads non-loading and
 * serialize the shared state: the fixes from ryanhcode/sable#1514 plus the
 * {@code VoxelNeighborhoodState} memo caches, which that PR misses.
 *
 * Audited against every Sable release, 1.0.4 to 2.0.7, by the {@code compatAudit} Gradle task;
 * rerun it when Sable changes these classes. In game, a patch that no longer fits is skipped and
 * reported.
 */
public final class SablePatches {

    public static final String MOD_ID = "sable";
    /** Versions every patch here was audited against. Widen after a passing audit. */
    public static final String VERSIONS = "[1.0.4,2.0.7]";
    // The patches SableModule.requiredForParallel() requires.
    public static final String BATCH_PHYSICS_UPDATES = "sable.common-events.batch-physics-updates";
    public static final String SERIALIZE_BLOCK_CHANGES =
        "sable.physics-system.serialize-block-changes";
    public static final String WORKER_BODY_CHANGES = "sable.rapier-pipeline.worker-body-changes";
    public static final String WORKER_VELOCITIES = "sable.rapier-pipeline.worker-velocities";
    public static final String RECORD_VELOCITIES = "sable.sub-level-container.record-velocities";
    public static final String LEASE_FOR_HANDLES = "sable.rapier-pipeline.lease-for-handles";
    static final String PHYSICS_OBJECT =
        "dev.ryanhcode.sable.api.physics.object.ArbitraryPhysicsObject";
    public static final String SERIALIZE_NATIVE_CALLS = "sable.rapier-natives.serialize-calls";
    public static final String LEASE_REGIONS = "sable.sub-level-container.lease-regions";

    public static final String LEVEL_ACCELERATOR = "dev.ryanhcode.sable.util.LevelAccelerator";
    public static final String PHYSICS_SYSTEM =
        "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem";
    public static final String RAPIER_PIPELINE =
        "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline";
    // The native methods of the physics library.
    public static final String RAPIER_NATIVES =
        "dev.ryanhcode.sable.physics.impl.rapier.Rapier3D";
    static final String PHYSICS_PIPELINE = "dev.ryanhcode.sable.api.physics.PhysicsPipeline";
    public static final String VOXEL_NEIGHBORHOOD =
        "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState";
    public static final String COMMON_EVENTS = "dev.ryanhcode.sable.SableCommonEvents";
    // The memo's two anonymous functions, for isSolid and isFullBlock.
    public static final String VOXEL_SOLID_MEMO =
        "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$1";
    public static final String VOXEL_FULL_BLOCK_MEMO =
        "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$2";
    public static final String TICKET_MANAGER =
        "dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager";
    public static final String SUB_LEVEL_CONTAINER =
        "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";
    public static final String SERVER_CONTAINER =
        "dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer";
    public static final String LEVEL_PLOT = "dev.ryanhcode.sable.sublevel.plot.LevelPlot";
    public static final String ASSEMBLY_HELPER = "dev.ryanhcode.sable.api.SubLevelAssemblyHelper";
    public static final String ENTITY_COLLISION =
        "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision";
    public static final String FLOATING_BLOCKS =
        "dev.ryanhcode.sable.physics.floating_block.FloatingBlockData";
    public static final String MASS_TRACKER = "dev.ryanhcode.sable.api.physics.mass.MassTracker";
    // Its memo of each block state's center of mass.
    public static final String CENTER_OF_MASS_MEMO =
        "dev.ryanhcode.sable.api.physics.mass.MassTracker$1";
    static final String SUB_LEVEL = "dev.ryanhcode.sable.sublevel.SubLevel";
    public static final String SERVER_SUB_LEVEL = "dev.ryanhcode.sable.sublevel.ServerSubLevel";
    public static final String SUB_LEVEL_SERIALIZER =
        "dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer";
    private static final String BODY_HANDLE =
        "dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle";
    private static final String HEAT_MAP =
        "dev.ryanhcode.sable.sublevel.plot.heat.SubLevelHeatMapManager";

    private static final Sym LEVEL_GET_CHUNK = Sym.of(SableSymbols.TABLE, "levelGetChunk");
    private static final Sym SERVER_LEVEL_GET_BLOCK_STATE =
        Sym.of(SableSymbols.TABLE, "serverLevelGetBlockState");
    private static final Sym LEVEL_GET_BLOCK_STATE = Sym.of(SableSymbols.TABLE, "levelGetBlockState");
    private static final Sym HOOK_GET_CHUNK = Sym.of(SableSymbols.TABLE, "hookGetChunk");
    private static final Sym HOOK_GET_BLOCK_STATE = Sym.of(SableSymbols.TABLE, "hookGetBlockState");
    private static final Sym HOOK_PHYSICS_BLOCK_CHANGE =
        Sym.of(SableSymbols.TABLE, "hookPhysicsBlockChange");
    private static final Sym GET_COLLISION_SHAPE =
        Sym.of(SableSymbols.TABLE, "blockStateGetCollisionShape");
    private static final Sym IS_COLLISION_SHAPE_FULL_BLOCK =
        Sym.of(SableSymbols.TABLE, "blockStateIsCollisionShapeFullBlock");
    private static final Sym HOOK_MEMO_COLLISION_SHAPE =
        Sym.of(SableSymbols.TABLE, "hookMemoCollisionShape");
    private static final Sym HOOK_MEMO_FULL_BLOCK =
        Sym.of(SableSymbols.TABLE, "hookMemoIsCollisionShapeFullBlock");
    private static final Sym HOOK_ENTER_STEP = Sym.of(SableSymbols.TABLE, "hookEnterPhysicsStep");
    private static final Sym HOOK_EXIT_STEP = Sym.of(SableSymbols.TABLE, "hookExitPhysicsStep");
    private static final Sym HOOK_CONCURRENT_MAP = Sym.of(SableSymbols.TABLE, "hookConcurrentMap");
    private static final Sym HOOK_CONCURRENT_INDEX =
        Sym.of(SableSymbols.TABLE, "hookConcurrentIndex");
    private static final Sym HOOK_COPY_ON_WRITE_LIST =
        Sym.of(SableSymbols.TABLE, "hookCopyOnWriteList");
    private static final Sym HOOK_SNAPSHOT_FILTER =
        Sym.of(SableSymbols.TABLE, "hookSnapshotFilter");
    private static final Sym HOOK_DEFER_CONTRAPTION_ADD =
        Sym.of(SableSymbols.TABLE, "hookDeferContraptionAdd");
    private static final Sym HOOK_DEFER_CONTRAPTION_REMOVE =
        Sym.of(SableSymbols.TABLE, "hookDeferContraptionRemove");
    private static final Type KINEMATIC_CONTRAPTION =
        Type.getObjectType(SableHooks.KINEMATIC_CONTRAPTION.replace('.', '/'));
    private static final Sym HOOK_DEFER_IMPULSE = Sym.of(SableSymbols.TABLE, "hookDeferImpulse");
    private static final Sym HOOK_DEFER_LINEAR_AND_ANGULAR_IMPULSE =
        Sym.of(SableSymbols.TABLE, "hookDeferLinearAndAngularImpulse");
    private static final Sym HOOK_DEFER_VELOCITY_CHANGE =
        Sym.of(SableSymbols.TABLE, "hookDeferVelocityChange");
    private static final Sym HOOK_DEFER_TELEPORT = Sym.of(SableSymbols.TABLE, "hookDeferTeleport");
    private static final Sym HOOK_LEASE_REGIONS =
        Sym.of(SableSymbols.TABLE, "hookLeaseLinkedRegions");
    private static final Sym HOOK_UPDATE_LINKS = Sym.of(SableSymbols.TABLE, "hookUpdateLinks");
    private static final Sym HOOK_LEASE_MOVED_BLOCKS =
        Sym.of(SableSymbols.TABLE, "hookLeaseMovedBlocks");
    private static final Sym HOOK_NEW_PLOT_CHUNK = Sym.of(SableSymbols.TABLE, "hookNewPlotChunk");
    private static final Sym HOOK_SPLIT_SUB_LEVEL =
        Sym.of(SableSymbols.TABLE, "hookSplitSubLevel");
    private static final Sym HOOK_SAVED_LINEAR_VELOCITY =
        Sym.of(SableSymbols.TABLE, "hookSavedLinearVelocity");
    private static final Sym HOOK_SAVED_ANGULAR_VELOCITY =
        Sym.of(SableSymbols.TABLE, "hookSavedAngularVelocity");
    private static final Sym HOOK_SKIP_REMOVED = Sym.of(SableSymbols.TABLE, "hookSkipRemoved");
    private static final Sym HOOK_DEFER_WAKE_UP = Sym.of(SableSymbols.TABLE, "hookDeferWakeUp");
    private static final Type PIPELINE_BODY =
        Type.getObjectType(SableHooks.PIPELINE_BODY.replace('.', '/'));
    private static final Sym HOOK_LINEAR_VELOCITY =
        Sym.of(SableSymbols.TABLE, "hookLinearVelocity");
    private static final Sym HOOK_ANGULAR_VELOCITY =
        Sym.of(SableSymbols.TABLE, "hookAngularVelocity");
    private static final Sym BLOCKS_BETWEEN = Sym.of(SableSymbols.TABLE, "blocksBetween");
    private static final Sym HOOK_COLLISION_BLOCKS =
        Sym.of(SableSymbols.TABLE, "hookCollisionBlocks");
    private static final Sym HOOK_ADD_OBJECT = Sym.of(SableSymbols.TABLE, "hookAddObject");
    private static final Sym HOOK_REMOVE_OBJECT =
        Sym.of(SableSymbols.TABLE, "hookRemoveObject");
    private static final Sym HOOK_CONCURRENT_SET =
        Sym.of(SableSymbols.TABLE, "hookConcurrentSet");
    private static final Sym HOOK_SKIP_UNSEEN_CHANGE =
        Sym.of(SableSymbols.TABLE, "hookSkipUnseenChange");
    private static final Sym HOOK_HANDLE_ADDED = Sym.of(SableSymbols.TABLE, "hookHandleAdded");
    private static final Sym HOOK_RECORD_VELOCITIES =
        Sym.of(SableSymbols.TABLE, "hookRecordVelocities");
    private static final Type MUTABLE_VECTOR = Type.getObjectType("org/joml/Vector3d");
    private static final Type VECTOR = Type.getObjectType("org/joml/Vector3dc");
    private static final Type QUATERNION = Type.getObjectType("org/joml/Quaterniondc");

    private static final List<ClassPatch> PATCHES = List.of(
        ClassPatch.builder("sable.level-accelerator.worker-chunk-reads")
            .mod(MOD_ID, VERSIONS)
            .target(LEVEL_ACCELERATOR)
            .describe("On region workers, chunks that are not loaded read as empty instead of "
                + "being loaded through the main thread.")
            // Match the Level.getChunk call, not the private method wrapping it, so renames
            // don't break the patch.
            .op(PatchOp.redirectCalls(MethodQuery.any(), List.of(LEVEL_GET_CHUNK), HOOK_GET_CHUNK,
                Expect.atLeast(1)))
            .build(),

        ClassPatch.builder("sable.level-accelerator.synchronized-cache")
            .mod(MOD_ID, VERSIONS)
            .target(LEVEL_ACCELERATOR)
            .describe("The single-chunk cache is read and written under the accelerator's lock, "
                + "so two threads cannot see each other's half-updated cache.")
            .op(PatchOp.synchronize(MethodQuery.named("getChunk").args(Type.INT_TYPE, Type.INT_TYPE),
                Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("clearCache").args(), Expect.exactly(1)))
            .build(),

        ClassPatch.builder(SERIALIZE_BLOCK_CHANGES)
            .mod(MOD_ID, VERSIONS)
            .target(PHYSICS_SYSTEM)
            .describe("Block changes reach the native physics engine one at a time, whichever "
                + "region thread made them, and never while it ticks: not during the step, and "
                + "not while it updates which chunks it tracks. Workers hand their changes over "
                + "rather than wait for the tick.")
            .op(PatchOp.synchronize(MethodQuery.named("handleBlockChange"), Expect.exactly(1)))
            // The ticket update and a worker's batch both check for a section and then add it to
            // the scene, so the whole tick holds the lock. Why workers hand over rather than wait
            // for it: SableHooks.enterPhysicsStep.
            .op(PatchOp.synchronizeBetween(MethodQuery.named("tick"),
                HOOK_ENTER_STEP, HOOK_EXIT_STEP, Expect.exactly(1)))
            // Re-entered inside the tick to apply what the ticket update, block-entity actors and
            // workers handed over or postponed, before the step.
            .op(PatchOp.synchronizeBetween(MethodQuery.named("tickPipelinePhysics"),
                HOOK_ENTER_STEP, HOOK_EXIT_STEP, Expect.exactly(1)))
            .build(),

        // Also how workers hand their changes over while the tick holds the lock above, so
        // parallel ticking requires it (SableModule.requiredForParallel).
        ClassPatch.builder(BATCH_PHYSICS_UPDATES)
            .mod(MOD_ID, VERSIONS)
            .target(COMMON_EVENTS)
            .describe("Region workers hand their block changes to the physics system in "
                + "batches, taking its lock once per batch instead of once per block.")
            .op(PatchOp.redirectModCalls(MethodQuery.named("handleBlockChange"), PHYSICS_SYSTEM,
                "handleBlockChange", HOOK_PHYSICS_BLOCK_CHANGE, Expect.exactly(1)))
            .build(),

        ClassPatch.builder("sable.rapier-pipeline.worker-neighbor-reads")
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Neighbour reads while updating colliders do not load chunks on region "
                + "workers.")
            .op(PatchOp.redirectCalls(MethodQuery.named("handleBlockChange"),
                List.of(SERVER_LEVEL_GET_BLOCK_STATE, LEVEL_GET_BLOCK_STATE), HOOK_GET_BLOCK_STATE,
                Expect.atLeast(1)))
            .build(),

        // Scene chunks are added and removed by the ticket update (under the system's lock) and
        // by plots loading on the main thread (outside it), while a worker's batch changes blocks
        // in the same scene. Nothing in these methods waits for a region: neighbour reads don't
        // load (SableHooks.mayLoadChunks), and the voxel memo doesn't read the level
        // (sable.voxel-memo.*).
        ClassPatch.builder("sable.rapier-pipeline.serialize-scene-chunks")
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Chunks are added to and removed from the native physics scene one at a "
                + "time with block changes, whichever thread makes them.")
            .op(PatchOp.synchronize(MethodQuery.named("handleBlockChange"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("handleChunkSectionAddition"),
                Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("handleChunkSectionRemoval"),
                Expect.exactly(1)))
            .build(),

        // These global memo maps are read before the physics system's lock is taken; concurrent
        // block changes corrupt them (AIOOBE in Reference2BooleanOpenHashMap).
        ClassPatch.builder("sable.voxel-neighborhood.synchronized-memo")
            .mod(MOD_ID, VERSIONS)
            .target(VOXEL_NEIGHBORHOOD)
            .describe("The shared solid and full-block caches are read and filled under one "
                + "lock, so concurrent block changes cannot corrupt them.")
            .op(PatchOp.synchronize(MethodQuery.named("isSolid"), Expect.exactly(1)))
            .op(PatchOp.synchronize(MethodQuery.named("isFullBlock"), Expect.exactly(1)))
            .build(),

        // See SableHooks.memoCollisionShape.
        ClassPatch.builder("sable.voxel-memo.solid-without-level")
            .mod(MOD_ID, VERSIONS)
            .target(VOXEL_SOLID_MEMO)
            .describe("The solid-block memo computes each block state's shape without reading "
                + "the world, so filling it never loads a chunk or waits for a region.")
            // Since 2.0.4 the call is in apply; before, in the lambda apply passes to
            // computeIfAbsent.
            .op(PatchOp.redirectCalls(MethodQuery.any().includingSynthetic(),
                List.of(GET_COLLISION_SHAPE), HOOK_MEMO_COLLISION_SHAPE, Expect.exactly(1)))
            .build(),

        ClassPatch.builder("sable.voxel-memo.full-block-without-level")
            .mod(MOD_ID, VERSIONS)
            .target(VOXEL_FULL_BLOCK_MEMO)
            .describe("The full-block memo computes each block state's shape without reading "
                + "the world, so filling it never loads a chunk or waits for a region.")
            .op(PatchOp.redirectCalls(MethodQuery.any().includingSynthetic(),
                List.of(IS_COLLISION_SHAPE_FULL_BLOCK), HOOK_MEMO_FULL_BLOCK, Expect.exactly(1)))
            .build(),

        // See SableHooks.concurrentMap.
        ClassPatch.builder("sable.physics-tickets.concurrent-map")
            .mod(MOD_ID, VERSIONS)
            .target(TICKET_MANAGER)
            .describe("The map of physics chunk tickets is safe for the main thread's ticket "
                + "update and region workers' block changes at once.")
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"),
                "it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap", HOOK_CONCURRENT_MAP,
                Expect.exactly(1)))
            .build(),

        ClassPatch.builder("sable.sub-level-container.snapshot-reads")
            .mod(MOD_ID, VERSIONS)
            .target(SUB_LEVEL_CONTAINER)
            .describe("Region workers look sub-levels up from a snapshot or a concurrent index, "
                + "so the main thread adding or removing one cannot break the lookup.")
            // The sub-level and observer lists: ObjectArrayLists before 2.0.0.
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"),
                List.of("it.unimi.dsi.fastutil.objects.ReferenceArrayList",
                    "it.unimi.dsi.fastutil.objects.ObjectArrayList"),
                HOOK_COPY_ON_WRITE_LIST, Expect.exactly(2)))
            // The index by id: a HashMap before 2.0.0. An open-addressing map read during a
            // rehash can return another key's sub-level.
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"),
                List.of("it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap",
                    "java.util.HashMap"),
                HOOK_CONCURRENT_INDEX, Expect.exactly(1)))
            // The filter iterator is built in a lambda body.
            .op(PatchOp.redirectConstructions(MethodQuery.any().includingSynthetic(),
                "dev.ryanhcode.sable.util.iterator.ListBackedFilterIterator", HOOK_SNAPSHOT_FILTER,
                Expect.atLeast(1)))
            .build(),

        // See SableHooks.deferContraptionAdd.
        ClassPatch.builder("sable.rapier-pipeline.main-thread-contraptions")
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Contraptions join and leave the physics scene on the main thread, between "
                + "region ticks.")
            .op(PatchOp.guard(MethodQuery.named("add").args(KINEMATIC_CONTRAPTION),
                HOOK_DEFER_CONTRAPTION_ADD, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("remove").args(KINEMATIC_CONTRAPTION),
                HOOK_DEFER_CONTRAPTION_REMOVE, Expect.exactly(1)))
            .build(),

        // See SableHooks.deferImpulse.
        ClassPatch.builder(WORKER_BODY_CHANGES)
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Impulses, velocity changes, teleports and wake-ups a region thread gives a "
                + "sub-level reach the physics engine with the thread's batch, never while the "
                + "main thread steps it.")
            .op(PatchOp.guard(MethodQuery.named("applyImpulse")
                    .args(PIPELINE_BODY, VECTOR, VECTOR),
                HOOK_DEFER_IMPULSE, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("applyLinearAndAngularImpulse")
                    .args(PIPELINE_BODY, VECTOR, VECTOR, Type.BOOLEAN_TYPE),
                HOOK_DEFER_LINEAR_AND_ANGULAR_IMPULSE, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("addLinearAndAngularVelocity")
                    .args(PIPELINE_BODY, VECTOR, VECTOR),
                HOOK_DEFER_VELOCITY_CHANGE, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("teleport").args(PIPELINE_BODY, VECTOR, QUATERNION),
                HOOK_DEFER_TELEPORT, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("wakeUp").args(PIPELINE_BODY),
                HOOK_DEFER_WAKE_UP, Expect.exactly(1)))
            .build(),

        // See SableVelocities.
        ClassPatch.builder(WORKER_VELOCITIES)
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Regions read the velocities that sub-levels had after the last physics "
                + "tick, without entering the physics engine.")
            .op(PatchOp.guard(MethodQuery.named("getLinearVelocity")
                    .args(PIPELINE_BODY, MUTABLE_VECTOR),
                HOOK_LINEAR_VELOCITY, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("getAngularVelocity")
                    .args(PIPELINE_BODY, MUTABLE_VECTOR),
                HOOK_ANGULAR_VELOCITY, Expect.exactly(1)))
            .build(),

        ClassPatch.builder(SERIALIZE_NATIVE_CALLS)
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_NATIVES)
            .describe("One thread at a time is in the physics library. Before Sable 2.0 it has no "
                + "lock of its own, and since then two of its calls can block each other.")
            .op(SableNativeCalls.OP)
            .build(),

        // See SableHooks.leaseLinkedRegions and updateLinks. The lock has no other user.
        ClassPatch.builder(LEASE_REGIONS)
            .mod(MOD_ID, VERSIONS)
            .target(SERVER_CONTAINER)
            .describe("Before sub-levels move and tick, the main thread waits for the regions "
                + "they are in. Then it joins the regions they are in now.")
            .op(PatchOp.synchronizeBetween(MethodQuery.named("tick").args(), HOOK_LEASE_REGIONS,
                HOOK_UPDATE_LINKS, Expect.exactly(1)))
            .build(),

        // See SableHooks.recordVelocities.
        ClassPatch.builder(RECORD_VELOCITIES)
            .mod(MOD_ID, VERSIONS)
            .target(SERVER_CONTAINER)
            .describe("After the physics tick, the main thread records the velocities of "
                + "sub-levels for the regions.")
            .op(PatchOp.callOnReturn(MethodQuery.named("tick").args(), HOOK_RECORD_VELOCITIES,
                Expect.exactly(1)))
            .build(),

        // See SableHooks.handleAdded.
        ClassPatch.builder(LEASE_FOR_HANDLES)
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Once a level has a constraint, rope or box, the main thread waits for all "
                + "of its regions before the physics tick.")
            .op(PatchOp.callOnEntry(MethodQuery.named("addConstraint"), HOOK_HANDLE_ADDED,
                Expect.exactly(1)))
            .op(PatchOp.callOnEntry(MethodQuery.named("addRope"), HOOK_HANDLE_ADDED,
                Expect.exactly(1)))
            .op(PatchOp.callOnEntry(MethodQuery.named("addBox"), HOOK_HANDLE_ADDED,
                Expect.exactly(1)))
            .build(),

        // See SableHooks.addObject.
        ClassPatch.builder("sable.physics-system.worker-objects")
            .mod(MOD_ID, VERSIONS)
            .target(PHYSICS_SYSTEM)
            .describe("Regions can add and remove ropes, boxes and similar objects while others "
                + "change blocks.")
            // Since 2.0.2 also the set of those to wake, which is used under the lock anyway.
            .op(PatchOp.redirectConstructions(MethodQuery.named("<init>"),
                List.of("it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet",
                    "it.unimi.dsi.fastutil.objects.ObjectOpenHashSet"),
                HOOK_CONCURRENT_SET, Expect.atLeast(1)))
            .op(PatchOp.guard(MethodQuery.named("addObject"), HOOK_ADD_OBJECT, Expect.exactly(1)))
            .op(PatchOp.guard(MethodQuery.named("removeObject"), HOOK_REMOVE_OBJECT,
                Expect.exactly(1)))
            .build(),

        // See SableHooks.leaseMovedBlocks.
        ClassPatch.builder("sable.assembly-helper.lease-regions")
            .mod(MOD_ID, VERSIONS)
            .target(ASSEMBLY_HELPER)
            .describe("Before blocks move into a sub-level or back, the main thread waits for "
                + "the regions they are in.")
            .op(PatchOp.guard(MethodQuery.named("moveBlocks"), HOOK_LEASE_MOVED_BLOCKS,
                Expect.exactly(1)))
            .build(),

        // See SableHooks.newPlotChunk.
        ClassPatch.builder("sable.level-plot.main-thread-chunks")
            .mod(MOD_ID, VERSIONS)
            .target(LEVEL_PLOT)
            .describe("When a region places a block at the edge of a plot, the main thread adds "
                + "the chunk beside it.")
            .op(PatchOp.redirectModCalls(MethodQuery.named("expandIfNecessary"), LEVEL_PLOT,
                "newEmptyChunk", HOOK_NEW_PLOT_CHUNK, Expect.exactly(1)))
            .build(),

        // See SableHooks.splitSubLevel.
        ClassPatch.builder("sable.sub-level.split-of-removed")
            .mod(MOD_ID, VERSIONS)
            .target(SERVER_SUB_LEVEL)
            .describe("A sub-level that loses its last block while Sable splits it does not crash "
                + "the server.")
            .op(PatchOp.redirectModCalls(MethodQuery.named("tick"), HEAT_MAP, "tick",
                HOOK_SPLIT_SUB_LEVEL, Expect.exactly(1)))
            .build(),

        // See SableHooks.savedLinearVelocity.
        ClassPatch.builder("sable.serializer.save-of-removed")
            .mod(MOD_ID, VERSIONS)
            .target(SUB_LEVEL_SERIALIZER)
            .describe("A save right after a sub-level lost its last block does not fail.")
            .op(PatchOp.redirectModCalls(MethodQuery.named("serialize"), BODY_HANDLE,
                "getLinearVelocity", HOOK_SAVED_LINEAR_VELOCITY, Expect.exactly(1)))
            .op(PatchOp.redirectModCalls(MethodQuery.named("serialize"), BODY_HANDLE,
                "getAngularVelocity", HOOK_SAVED_ANGULAR_VELOCITY, Expect.exactly(1)))
            .build(),

        // See SableHooks.skipRemoved.
        ClassPatch.builder("sable.physics-system.skip-removed-sub-levels")
            .mod(MOD_ID, VERSIONS)
            .target(PHYSICS_SYSTEM)
            .describe("Block changes a region hands over do not reach a sub-level that lost its "
                + "last block meanwhile.")
            .op(PatchOp.guard(MethodQuery.named("updateMassDataFromBlockChange"),
                HOOK_SKIP_REMOVED, Expect.exactly(1)))
            .build(),

        // See SableHooks.skipUnseenChange.
        ClassPatch.builder("sable.rapier-pipeline.skip-unseen-changes")
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Block changes that make no difference to physics, such as most redstone, "
                + "are not worked out again.")
            .op(PatchOp.guard(MethodQuery.named("handleBlockChange"), HOOK_SKIP_UNSEEN_CHANGE,
                Expect.exactly(1)))
            .build(),

        // See SableHooks.poseBuffer.
        ClassPatch.builder("sable.rapier-pipeline.worker-pose-buffer")
            .mod(MOD_ID, VERSIONS)
            .target(RAPIER_PIPELINE)
            .describe("Regions that read poses and velocities at once each use a buffer of their "
                + "own.")
            .op(SablePoseBuffer.OP)
            .build(),

        // One memo and one scratch matrix for all levels.
        ClassPatch.builder("sable.mass-tracker.synchronized-inertia")
            .mod(MOD_ID, VERSIONS)
            .target(MASS_TRACKER)
            .describe("Block inertia is added up one block at a time, since all sub-levels share "
                + "the matrix it is worked out in.")
            .op(PatchOp.synchronize(MethodQuery.named("addBlockInertia"), Expect.exactly(1)))
            .build(),

        ClassPatch.builder("sable.mass-tracker.center-of-mass-memo")
            .mod(MOD_ID, VERSIONS)
            .target(CENTER_OF_MASS_MEMO)
            .describe("The center of mass memo is read and filled under one lock, and computes "
                + "each block state's shape without reading the world.")
            .op(PatchOp.synchronize(MethodQuery.named("apply"), Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.any().includingSynthetic(),
                List.of(GET_COLLISION_SHAPE), HOOK_MEMO_COLLISION_SHAPE, Expect.exactly(1)))
            .op(PatchOp.redirectCalls(MethodQuery.any().includingSynthetic(),
                List.of(IS_COLLISION_SHAPE_FULL_BLOCK), HOOK_MEMO_FULL_BLOCK, Expect.exactly(1)))
            .build(),

        // A Create contraption adds up its floating blocks when it first ticks, on a worker.
        ClassPatch.builder("sable.floating-blocks.worker-scratch")
            .mod(MOD_ID, VERSIONS)
            .target(FLOATING_BLOCKS)
            .describe("Regions that work out the lift of floating blocks at once each use a "
                + "matrix and a vector of their own.")
            .op(SableFloatingScratch.OP)
            .build(),

        // Not about threads: without it, a serial server stands still for minutes too.
        ClassPatch.builder("sable.entity-collision.limit-to-blocks")
            .mod(MOD_ID, VERSIONS)
            .target(ENTITY_COLLISION)
            .describe("An entity on a sub-level that has jumped far away is checked against the "
                + "sub-level's blocks only, not all the air on the way.")
            .op(SableCollisionBox.limit(BLOCKS_BETWEEN, HOOK_COLLISION_BLOCKS))
            .build()
    );

    private SablePatches() {
    }

    public static List<ClassPatch> all() {
        return PATCHES;
    }
}
