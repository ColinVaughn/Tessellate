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
 * Audited against every Sable release, 1.0.4 to 2.0.6, by the {@code compatAudit} Gradle task;
 * rerun it when Sable changes these classes. In game, a patch that no longer fits is skipped and
 * reported.
 */
public final class SablePatches {

    public static final String MOD_ID = "sable";
    /** Versions every patch here was audited against. Widen after a passing audit. */
    public static final String VERSIONS = "[1.0.4,2.0.6]";
    // The patches SableModule.requiredForParallel() requires.
    public static final String BATCH_PHYSICS_UPDATES = "sable.common-events.batch-physics-updates";
    public static final String SERIALIZE_BLOCK_CHANGES =
        "sable.physics-system.serialize-block-changes";
    public static final String WORKER_BODY_CHANGES = "sable.rapier-pipeline.worker-body-changes";

    public static final String LEVEL_ACCELERATOR = "dev.ryanhcode.sable.util.LevelAccelerator";
    public static final String PHYSICS_SYSTEM =
        "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem";
    public static final String RAPIER_PIPELINE =
        "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline";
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
    private static final Sym HOOK_DEFER_WAKE_UP = Sym.of(SableSymbols.TABLE, "hookDeferWakeUp");
    private static final Type PIPELINE_BODY =
        Type.getObjectType(SableHooks.PIPELINE_BODY.replace('.', '/'));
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
            .build()
    );

    private SablePatches() {
    }

    public static List<ClassPatch> all() {
        return PATCHES;
    }
}
