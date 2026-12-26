package org.texboobcat.tessellate.compat.sable;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.CompatModuleContract;
import org.texboobcat.tessellate.compat.patch.CompatPatchPlugin;
import org.texboobcat.tessellate.compat.patch.MemberRef;
import org.texboobcat.tessellate.compat.patch.PatchRegistry;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.IsolatedLoader;
import org.texboobcat.tessellate.compat.patch.SymbolTable;
import org.texboobcat.tessellate.compat.patch.VersionRange;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.annotation;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.names;
import static org.texboobcat.tessellate.compat.patch.CompatModuleContract.value;

/**
 * Snapshot of the Sable patch set and everything that has to agree with it: ids, targets,
 * versions, symbols, hooks, the anchor mixin and the mixin config. It also proves the patch
 * registry loads without touching Minecraft or Sable classes, as it must while Mixin is running.
 */
class SablePatchesContractTest {

    private static final String VERSIONS = "[1.0.4,2.0.7]";
    private static final String TABLE = "org.texboobcat.tessellate.compat.sable.SableSymbols";
    private static final String ANCHOR = "org.texboobcat.tessellate.compat.mixin.SableAnchorMixin";

    // id -> target, in registry order. Ids are user-facing (disable switch, reports): never change.
    private static final Map<String, String> SNAPSHOT = snapshot();

    private static Map<String, String> snapshot() {
        Map<String, String> patches = new LinkedHashMap<>();
        patches.put("sable.level-accelerator.worker-chunk-reads",
            "dev.ryanhcode.sable.util.LevelAccelerator");
        patches.put("sable.level-accelerator.synchronized-cache",
            "dev.ryanhcode.sable.util.LevelAccelerator");
        patches.put("sable.physics-system.serialize-block-changes",
            "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem");
        patches.put("sable.common-events.batch-physics-updates",
            "dev.ryanhcode.sable.SableCommonEvents");
        patches.put("sable.rapier-pipeline.worker-neighbor-reads",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.rapier-pipeline.serialize-scene-chunks",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.voxel-neighborhood.synchronized-memo",
            "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState");
        patches.put("sable.voxel-memo.solid-without-level",
            "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$1");
        patches.put("sable.voxel-memo.full-block-without-level",
            "dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$2");
        patches.put("sable.physics-tickets.concurrent-map",
            "dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager");
        patches.put("sable.sub-level-container.snapshot-reads",
            "dev.ryanhcode.sable.api.sublevel.SubLevelContainer");
        patches.put("sable.rapier-pipeline.main-thread-contraptions",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.rapier-pipeline.worker-body-changes",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.rapier-pipeline.worker-velocities",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.rapier-natives.serialize-calls",
            "dev.ryanhcode.sable.physics.impl.rapier.Rapier3D");
        patches.put("sable.sub-level-container.lease-regions",
            "dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer");
        patches.put("sable.sub-level-container.record-velocities",
            "dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer");
        patches.put("sable.rapier-pipeline.lease-for-handles",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.physics-system.worker-objects",
            "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem");
        patches.put("sable.assembly-helper.lease-regions",
            "dev.ryanhcode.sable.api.SubLevelAssemblyHelper");
        patches.put("sable.level-plot.main-thread-chunks",
            "dev.ryanhcode.sable.sublevel.plot.LevelPlot");
        patches.put("sable.sub-level.split-of-removed",
            "dev.ryanhcode.sable.sublevel.ServerSubLevel");
        patches.put("sable.serializer.save-of-removed",
            "dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelSerializer");
        patches.put("sable.physics-system.skip-removed-sub-levels",
            "dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem");
        patches.put("sable.rapier-pipeline.skip-unseen-changes",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.rapier-pipeline.worker-pose-buffer",
            "dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline");
        patches.put("sable.mass-tracker.synchronized-inertia",
            "dev.ryanhcode.sable.api.physics.mass.MassTracker");
        patches.put("sable.mass-tracker.center-of-mass-memo",
            "dev.ryanhcode.sable.api.physics.mass.MassTracker$1");
        patches.put("sable.floating-blocks.worker-scratch",
            "dev.ryanhcode.sable.physics.floating_block.FloatingBlockData");
        patches.put("sable.entity-collision.limit-to-blocks",
            "dev.ryanhcode.sable.sublevel.entity_collision.SubLevelEntityCollision");
        return patches;
    }

    // ---- The registry ----

    @Test
    void theRegistryHoldsExactlyTheSnapshottedSablePatches() {
        List<ClassPatch> sable = PatchRegistry.all().stream()
            .filter(patch -> patch.modId().equals("sable")).toList();

        Map<String, String> actual = new LinkedHashMap<>();
        sable.forEach(patch -> actual.put(patch.id(), patch.target()));
        assertEquals(List.copyOf(SNAPSHOT.entrySet()), List.copyOf(actual.entrySet()));
        for (ClassPatch patch : sable) {
            assertEquals(VERSIONS, patch.versions().toString(), patch.id());
            assertFalse(patch.versions().isAny(), patch.id());
            assertFalse(patch.description().isBlank(), patch.id() + " needs a description");
        }
        assertEquals(sable, SablePatches.all(), "SablePatches lists the same patches, in order");
    }

    @Test
    void sableConstantsKeepTheirValues() {
        assertEquals("sable", SablePatches.MOD_ID);
        assertEquals(VERSIONS, SablePatches.VERSIONS);
        assertEquals("sable", SableCompat.MOD_ID);
        assertEquals("dev.ryanhcode.sable.util.LevelAccelerator", SablePatches.LEVEL_ACCELERATOR);
        assertEquals("dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem",
            SablePatches.PHYSICS_SYSTEM);
        assertEquals("dev.ryanhcode.sable.physics.impl.rapier.RapierPhysicsPipeline",
            SablePatches.RAPIER_PIPELINE);
        assertEquals("dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState",
            SablePatches.VOXEL_NEIGHBORHOOD);
        assertEquals("dev.ryanhcode.sable.SableCommonEvents", SablePatches.COMMON_EVENTS);
        assertEquals("dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$1",
            SablePatches.VOXEL_SOLID_MEMO);
        assertEquals("dev.ryanhcode.sable.physics.chunk.VoxelNeighborhoodState$2",
            SablePatches.VOXEL_FULL_BLOCK_MEMO);
        assertEquals("dev.ryanhcode.sable.sublevel.system.ticket.PhysicsChunkTicketManager",
            SablePatches.TICKET_MANAGER);
        assertEquals("dev.ryanhcode.sable.api.sublevel.SubLevelContainer",
            SablePatches.SUB_LEVEL_CONTAINER);
        assertEquals("sable.plot-chunks.worker-resolver", SableCompat.PLOT_RESOLVER_ID);
        assertEquals("sable.sub-levels.region-links", SableCompat.REGION_LINKS_ID);
        assertEquals("sable.sub-levels.carry-late-entities", SableCompat.CARRY_ID);
        assertEquals("dev.ryanhcode.sable.api.sublevel.SubLevelContainer",
            SablePlotChunks.CONTAINER);
    }

    @Test
    void patchIdsAreUniqueStableAndWellFormed() {
        List<String> ids = PatchRegistry.all().stream().map(ClassPatch::id).toList();

        assertEquals(ids.size(), new HashSet<>(ids).size(), "duplicate ids in " + ids);
        assertEquals(ids, PatchRegistry.all().stream().map(ClassPatch::id).toList());
        for (String id : ids) {
            assertTrue(id.matches("[a-z0-9_\\-]+(\\.[a-z0-9_\\-]+)+"), id);
            ClassPatch patch = PatchTestKit.patch(id);
            assertTrue(id.startsWith(patch.modId() + "."), id + " starts with its mod id");
        }
        assertFalse(ids.contains(SableCompat.PLOT_RESOLVER_ID),
            "the plot resolver is a runtime hook, not a bytecode patch");
        assertThrows(UnsupportedOperationException.class, () -> PatchRegistry.all().add(null));
    }

    // ---- What the patches resolve to ----

    @Test
    void sableSymbolsResolveToTheSameMembers() {
        String level = "net/minecraft/world/level/Level";
        String pos = "Lnet/minecraft/core/BlockPos;";
        String state = "Lnet/minecraft/world/level/block/state/BlockState;";
        String hooks = "org/texboobcat/tessellate/compat/sable/SableHooks";
        Map<String, MemberRef> expected = new LinkedHashMap<>();
        expected.put("levelGetChunk", new MemberRef(Opcodes.INVOKEVIRTUAL, level, "getChunk",
            "(II)Lnet/minecraft/world/level/chunk/LevelChunk;", false));
        expected.put("serverLevelGetBlockState", new MemberRef(Opcodes.INVOKEVIRTUAL,
            "net/minecraft/server/level/ServerLevel", "getBlockState", "(" + pos + ")" + state,
            false));
        expected.put("levelGetBlockState", new MemberRef(Opcodes.INVOKEVIRTUAL, level,
            "getBlockState", "(" + pos + ")" + state, false));
        String blockState = "net/minecraft/world/level/block/state/BlockState";
        String shapeQuery = "(Lnet/minecraft/world/level/BlockGetter;" + pos + ")";
        String shape = "Lnet/minecraft/world/phys/shapes/VoxelShape;";
        expected.put("blockStateGetCollisionShape", new MemberRef(Opcodes.INVOKEVIRTUAL,
            blockState, "getCollisionShape", shapeQuery + shape, false));
        expected.put("blockStateIsCollisionShapeFullBlock", new MemberRef(Opcodes.INVOKEVIRTUAL,
            blockState, "isCollisionShapeFullBlock", shapeQuery + "Z", false));
        expected.put("hookGetChunk", new MemberRef(Opcodes.INVOKESTATIC, hooks, "getChunk",
            "(L" + level + ";II)Lnet/minecraft/world/level/chunk/LevelChunk;", false));
        expected.put("hookGetBlockState", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "getBlockState", "(L" + level + ";" + pos + ")" + state, false));
        expected.put("hookPhysicsBlockChange", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "physicsBlockChange", "(Ljava/lang/Object;Lnet/minecraft/core/SectionPos;"
            + "Lnet/minecraft/world/level/chunk/LevelChunkSection;III" + state + state + ")V",
            false));
        String memoQuery = "(" + state + shapeQuery.substring(1);
        expected.put("hookMemoCollisionShape", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "memoCollisionShape", memoQuery + shape, false));
        expected.put("hookMemoIsCollisionShapeFullBlock", new MemberRef(Opcodes.INVOKESTATIC,
            hooks, "memoIsCollisionShapeFullBlock", memoQuery + "Z", false));
        expected.put("hookAddObject", new MemberRef(Opcodes.INVOKESTATIC, hooks, "addObject",
            "(Ljava/lang/Object;Ljava/lang/Object;)Z", false));
        expected.put("hookRemoveObject", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "removeObject", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false));
        expected.put("hookConcurrentSet", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "concurrentSet", "()Ljava/util/Set;", false));
        expected.put("hookSkipUnseenChange", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "skipUnseenChange", "(Ljava/lang/Object;Lnet/minecraft/core/SectionPos;"
            + "Lnet/minecraft/world/level/chunk/LevelChunkSection;III"
            + "Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/block/state/BlockState;)Z", false));
        expected.put("hookEnterPhysicsStep", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "enterPhysicsStep", "(Ljava/lang/Object;)V", false));
        expected.put("hookExitPhysicsStep", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "exitPhysicsStep", "(Ljava/lang/Object;)V", false));
        expected.put("hookConcurrentMap", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "concurrentMap", "()Ljava/util/Map;", false));
        expected.put("hookConcurrentIndex", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "concurrentIndex", "()Ljava/util/Map;", false));
        expected.put("hookCopyOnWriteList", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "copyOnWriteList", "()Ljava/util/List;", false));
        expected.put("hookSnapshotFilter", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "snapshotFilter",
            "(Ljava/util/function/Predicate;Ljava/util/List;)Ljava/util/Iterator;", false));
        expected.put("hookDeferContraptionAdd", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferContraptionAdd", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false));
        expected.put("hookDeferContraptionRemove", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferContraptionRemove", "(Ljava/lang/Object;Ljava/lang/Object;)Z", false));
        String vector = "Lorg/joml/Vector3dc;";
        String body = "(Ljava/lang/Object;Ljava/lang/Object;";
        expected.put("hookDeferImpulse", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferImpulse", body + vector + vector + ")Z", false));
        expected.put("hookDeferLinearAndAngularImpulse", new MemberRef(Opcodes.INVOKESTATIC,
            hooks, "deferLinearAndAngularImpulse", body + vector + vector + "Z)Z", false));
        expected.put("hookDeferVelocityChange", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferVelocityChange", body + vector + vector + ")Z", false));
        expected.put("hookDeferTeleport", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferTeleport", body + vector + "Lorg/joml/Quaterniondc;)Z", false));
        expected.put("hookDeferWakeUp", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "deferWakeUp", body + ")Z", false));

        expected.put("hookHandleAdded", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "handleAdded", "(Ljava/lang/Object;)V", false));
        expected.put("hookRecordVelocities", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "recordVelocities", "(Ljava/lang/Object;)V", false));
        expected.put("hookLinearVelocity", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "linearVelocity", body + "Lorg/joml/Vector3d;)Z", false));
        expected.put("hookAngularVelocity", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "angularVelocity", body + "Lorg/joml/Vector3d;)Z", false));
        expected.put("hookLeaseLinkedRegions", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "leaseLinkedRegions", "(Ljava/lang/Object;)V", false));
        expected.put("hookUpdateLinks", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "updateLinks", "(Ljava/lang/Object;)V", false));
        expected.put("hookLeaseMovedBlocks", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "leaseMovedBlocks", "(Lnet/minecraft/server/level/ServerLevel;Ljava/lang/Object;"
            + "Ljava/lang/Iterable;)Z", false));
        expected.put("hookNewPlotChunk", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "newPlotChunk", "(Ljava/lang/Object;Lnet/minecraft/world/level/ChunkPos;)V", false));
        expected.put("hookSplitSubLevel", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "splitSubLevel", "(Ljava/lang/Object;)V", false));
        String velocity = "(Ljava/lang/Object;Lorg/joml/Vector3d;)Lorg/joml/Vector3d;";
        expected.put("hookSavedLinearVelocity", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "savedLinearVelocity", velocity, false));
        expected.put("hookSavedAngularVelocity", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "savedAngularVelocity", velocity, false));
        expected.put("hookSkipRemoved", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "skipRemoved", body + pos + state + state + "Z)Z", false));

        expected.put("blocksBetween", new MemberRef(Opcodes.INVOKESTATIC,
            "net/minecraft/core/BlockPos", "betweenClosed", "(Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/core/BlockPos;)Ljava/lang/Iterable;", false));
        expected.put("hookCollisionBlocks", new MemberRef(Opcodes.INVOKESTATIC, hooks,
            "collisionBlocks", "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;"
            + "Ljava/lang/Object;)Ljava/lang/Iterable;", false));
        assertEquals(expected, SymbolTable.of(TABLE).all());
    }

    @Test
    void sableHooksKeepTheirPublicSignatures() throws IOException {
        ClassNode hooks = CompatModuleContract.readClass(SableHooks.class.getName());
        Set<String> publicStatic = new TreeSet<>();
        for (MethodNode method : hooks.methods) {
            if ((method.access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC))
                == (Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC)) {
                publicStatic.add(method.name + method.desc);
            }
        }
        String state = "Lnet/minecraft/world/level/block/state/BlockState;";

        assertEquals(new TreeSet<>(Set.of(
            "getChunk(Lnet/minecraft/world/level/Level;II)"
                + "Lnet/minecraft/world/level/chunk/LevelChunk;",
            "getBlockState(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;)" + state,
            "physicsBlockChange(Ljava/lang/Object;Lnet/minecraft/core/SectionPos;"
                + "Lnet/minecraft/world/level/chunk/LevelChunkSection;III" + state + state + ")V",
            "emptyChunk(Lnet/minecraft/server/level/ServerLevel;)"
                + "Lnet/minecraft/world/level/chunk/EmptyLevelChunk;",
            "memoCollisionShape(" + state + "Lnet/minecraft/world/level/BlockGetter;"
                + "Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            "memoIsCollisionShapeFullBlock(" + state + "Lnet/minecraft/world/level/BlockGetter;"
                + "Lnet/minecraft/core/BlockPos;)Z",
            "enterPhysicsStep(Ljava/lang/Object;)V",
            "exitPhysicsStep(Ljava/lang/Object;)V",
            "concurrentMap()Ljava/util/Map;",
            "concurrentIndex()Ljava/util/Map;",
            "copyOnWriteList()Ljava/util/List;",
            "snapshotFilter(Ljava/util/function/Predicate;Ljava/util/List;)Ljava/util/Iterator;",
            "deferContraptionAdd(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "deferContraptionRemove(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "deferImpulse(Ljava/lang/Object;Ljava/lang/Object;Lorg/joml/Vector3dc;"
                + "Lorg/joml/Vector3dc;)Z",
            "deferLinearAndAngularImpulse(Ljava/lang/Object;Ljava/lang/Object;"
                + "Lorg/joml/Vector3dc;Lorg/joml/Vector3dc;Z)Z",
            "deferVelocityChange(Ljava/lang/Object;Ljava/lang/Object;Lorg/joml/Vector3dc;"
                + "Lorg/joml/Vector3dc;)Z",
            "deferTeleport(Ljava/lang/Object;Ljava/lang/Object;Lorg/joml/Vector3dc;"
                + "Lorg/joml/Quaterniondc;)Z",
            "deferWakeUp(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "handleAdded(Ljava/lang/Object;)V",
            "recordVelocities(Ljava/lang/Object;)V",
            "linearVelocity(Ljava/lang/Object;Ljava/lang/Object;Lorg/joml/Vector3d;)Z",
            "angularVelocity(Ljava/lang/Object;Ljava/lang/Object;Lorg/joml/Vector3d;)Z",
            "leaseLinkedRegions(Ljava/lang/Object;)V",
            "updateLinks(Ljava/lang/Object;)V",
            "leaseMovedBlocks(Lnet/minecraft/server/level/ServerLevel;Ljava/lang/Object;"
                + "Ljava/lang/Iterable;)Z",
            "newPlotChunk(Ljava/lang/Object;Lnet/minecraft/world/level/ChunkPos;)V",
            "splitSubLevel(Ljava/lang/Object;)V",
            "savedLinearVelocity(Ljava/lang/Object;Lorg/joml/Vector3d;)Lorg/joml/Vector3d;",
            "savedAngularVelocity(Ljava/lang/Object;Lorg/joml/Vector3d;)Lorg/joml/Vector3d;",
            "skipRemoved(Ljava/lang/Object;Ljava/lang/Object;Lnet/minecraft/core/BlockPos;" + state
                + state + "Z)Z",
            "skipUnseenChange(Ljava/lang/Object;Lnet/minecraft/core/SectionPos;"
                + "Lnet/minecraft/world/level/chunk/LevelChunkSection;III" + state + state + ")Z",
            "addObject(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "removeObject(Ljava/lang/Object;Ljava/lang/Object;)Z",
            "concurrentSet()Ljava/util/Set;",
            "poseBuffer([D)[D",
            "collisionBlocks(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;"
                + "Ljava/lang/Object;)Ljava/lang/Iterable;",
            "scratchMatrix(Lorg/joml/Matrix3d;)Lorg/joml/Matrix3d;",
            "scratchVector(Lorg/joml/Vector3d;)Lorg/joml/Vector3d;",
            "scratchVectors(Ljava/lang/Object;)Ljava/lang/Object;")), publicStatic);
    }

    // ---- Version gating ----

    static Stream<String> supportedReleases() {
        List<String> releases = List.of("1.0.4", "1.0.5", "1.0.6", "1.1.1", "1.1.3", "1.2.1",
            "1.2.2", "2.0.0", "2.0.1", "2.0.2", "2.0.3", "2.0.4", "2.0.5", "2.0.6", "2.0.7");
        return releases.stream().flatMap(version -> Stream.of(version, version + "+mc1.21.1"));
    }

    @ParameterizedTest
    @MethodSource("supportedReleases")
    void everyAuditedSableReleaseIsInRange(String version) {
        assertTrue(VersionRange.parse(SablePatches.VERSIONS).contains(version), version);
        for (ClassPatch patch : SablePatches.all()) {
            assertTrue(patch.versions().contains(version), patch.id() + " " + version);
        }
    }

    static Stream<String> unsupportedReleases() {
        return Stream.of("1.0.3", "1.0.3+mc1.21.1", "1.0.4-beta", "2.0.8", "2.0.8+mc1.21.1",
            "2.1.0", "3.0.0", "2.0.8-beta",
            // <mc version>-<mod version>, as some Sable builds could be named.
            "1.21.1-2.0.6", "1.21.1-3.0.0");
    }

    @ParameterizedTest
    @MethodSource("unsupportedReleases")
    void unauditedSableReleasesAreOutOfRange(String version) {
        assertFalse(VersionRange.parse(SablePatches.VERSIONS).contains(version), version);
        for (ClassPatch patch : SablePatches.all()) {
            assertFalse(patch.versions().contains(version), patch.id() + " " + version);
        }
    }

    @Test
    void aPreReleaseOfTheTopVersionIsInRange() {
        // The upper bound is inclusive, so 2.0.7's pre-releases sort inside it.
        assertTrue(VersionRange.parse(SablePatches.VERSIONS).contains("2.0.7-beta.1"));
    }

    // ---- The anchor mixin and the mixin config ----

    @Test
    void theAnchorListsEveryPatchedClassForTheSameModAndVersions() throws IOException {
        ClassNode anchor = CompatModuleContract.readClass(ANCHOR);

        AnnotationNode compat = annotation(anchor, CompatModuleContract.COMPAT_MIXIN);
        assertNotNull(compat, "the anchor needs @CompatMixin");
        assertEquals(SablePatches.MOD_ID, value(compat, "mod"));
        assertEquals(SablePatches.VERSIONS, value(compat, "versions"));
        assertNotNull(annotation(anchor, CompatModuleContract.PSEUDO),
            "the anchor must be @Pseudo so a missing Sable class is not an error");
        AnnotationNode mixin = annotation(anchor, CompatModuleContract.MIXIN);
        assertNotNull(mixin);
        assertEquals(Boolean.FALSE, value(mixin, "remap"));
        assertEquals(null, value(mixin, "value"), "Sable classes are named, not class literals");

        Set<String> listed = new TreeSet<>();
        for (Object target : (List<?>) value(mixin, "targets")) {
            listed.add((String) target);
        }
        Set<String> patched = new TreeSet<>(SNAPSHOT.values());
        assertEquals(patched, listed, "anchor targets");
        for (ClassPatch patch : SablePatches.all()) {
            assertTrue(listed.contains(patch.target()), patch.id() + " target not anchored");
        }
        assertTrue(anchor.methods.stream().allMatch(method -> method.name.equals("<init>")),
            "the anchor adds nothing to Sable's classes");
    }

    @Test
    void theAnchorIsInTheCompatMixinConfig() throws IOException {
        JsonObject config = CompatModuleContract.readConfig();

        assertEquals(CompatPatchPlugin.class.getName(), config.get("plugin").getAsString());
        assertEquals("org.texboobcat.tessellate.compat.mixin", config.get("package").getAsString());
        // Not required: Mixin then drops a compat mixin it cannot apply, such as one whose @Shadow
        // is missing from some release, with a warning (CompatPatchPlugin records it as failed)
        // instead of throwing MixinApplyError, which would crash the game over another mod.
        assertFalse(config.get("required").getAsBoolean(), "required");
        assertEquals(0, config.getAsJsonObject("injectors").get("defaultRequire").getAsInt());
        List<String> common = names(config, "mixins");
        assertTrue(common.contains("SableAnchorMixin"), "mixins: " + common);
        assertEquals(ANCHOR, config.get("package").getAsString() + ".SableAnchorMixin");
        // Sable patches run on servers too, so the anchor must not be client-only.
        assertFalse(names(config, "client").contains("SableAnchorMixin"));
        assertFalse(names(config, "server").contains("SableAnchorMixin"));
    }

    @Test
    void bothLoadersLoadTheCompatMixinConfig() throws IOException {
        Path root = repositoryRoot();
        String fabric = Files.readString(root.resolve("fabric/src/main/templates/fabric.mod.json"));
        String neoforge = Files.readString(
            root.resolve("neoforge/src/main/templates/META-INF/neoforge.mods.toml"));

        assertTrue(fabric.contains("\"tessellate.compat.mixins.json\""), "fabric.mod.json");
        assertTrue(neoforge.contains("config = \"${mod_id}.compat.mixins.json\""),
            "neoforge.mods.toml");
    }

    // ---- Isolation: what the Mixin plugin loads ----

    private static final Predicate<String> GAME_OR_SABLE =
        name -> name.startsWith("net.minecraft.") || name.startsWith("dev.ryanhcode.");

    @Test
    void thePluginPathLoadsNoMinecraftOrSableClass() throws Throwable {
        // The hierarchy reads Minecraft's class files, as Mixin's does in game, loading none.
        IsolatedLoader loader = IsolatedLoader.tessellate(GAME_OR_SABLE)
            .withHierarchy(PatchTestKit.classpathHierarchy());

        Class<?> registry = loader.load(PatchRegistry.class.getName());
        assertNotSame(PatchRegistry.class, registry, "the registry must load in isolation");
        List<?> patches = (List<?>) PatchTestKit.invokeStatic(registry, "all");
        loader.load(CompatPatchPlugin.class.getName()).getDeclaredConstructor().newInstance();

        List<String> ids = new ArrayList<>();
        Map<String, ClassNode> standIns = SableStandIns.targets();
        for (Object patch : patches) {
            if (!((String) call(patch, "id")).startsWith("sable.")) {
                continue;
            }
            ids.add((String) call(patch, "id"));
            ClassNode target = standIns.get((String) call(patch, "target"));
            // Applying resolves symbols and hooks too, still without loading them.
            Object record = patch.getClass().getMethod("apply", ClassNode.class)
                .invoke(patch, target);
            assertEquals("APPLIED", String.valueOf(call(record, "status")), ids.getLast()
                + ": " + call(record, "detail"));
        }

        assertEquals(List.copyOf(SNAPSHOT.keySet()), ids);
        assertEquals(List.of(), loader.forbiddenLoads());
    }

    @Test
    void theIsolationCheckCatchesAGameClassLoad() {
        // Control for the test above: the hooks do refer to Minecraft classes.
        IsolatedLoader loader = IsolatedLoader.tessellate(GAME_OR_SABLE);

        assertThrows(Throwable.class, () -> loader.load(SableHooks.class.getName()));

        assertNotEquals(List.of(), loader.forbiddenLoads());
        assertTrue(loader.forbiddenLoads().stream().allMatch(GAME_OR_SABLE), "recorded: "
            + loader.forbiddenLoads());
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }

    private static Path repositoryRoot() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("settings.gradle"))) {
            dir = dir.getParent();
        }
        assertNotNull(dir, "repository root not found from " + Path.of("").toAbsolutePath());
        return dir;
    }
}
