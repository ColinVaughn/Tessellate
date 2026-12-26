package org.texboobcat.tessellate.compat.sable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Probe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.ACCELERATOR;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_CHANGE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_GETTER;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_POS;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_STATE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.CLEAR_CACHE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.EVENTS_HANDLE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.GET_BLOCK_STATE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.GET_CHUNK_II;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.GRAB_CHUNK_FAST;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.HANDLE_BLOCK_CHANGE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.HOOKS;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.IS_FULL_BLOCK;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.IS_SOLID;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.LEVEL;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.LEVEL_CHUNK;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.LEVEL_GET_CHUNK;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.PHYSICS_SYSTEM;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.PIPELINE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.RAPIER;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SECTION;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SECTION_ADDITION;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SECTION_REMOVAL;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SERVER_CONTAINER;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SERVER_LEVEL;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.TICK_PIPELINE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.VOXEL;

/**
 * Locks down exactly what each Sable patch does to a class shaped like Sable 2.0.6's: the
 * instructions and flags it changes, that it changes nothing else, that the result verifies,
 * loads and behaves as intended, and that it leaves a class it does not fit untouched.
 */
class SablePatchBytecodeTest {

    private static final String WORKER_CHUNK_READS = "sable.level-accelerator.worker-chunk-reads";
    private static final String SYNCHRONIZED_CACHE = "sable.level-accelerator.synchronized-cache";
    private static final String SERIALIZE_BLOCK_CHANGES =
        "sable.physics-system.serialize-block-changes";
    private static final String BATCH_PHYSICS_UPDATES =
        "sable.common-events.batch-physics-updates";
    private static final String NEIGHBOR_READS = "sable.rapier-pipeline.worker-neighbor-reads";
    private static final String SERIALIZE_SCENE_CHUNKS =
        "sable.rapier-pipeline.serialize-scene-chunks";
    private static final String SYNCHRONIZED_MEMO = "sable.voxel-neighborhood.synchronized-memo";
    private static final String TICK = "tick(L" + SableStandIns.CONTAINER + ";)V";
    private static final String SOLID_MEMO = "sable.voxel-memo.solid-without-level";
    private static final String FULL_BLOCK_MEMO = "sable.voxel-memo.full-block-without-level";
    private static final String CONCURRENT_TICKETS = "sable.physics-tickets.concurrent-map";
    private static final String SNAPSHOT_READS = "sable.sub-level-container.snapshot-reads";
    private static final String MAIN_THREAD_CONTRAPTIONS =
        "sable.rapier-pipeline.main-thread-contraptions";
    private static final String WORKER_BODY_CHANGES = "sable.rapier-pipeline.worker-body-changes";
    private static final String WORKER_POSE_BUFFER = "sable.rapier-pipeline.worker-pose-buffer";
    private static final String SKIP_REMOVED = "sable.physics-system.skip-removed-sub-levels";

    private static final String LEVEL_GET_CHUNK_CALL = PatchTestKit.callText(
        Opcodes.INVOKEVIRTUAL, LEVEL, "getChunk", LEVEL_GET_CHUNK, false);
    private static final String HOOK_GET_CHUNK_CALL = PatchTestKit.callText(
        Opcodes.INVOKESTATIC, HOOKS, "getChunk", "(L" + LEVEL + ";II)L" + LEVEL_CHUNK + ";", false);
    private static final String SYSTEM_BLOCK_CHANGE_CALL = PatchTestKit.callText(
        Opcodes.INVOKEVIRTUAL, PHYSICS_SYSTEM, "handleBlockChange", BLOCK_CHANGE, false);
    private static final String HOOK_BLOCK_CHANGE_CALL = PatchTestKit.callText(
        Opcodes.INVOKESTATIC, HOOKS, "physicsBlockChange",
        "(Ljava/lang/Object;" + BLOCK_CHANGE.substring(1), false);
    private static final String SERVER_LEVEL_GET_BLOCK_STATE_CALL = PatchTestKit.callText(
        Opcodes.INVOKEVIRTUAL, SERVER_LEVEL, "getBlockState", GET_BLOCK_STATE, false);
    private static final String LEVEL_GET_BLOCK_STATE_CALL = PatchTestKit.callText(
        Opcodes.INVOKEVIRTUAL, LEVEL, "getBlockState", GET_BLOCK_STATE, false);
    private static final String HOOK_GET_BLOCK_STATE_CALL = PatchTestKit.callText(
        Opcodes.INVOKESTATIC, HOOKS, "getBlockState",
        "(L" + LEVEL + ";L" + BLOCK_POS + ";)L" + BLOCK_STATE + ";", false);

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeEach
    void resetProbe() {
        Probe.reset();
        // The neighbour-read patch widens a ServerLevel receiver to Level. That takes a
        // hierarchy showing ServerLevel extends Level, as Mixin's does in game.
        this.hierarchy = PatchTestKit.useHierarchy(PatchTestKit.classpathHierarchy());
    }

    @AfterEach
    void restoreHierarchy() {
        PatchTestKit.useHierarchy(this.hierarchy);
    }

    // ---- sable.level-accelerator.worker-chunk-reads ----

    @Test
    void workerChunkReadsRedirectsBothLevelGetChunkCallsAndNothingElse() {
        ClassNode node = SableStandIns.accelerator();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(WORKER_CHUNK_READS).apply(node);

        PatchTestKit.assertApplied(record);
        assertEquals(2, record.changes().size(), record.changes().toString());
        assertTrue(record.changes().stream().allMatch(change -> change.contains("grabChunkFast")
            && change.contains("SableHooks.getChunk")), record.changes().toString());
        assertEquals(Map.of(GRAB_CHUNK_FAST, "code"), PatchTestKit.changedMethods(before, node));
        PatchTestKit.assertCallsReplaced(before, node, GRAB_CHUNK_FAST, LEVEL_GET_CHUNK_CALL,
            HOOK_GET_CHUNK_CALL, 2);
        for (MethodInsnNode call : PatchTestKit.calls(PatchTestKit.byKey(node, GRAB_CHUNK_FAST))) {
            assertFalse(call.itf);
        }
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void workerChunkReadsReachTheHookOnBothPaths() throws Throwable {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.apply1(WORKER_CHUNK_READS, node);
        Class<?> patched = SableStandIns.loader(node).load(ACCELERATOR);
        Object accelerator = PatchTestKit.construct(patched, (Object) null);

        // A null level reaches the hook, which makes the original call off a worker and so
        // throws from inside SableHooks.getChunk.
        for (long key : new long[] {0L, 7L}) {
            StackTraceElement top = npeTop(() -> PatchTestKit.invoke(patched, "grabChunkFast",
                accelerator, 1, 2, key));
            assertEquals(HOOKS.replace('/', '.'), top.getClassName());
            assertEquals("getChunk", top.getMethodName());
        }

        Class<?> original = SableStandIns.loader().load(ACCELERATOR);
        Object unpatched = PatchTestKit.construct(original, (Object) null);
        StackTraceElement top = npeTop(() -> PatchTestKit.invoke(original, "grabChunkFast",
            unpatched, 1, 2, 0L));
        assertEquals(SablePatches.LEVEL_ACCELERATOR, top.getClassName());
    }

    // ---- sable.level-accelerator.synchronized-cache ----

    @Test
    void synchronizedCacheLocksGetChunkIntIntAndClearCacheOnly() {
        ClassNode node = SableStandIns.accelerator();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(SYNCHRONIZED_CACHE).apply(node);

        PatchTestKit.assertApplied(record);
        // In the order of the patch's operations: getChunk first, then clearCache.
        assertEquals(2, record.changes().size(), record.changes().toString());
        assertTrue(record.changes().get(0).contains(GET_CHUNK_II), record.changes().toString());
        assertTrue(record.changes().get(1).contains(CLEAR_CACHE), record.changes().toString());
        PatchTestKit.assertOnlySynchronized(before, node, CLEAR_CACHE, GET_CHUNK_II);
        assertEquals(Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNCHRONIZED,
            PatchTestKit.byKey(node, CLEAR_CACHE).access);
        assertEquals(Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNCHRONIZED,
            PatchTestKit.byKey(node, GET_CHUNK_II).access);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void synchronizedCacheHoldsTheAcceleratorsMonitor() throws Throwable {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.apply1(SYNCHRONIZED_CACHE, node);
        Class<?> patched = SableStandIns.loader(node).load(ACCELERATOR);
        Object accelerator = PatchTestKit.construct(patched, (Object) null);

        PatchTestKit.invoke(patched, "clearCache", accelerator);
        // getChunk reports, then fails reading the null level; the lock was held when it ran.
        npeTop(() -> PatchTestKit.invoke(patched, "getChunk", accelerator, 3, 4));

        assertEquals(List.of("clearCache:true", "getChunk:true"), probed());
        assertFalse(Thread.holdsLock(accelerator), "the monitor is released on the way out");
    }

    // ---- sable.physics-system.serialize-block-changes ----

    @Test
    void serializeBlockChangesLocksHandleBlockChangeAndWrapsTheTickAndStep() {
        ClassNode node = SableStandIns.physicsSystem();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(SERIALIZE_BLOCK_CHANGES).apply(node);

        PatchTestKit.assertApplied(record);
        assertEquals(Map.of(TICK, "code", "tessellate$" + TICK, "added",
                TICK_PIPELINE, "code", "tessellate$" + TICK_PIPELINE, "added",
                HANDLE_BLOCK_CHANGE, "access 0x1 -> 0x21"),
            PatchTestKit.changedMethods(before, node));
        // The whole tick holds the lock too, so the ticket update and workers' ticket checks
        // never overlap; the step inside it enters again.
        MethodNode tickBody = PatchTestKit.byKey(node, "tessellate$" + TICK);
        assertEquals(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNCHRONIZED, tickBody.access);
        assertEquals(code(PatchTestKit.byKey(before, TICK)), code(tickBody));
        assertEquals(Opcodes.ACC_PUBLIC, PatchTestKit.byKey(node, TICK).access);
        assertEquals(Opcodes.ACC_PUBLIC | Opcodes.ACC_SYNCHRONIZED,
            PatchTestKit.byKey(node, HANDLE_BLOCK_CHANGE).access);
        MethodNode body = PatchTestKit.byKey(node, "tessellate$" + TICK_PIPELINE);
        assertEquals(Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNCHRONIZED, body.access);
        assertEquals(code(PatchTestKit.byKey(before, TICK_PIPELINE)), code(body));
        // The wrapper calls the hooks outside the monitor; exitPhysicsStep appears twice, once
        // on the normal return and once in the handler that runs it if the body throws.
        MethodNode wrapper = PatchTestKit.byKey(node, TICK_PIPELINE);
        assertEquals(Opcodes.ACC_PRIVATE, wrapper.access);
        assertEquals(List.of(
                PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "enterPhysicsStep",
                    "(Ljava/lang/Object;)V", false),
                PatchTestKit.callText(Opcodes.INVOKESPECIAL, PHYSICS_SYSTEM,
                    "tessellate$tickPipelinePhysics", "(L" + SERVER_CONTAINER + ";)V", false),
                PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "exitPhysicsStep",
                    "(Ljava/lang/Object;)V", false),
                PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "exitPhysicsStep",
                    "(Ljava/lang/Object;)V", false)),
            PatchTestKit.calls(wrapper).stream().map(call -> PatchTestKit.callText(
                call.getOpcode(), call.owner, call.name, call.desc, call.itf)).toList());
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void serializeBlockChangesHoldsTheSystemsMonitor() throws Throwable {
        ClassNode node = SableStandIns.physicsSystem();
        PatchTestKit.apply1(SERIALIZE_BLOCK_CHANGES, node);
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        Class<?> patched = loader.load(PHYSICS_SYSTEM);
        Object system = PatchTestKit.construct(patched, (Object) null);
        Object container = PatchTestKit.construct(loader.load(SERVER_CONTAINER));

        PatchTestKit.invoke(patched, "handleBlockChange", system, null, null, 1, 2, 3, null, null);
        PatchTestKit.invoke(patched, "tick", system, container);
        PatchTestKit.invoke(patched, "wakeUpObjectsAt", system, 0, 0, 0);

        // The ticket update too: it can load chunks, and a load on the main thread can wait for
        // a region, but the tick tells workers to hand their batches over first.
        assertEquals(List.of("handleBlockChange:true", "ticketUpdate:true",
            "tickPipelinePhysics:true", "wakeUpObjectsAt:false"), probed());
        assertEquals(List.of(1, 2, 3), Probe.hits().get(0).values());
    }

    // ---- sable.common-events.batch-physics-updates ----

    @Test
    void batchPhysicsUpdatesRedirectsOnlyThePhysicsSystemCall() {
        ClassNode node = SableStandIns.commonEvents();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(BATCH_PHYSICS_UPDATES).apply(node);

        PatchTestKit.assertApplied(record);
        assertEquals(1, record.changes().size(), record.changes().toString());
        assertTrue(record.changes().get(0).contains("SableHooks.physicsBlockChange"),
            record.changes().toString());
        assertEquals(Map.of(EVENTS_HANDLE, "code"), PatchTestKit.changedMethods(before, node));
        // The plot chunk holder's handleBlockChange has another owner and descriptor.
        PatchTestKit.assertCallsReplaced(before, node, EVENTS_HANDLE, SYSTEM_BLOCK_CHANGE_CALL,
            HOOK_BLOCK_CHANGE_CALL, 1);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void batchedBlockChangesReachTheSystemUnderItsLock() throws Throwable {
        ClassNode node = SableStandIns.commonEvents();
        PatchTestKit.apply1(BATCH_PHYSICS_UPDATES, node);
        // The system itself unpatched: the hook takes the lock even if that patch is off.
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        Object system = installSystem(loader);

        PatchTestKit.invoke(loader.load(SablePatches.COMMON_EVENTS), "handleBlockChange", null,
            null, null, 17, 70, 35, null, null);

        assertEquals(List.of("handleBlockChange:true"), probed());
        Probe.Hit hit = Probe.hits().get(0);
        assertEquals(List.of(1, 6, 3), hit.values());
        assertSame(Thread.currentThread(), hit.thread(), "off a worker the change is made at once");
        assertFalse(Thread.holdsLock(system));

        Probe.reset();
        PatchTestKit.StandInLoader unpatched = SableStandIns.loader();
        installSystem(unpatched);
        PatchTestKit.invoke(unpatched.load(SablePatches.COMMON_EVENTS), "handleBlockChange", null,
            null, null, 17, 70, 35, null, null);
        assertEquals(List.of("handleBlockChange:false"), probed(),
            "unpatched, Sable calls the system without its lock");
    }

    // A method's instructions, without the access line text() starts with.
    private static String code(MethodNode method) {
        String text = PatchTestKit.text(method);
        return text.substring(text.indexOf('\n') + 1);
    }

    // ---- sable.rapier-pipeline.worker-neighbor-reads ----

    @Test
    void neighborReadsRedirectsServerLevelGetBlockStateInHandleBlockChangeOnly() {
        ClassNode node = SableStandIns.rapierPipeline();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(NEIGHBOR_READS).apply(node);

        PatchTestKit.assertApplied(record);
        assertEquals(Map.of(HANDLE_BLOCK_CHANGE, "code"),
            PatchTestKit.changedMethods(before, node));
        PatchTestKit.assertCallsReplaced(before, node, HANDLE_BLOCK_CHANGE,
            SERVER_LEVEL_GET_BLOCK_STATE_CALL, HOOK_GET_BLOCK_STATE_CALL, 1);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void neighborReadsAlsoRedirectsLevelGetBlockState() {
        // Some builds call it through Level; both forms in one method are redirected.
        ClassNode node = SableStandIns.rapierPipeline();
        MethodNode handle = PatchTestKit.byKey(node, HANDLE_BLOCK_CHANGE);
        MethodInsnNode call = PatchTestKit.calls(handle).stream()
            .filter(insn -> insn.name.equals("getBlockState")).findFirst().orElseThrow();
        InsnList again = new InsnList();
        again.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 0));
        again.add(new org.objectweb.asm.tree.FieldInsnNode(Opcodes.GETFIELD, RAPIER, "level",
            "L" + SERVER_LEVEL + ";"));
        again.add(new org.objectweb.asm.tree.VarInsnNode(Opcodes.ALOAD, 8));
        again.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, LEVEL, "getBlockState",
            GET_BLOCK_STATE, false));
        again.add(new InsnNode(Opcodes.POP));
        handle.instructions.insert(call.getNext(), again);
        node = PatchTestKit.finish(node);
        ClassNode before = PatchTestKit.copy(node);

        PatchTestKit.assertApplied(PatchTestKit.patch(NEIGHBOR_READS).apply(node));

        List<String> was = PatchTestKit.text(PatchTestKit.byKey(before, HANDLE_BLOCK_CHANGE))
            .lines().map(String::strip).toList();
        List<String> now = PatchTestKit.text(PatchTestKit.byKey(node, HANDLE_BLOCK_CHANGE))
            .lines().map(String::strip).toList();
        assertEquals(1, was.stream().filter(SERVER_LEVEL_GET_BLOCK_STATE_CALL::equals).count());
        assertEquals(1, was.stream().filter(LEVEL_GET_BLOCK_STATE_CALL::equals).count());
        assertEquals(2, now.stream().filter(HOOK_GET_BLOCK_STATE_CALL::equals).count());
        assertEquals(0, now.stream().filter(line -> line.contains("getBlockState")
            && !line.equals(HOOK_GET_BLOCK_STATE_CALL)).count());
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void neighborReadsFailSafelyWhenTheHierarchyCannotBeRead() {
        // As in game if Mixin could not read ServerLevel: the patch is recorded as failed and the
        // class is left as it was, instead of a widened hook the JVM might reject at class load.
        PatchTestKit.useHierarchy((sub, sup) -> null);
        ClassNode node = SableStandIns.rapierPipeline();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(NEIGHBOR_READS).apply(node);

        PatchTestKit.assertFailed(record);
        assertTrue(record.detail().contains("the class hierarchy could not be read"),
            record.detail());
        PatchTestKit.assertUnchanged(before, node);
    }

    @Test
    void neighborReadsReachTheHook() throws Throwable {
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.apply1(NEIGHBOR_READS, node);
        Class<?> patched = SableStandIns.loader(node).load(RAPIER);
        Object pipeline = PatchTestKit.construct(patched, (Object) null);

        StackTraceElement top = npeTop(() -> PatchTestKit.invoke(patched, "handleBlockChange",
            pipeline, null, null, 1, 2, 3, null, null));

        assertEquals(HOOKS.replace('/', '.'), top.getClassName());
        assertEquals("getBlockState", top.getMethodName());
        Class<?> original = SableStandIns.loader().load(RAPIER);
        Object unpatched = PatchTestKit.construct(original, (Object) null);
        assertEquals(SablePatches.RAPIER_PIPELINE, npeTop(() -> PatchTestKit.invoke(original,
            "handleBlockChange", unpatched, null, null, 1, 2, 3, null, null)).getClassName());
    }

    // ---- sable.rapier-pipeline.serialize-scene-chunks ----

    @Test
    void serializeSceneChunksLocksEveryNativeSceneEditInThePipeline() {
        ClassNode node = SableStandIns.rapierPipeline();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(SERIALIZE_SCENE_CHUNKS).apply(node);

        PatchTestKit.assertApplied(record);
        PatchTestKit.assertOnlySynchronized(before, node, SECTION_ADDITION, SECTION_REMOVAL,
            HANDLE_BLOCK_CHANGE);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void serializeSceneChunksHoldsThePipelinesMonitor() throws Throwable {
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.apply1(SERIALIZE_SCENE_CHUNKS, node);
        Class<?> patched = SableStandIns.loader(node).load(RAPIER);
        Object pipeline = PatchTestKit.construct(patched, (Object) null);

        // After its probe the stand-in reads a block through its null level.
        assertThrows(NullPointerException.class, () -> PatchTestKit.invoke(patched,
            "handleChunkSectionAddition", pipeline, null, 1, 2, 3, true));
        PatchTestKit.invoke(patched, "handleChunkSectionRemoval", pipeline, 4, 5, 6);

        // The main thread's ticket update makes these calls while a worker's batch may be
        // changing blocks in the same scene; both hold the pipeline's monitor.
        assertEquals(List.of("handleChunkSectionAddition:true", "handleChunkSectionRemoval:true"),
            probed());
        assertEquals(List.of(4, 5, 6), Probe.hits().get(1).values());
    }

    // ---- sable.voxel-neighborhood.synchronized-memo ----

    @Test
    void synchronizedMemoLocksIsSolidAndIsFullBlockOnly() {
        ClassNode node = SableStandIns.voxelNeighborhood();
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.patch(SYNCHRONIZED_MEMO).apply(node);

        PatchTestKit.assertApplied(record);
        PatchTestKit.assertOnlySynchronized(before, node, IS_SOLID, IS_FULL_BLOCK);
        int expected = Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_SYNCHRONIZED;
        assertEquals(expected, PatchTestKit.byKey(node, IS_SOLID).access);
        assertEquals(expected, PatchTestKit.byKey(node, IS_FULL_BLOCK).access);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    @Test
    void synchronizedMemoHoldsTheClassMonitor() throws Throwable {
        ClassNode node = SableStandIns.voxelNeighborhood();
        PatchTestKit.apply1(SYNCHRONIZED_MEMO, node);
        Class<?> patched = SableStandIns.loader(node).load(VOXEL);

        assertEquals(true, PatchTestKit.invokeStatic(patched, "isSolid", null, null, null));
        assertEquals(true, PatchTestKit.invokeStatic(patched, "isFullBlock", null, null, null));
        assertEquals(false, PatchTestKit.invokeStatic(patched, "isLiquid", (Object) null));

        // Static synchronized methods lock the class, shared by every caller.
        assertEquals(List.of("isSolid:true", "isFullBlock:true", "isLiquid:false"), probed());
    }

    // ---- Every patch of a class together, as CompatPatchPlugin.postApply runs them ----

    static Stream<Arguments> targets() {
        return Stream.of(
            Arguments.of(SablePatches.LEVEL_ACCELERATOR,
                List.of(WORKER_CHUNK_READS, SYNCHRONIZED_CACHE),
                Map.of(CLEAR_CACHE, "access 0x1 -> 0x21", GET_CHUNK_II, "access 0x1 -> 0x21",
                    GRAB_CHUNK_FAST, "code")),
            Arguments.of(SablePatches.PHYSICS_SYSTEM,
                List.of(SERIALIZE_BLOCK_CHANGES, "sable.physics-system.worker-objects",
                    SKIP_REMOVED),
                Map.of(TICK, "code", "tessellate$" + TICK, "added",
                    TICK_PIPELINE, "code", "tessellate$" + TICK_PIPELINE, "added",
                    HANDLE_BLOCK_CHANGE, "access 0x1 -> 0x21",
                    SableStandIns.UPDATE_MASS, "code",
                    "<init>(L" + SERVER_LEVEL + ";)V", "code",
                    "addObject(L" + SableStandIns.PHYSICS_OBJECT + ";)V", "code",
                    "removeObject(L" + SableStandIns.PHYSICS_OBJECT + ";)V", "code")),
            Arguments.of(SablePatches.COMMON_EVENTS, List.of(BATCH_PHYSICS_UPDATES),
                Map.of(EVENTS_HANDLE, "code")),
            Arguments.of(SablePatches.RAPIER_PIPELINE,
                List.of(NEIGHBOR_READS, SERIALIZE_SCENE_CHUNKS, MAIN_THREAD_CONTRAPTIONS,
                    WORKER_BODY_CHANGES, SablePatches.WORKER_VELOCITIES,
                    SablePatches.LEASE_FOR_HANDLES,
                    "sable.rapier-pipeline.skip-unseen-changes", WORKER_POSE_BUFFER),
                Map.ofEntries(Map.entry(HANDLE_BLOCK_CHANGE, "access 0x1 -> 0x21"),
                    Map.entry(SECTION_ADDITION, "access 0x1 -> 0x21"),
                    Map.entry(SECTION_REMOVAL, "access 0x1 -> 0x21"),
                    Map.entry(SableStandIns.ADD_CONTRAPTION, "code"),
                    Map.entry(SableStandIns.REMOVE_CONTRAPTION, "code"),
                    Map.entry(SableStandIns.APPLY_IMPULSE, "code"),
                    Map.entry(SableStandIns.LINEAR_AND_ANGULAR_IMPULSE, "code"),
                    Map.entry(SableStandIns.ADD_VELOCITY, "code"),
                    Map.entry(SableStandIns.TELEPORT, "code"),
                    Map.entry(SableStandIns.WAKE_UP, "code"),
                    Map.entry("addConstraint()V", "code"),
                    Map.entry("addRope()V", "code"),
                    Map.entry("addBox()V", "code"),
                    Map.entry("getLinearVelocity" + SableStandIns.VELOCITY, "code"),
                    Map.entry("getAngularVelocity" + SableStandIns.VELOCITY, "code"),
                    Map.entry(SableStandIns.LINEAR_VELOCITY, "code"))),
            Arguments.of(SablePatches.RAPIER_NATIVES, List.of(SablePatches.SERIALIZE_NATIVE_CALLS),
                Map.of("tick(ID)V", "access 0x109 -> 0x129",
                    "createSubLevel(II[D)V", "access 0x109 -> 0x129",
                    "newVoxelCollider(DDDZ)I", "access 0x109 -> 0x129",
                    "dispose()V", "access 0x109 -> 0x129")),
            Arguments.of(SablePatches.VOXEL_NEIGHBORHOOD, List.of(SYNCHRONIZED_MEMO),
                Map.of(IS_SOLID, "access 0x9 -> 0x29", IS_FULL_BLOCK, "access 0x9 -> 0x29")),
            Arguments.of(SablePatches.VOXEL_SOLID_MEMO, List.of(SOLID_MEMO),
                Map.of(SableStandIns.MEMO_APPLY, "code")),
            Arguments.of(SablePatches.VOXEL_FULL_BLOCK_MEMO, List.of(FULL_BLOCK_MEMO),
                Map.of(SableStandIns.MEMO_APPLY, "code")),
            Arguments.of(SablePatches.TICKET_MANAGER, List.of(CONCURRENT_TICKETS),
                Map.of(SableStandIns.INIT, "code")),
            Arguments.of(SablePatches.SUB_LEVEL_CONTAINER,
                List.of(SNAPSHOT_READS),
                Map.of(SableStandIns.INIT, "code", SableStandIns.QUERY_LAMBDA, "code")),
            Arguments.of(SablePatches.SERVER_CONTAINER,
                List.of(SablePatches.LEASE_REGIONS, SablePatches.RECORD_VELOCITIES),
                Map.of(SableStandIns.CONTAINER_TICK, "code",
                    "tessellate$" + SableStandIns.CONTAINER_TICK, "added")),
            Arguments.of(SablePatches.ASSEMBLY_HELPER,
                List.of("sable.assembly-helper.lease-regions"),
                Map.of(SableStandIns.MOVE_BLOCKS, "code")),
            Arguments.of(SablePatches.SERVER_SUB_LEVEL,
                List.of("sable.sub-level.split-of-removed"), Map.of("tick()V", "code")),
            Arguments.of(SablePatches.SUB_LEVEL_SERIALIZER,
                List.of("sable.serializer.save-of-removed"), Map.of("serialize()V", "code")),
            Arguments.of(SablePatches.LEVEL_PLOT, List.of("sable.level-plot.main-thread-chunks"),
                Map.of(SableStandIns.EXPAND, "code")),
            Arguments.of(SablePatches.MASS_TRACKER,
                List.of("sable.mass-tracker.synchronized-inertia"),
                Map.of(SableStandIns.ADD_INERTIA, "access 0xa -> 0x2a")),
            Arguments.of(SablePatches.CENTER_OF_MASS_MEMO,
                List.of("sable.mass-tracker.center-of-mass-memo"),
                Map.of(SableStandIns.CENTER_OF_MASS_APPLY, "access 0x1 -> 0x21",
                    "lambda$apply$0(L" + BLOCK_STATE + ";L" + BLOCK_GETTER
                        + ";I)Ljava/lang/Object;", "code")),
            Arguments.of(SablePatches.FLOATING_BLOCKS,
                List.of("sable.floating-blocks.worker-scratch"), Map.of("addData()V", "code")),
            Arguments.of(SablePatches.ENTITY_COLLISION,
                List.of("sable.entity-collision.limit-to-blocks"),
                Map.of("collide(L" + SableStandIns.SUB_LEVEL + ";L" + BLOCK_POS + ";)V", "code")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("targets")
    void everyPatchForAClassAppliesTogetherInRegistryOrder(String target, List<String> ids,
                                                           Map<String, String> changes) {
        ClassNode node = SableStandIns.targets().get(target);
        ClassNode before = PatchTestKit.copy(node);

        List<PatchRecord> records = PatchTestKit.applyRegistered(target, node);

        assertEquals(ids, records.stream().map(PatchRecord::id).toList());
        records.forEach(PatchTestKit::assertApplied);
        records.forEach(record -> assertEquals(target, record.target()));
        assertEquals(changes, PatchTestKit.changedMethods(before, node));
        PatchTestKit.verify(node, SableStandIns.loader(node));
        SableStandIns.loader(node).load(node.name);

        ClassNode stepwise = PatchTestKit.copy(before);
        for (String id : ids) {
            PatchTestKit.apply1(id, stepwise);
        }
        assertArrayEquals(PatchTestKit.bytes(node), PatchTestKit.bytes(stepwise));
    }

    @Test
    void theAcceleratorPatchesDoNotDependOnOrder() {
        ClassNode forward = SableStandIns.accelerator();
        ClassNode backward = SableStandIns.accelerator();
        List<ClassPatch> patches = PatchTestKit.patchesFor(SablePatches.LEVEL_ACCELERATOR);
        assertEquals(2, patches.size(), "with one patch the order could not matter");

        PatchTestKit.applyAll(patches, forward).forEach(PatchTestKit::assertApplied);
        PatchTestKit.applyAll(patches.reversed(), backward).forEach(PatchTestKit::assertApplied);

        assertArrayEquals(PatchTestKit.bytes(forward), PatchTestKit.bytes(backward));
    }

    @Test
    void allAcceleratorPatchesTogetherLockAndReachTheHook() throws Throwable {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.applyRegistered(SablePatches.LEVEL_ACCELERATOR, node)
            .forEach(PatchTestKit::assertApplied);
        Class<?> patched = SableStandIns.loader(node).load(ACCELERATOR);
        Object accelerator = PatchTestKit.construct(patched, (Object) null);

        StackTraceElement top = npeTop(() -> PatchTestKit.invoke(patched, "getChunk",
            accelerator, 5, 6));

        assertEquals(HOOKS.replace('/', '.'), top.getClassName());
        assertEquals(List.of("getChunk:true"), probed());
    }

    @Test
    void oneFailingPatchDoesNotStopTheOtherForTheSameClass() {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.byKey(node, CLEAR_CACHE).name = "invalidateCache";
        node = PatchTestKit.finish(node);
        ClassNode before = PatchTestKit.copy(node);

        List<PatchRecord> records = PatchTestKit.applyRegistered(SablePatches.LEVEL_ACCELERATOR,
            node);

        PatchTestKit.assertApplied(records.get(0));
        PatchTestKit.assertFailed(records.get(1));
        assertEquals(Map.of(GRAB_CHUNK_FAST, "code"), PatchTestKit.changedMethods(before, node));
    }

    @Test
    void reapplyingIsHarmless() {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.applyRegistered(SablePatches.LEVEL_ACCELERATOR, node)
            .forEach(PatchTestKit::assertApplied);
        ClassNode once = PatchTestKit.copy(node);

        List<PatchRecord> again = PatchTestKit.applyRegistered(SablePatches.LEVEL_ACCELERATOR,
            node);

        // No Level.getChunk call is left to redirect; adding synchronized again is a no-op.
        PatchTestKit.assertFailed(again.get(0));
        PatchTestKit.assertApplied(again.get(1));
        PatchTestKit.assertUnchanged(once, node);
    }

    // ---- Shapes a patch must refuse, leaving the class byte for byte as it was ----

    static Stream<Arguments> unfit() {
        return Stream.of(
            unfit(WORKER_CHUNK_READS, "Level.getChunk called through ServerLevel", "found 0",
                node -> retargetCalls(node, GRAB_CHUNK_FAST, "getChunk", Opcodes.INVOKEVIRTUAL,
                    SERVER_LEVEL, false)),
            unfit(WORKER_CHUNK_READS, "Level.getChunk only in a synthetic method", "found 0",
                node -> PatchTestKit.byKey(node, GRAB_CHUNK_FAST).access |= Opcodes.ACC_SYNTHETIC),
            unfit(WORKER_CHUNK_READS, "chunks read through another Level method", "found 0",
                node -> renameCalls(node, GRAB_CHUNK_FAST, "getChunk", "getChunkNow")),
            unfit(SYNCHRONIZED_CACHE, "clearCache renamed", "clearCache",
                node -> PatchTestKit.byKey(node, CLEAR_CACHE).name = "invalidateCache"),
            unfit(SYNCHRONIZED_CACHE, "clearCache takes an argument", "clearCache",
                node -> PatchTestKit.byKey(node, CLEAR_CACHE).desc = "(Z)V"),
            unfit(SYNCHRONIZED_CACHE, "getChunk takes a packed long", "getChunk",
                node -> PatchTestKit.byKey(node, GET_CHUNK_II).desc = "(J)L" + LEVEL_CHUNK + ";"),
            unfit(SYNCHRONIZED_CACHE, "a second getChunk(int, int)", "found 2",
                node -> PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getChunk",
                    "(II)Ljava/lang/Object;").ret()),
            unfit(SERIALIZE_BLOCK_CHANGES, "handleBlockChange overloaded", "found 2",
                node -> PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "handleBlockChange",
                    "(L" + BLOCK_POS + ";L" + BLOCK_STATE + ";)V").ret()),
            unfit(SERIALIZE_BLOCK_CHANGES, "tickPipelinePhysics renamed", "tickPipelinePhysics",
                node -> PatchTestKit.byKey(node, TICK_PIPELINE).name = "stepPhysics"),
            unfit(SERIALIZE_SCENE_CHUNKS, "handleChunkSectionRemoval renamed",
                "handleChunkSectionRemoval",
                node -> PatchTestKit.byKey(node, SECTION_REMOVAL).name = "removeChunkSection"),
            unfit(SERIALIZE_SCENE_CHUNKS, "handleChunkSectionAddition overloaded", "found 2",
                node -> PatchTestKit.method(node, Opcodes.ACC_PUBLIC,
                    "handleChunkSectionAddition", "(L" + SECTION + ";III)V").ret()),
            unfit(SERIALIZE_BLOCK_CHANGES, "handleBlockChange abstract", "abstract",
                node -> makeAbstract(node, HANDLE_BLOCK_CHANGE)),
            unfit(SERIALIZE_BLOCK_CHANGES, "the system is an interface", "interface",
                node -> node.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE
                    | Opcodes.ACC_ABSTRACT),
            unfit(BATCH_PHYSICS_UPDATES, "the physics call is gone", "found 0",
                node -> renameCalls(node, EVENTS_HANDLE, "handleBlockChange", "queueBlockChange")),
            unfit(BATCH_PHYSICS_UPDATES, "the physics call has another descriptor", "found 0",
                node -> PatchTestKit.calls(PatchTestKit.byKey(node, EVENTS_HANDLE)).stream()
                    .filter(call -> call.owner.equals(PHYSICS_SYSTEM))
                    .forEach(call -> call.desc = call.desc.replace("III", "II"))),
            unfit(BATCH_PHYSICS_UPDATES, "the physics call goes through an interface", "found 0",
                node -> retargetCalls(node, EVENTS_HANDLE, "handleBlockChange",
                    Opcodes.INVOKEINTERFACE, PIPELINE, true, PHYSICS_SYSTEM)),
            unfit(BATCH_PHYSICS_UPDATES, "two physics calls", "found 2",
                SablePatchBytecodeTest::duplicateSystemCall),
            unfit(BATCH_PHYSICS_UPDATES, "SableCommonEvents.handleBlockChange renamed",
                "handleBlockChange",
                node -> PatchTestKit.byKey(node, EVENTS_HANDLE).name = "onBlockChange"),
            unfit(NEIGHBOR_READS, "handleBlockChange renamed", "handleBlockChange",
                node -> PatchTestKit.byKey(node, HANDLE_BLOCK_CHANGE).name = "onBlockChange"),
            unfit(NEIGHBOR_READS, "the neighbour read is gone", "found 0",
                node -> renameCalls(node, HANDLE_BLOCK_CHANGE, "getBlockState",
                    "getBlockStateNow")),
            unfit(NEIGHBOR_READS, "the neighbour read goes through BlockGetter", "found 0",
                node -> retargetCalls(node, HANDLE_BLOCK_CHANGE, "getBlockState",
                    Opcodes.INVOKEINTERFACE, BLOCK_GETTER, true)),
            unfit(SYNCHRONIZED_MEMO, "isSolid overloaded", "found 2",
                node -> PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                    "isSolid", "(L" + BLOCK_STATE + ";)Z").ret()),
            unfit(SYNCHRONIZED_MEMO, "isFullBlock renamed", "isFullBlock",
                node -> PatchTestKit.byKey(node, IS_FULL_BLOCK).name = "isFullCube"),
            unfit(SYNCHRONIZED_MEMO, "the state is an interface", "interface",
                node -> node.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_INTERFACE
                    | Opcodes.ACC_ABSTRACT));
    }

    private static Arguments unfit(String id, String shape, String reason,
                                   Consumer<ClassNode> change) {
        return Arguments.of(id, shape, reason, change);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("unfit")
    void aPatchThatDoesNotFitFailsAndChangesNothing(String id, String shape, String reason,
                                                    Consumer<ClassNode> change) {
        ClassPatch patch = PatchTestKit.patch(id);
        ClassNode node = SableStandIns.targets().get(patch.target());
        change.accept(node);
        node = PatchTestKit.finish(node);
        ClassNode before = PatchTestKit.copy(node);

        PatchRecord record = PatchTestKit.applyAll(List.of(patch), node).get(0);

        PatchTestKit.assertFailed(record);
        assertTrue(record.detail().contains(reason), shape + ": " + record.detail());
        PatchTestKit.assertUnchanged(before, node);
    }

    @Test
    void anExtraOverloadWithoutTheCallDoesNotStopTheBatchPatch() {
        // The batching patch counts calls, not methods.
        ClassNode node = SableStandIns.commonEvents();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "handleBlockChange",
            "(L" + SERVER_LEVEL + ";)V").ret();
        node = PatchTestKit.finish(node);

        PatchTestKit.assertApplied(PatchTestKit.patch(BATCH_PHYSICS_UPDATES).apply(node));
    }

    @Test
    void anExtraClearCacheOverloadWithArgumentsIsIgnored() {
        ClassNode node = SableStandIns.accelerator();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "clearCache", "(Z)V").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getChunk", "(III)L" + LEVEL_CHUNK + ";")
            .ret();
        node = PatchTestKit.finish(node);
        ClassNode before = PatchTestKit.copy(node);

        PatchTestKit.assertApplied(PatchTestKit.patch(SYNCHRONIZED_CACHE).apply(node));

        PatchTestKit.assertOnlySynchronized(before, node, CLEAR_CACHE, GET_CHUNK_II);
    }

    private static void renameCalls(ClassNode node, String methodKey, String from, String to) {
        PatchTestKit.calls(PatchTestKit.byKey(node, methodKey)).stream()
            .filter(call -> call.name.equals(from))
            .forEach(call -> call.name = to);
    }

    private static void retargetCalls(ClassNode node, String methodKey, String name, int opcode,
                                      String owner, boolean itf) {
        retargetCalls(node, methodKey, name, opcode, owner, itf, null);
    }

    private static void retargetCalls(ClassNode node, String methodKey, String name, int opcode,
                                      String owner, boolean itf, String onlyFrom) {
        MethodNode method = PatchTestKit.byKey(node, methodKey);
        for (MethodInsnNode call : PatchTestKit.calls(method)) {
            if (call.name.equals(name) && (onlyFrom == null || call.owner.equals(onlyFrom))) {
                method.instructions.set(call, new MethodInsnNode(opcode, owner, call.name,
                    call.desc, itf));
            }
        }
    }

    private static void makeAbstract(ClassNode node, String methodKey) {
        node.access |= Opcodes.ACC_ABSTRACT;
        MethodNode method = PatchTestKit.byKey(node, methodKey);
        method.access |= Opcodes.ACC_ABSTRACT;
        method.instructions.clear();
        method.tryCatchBlocks.clear();
        method.localVariables = null;
        method.maxStack = 0;
        method.maxLocals = 0;
    }

    // Repeats the physics system call, arguments and all, before the final return.
    private static void duplicateSystemCall(ClassNode node) {
        MethodNode method = PatchTestKit.byKey(node, EVENTS_HANDLE);
        AbstractInsnNode call = PatchTestKit.calls(method).stream()
            .filter(insn -> insn.owner.equals(PHYSICS_SYSTEM)).findFirst().orElseThrow();
        List<AbstractInsnNode> sequence = new ArrayList<>();
        AbstractInsnNode insn = call;
        // Back to the physicsSystem() call that starts the argument list, plus its ALOAD.
        while (!(insn instanceof MethodInsnNode m && m.name.equals("physicsSystem"))) {
            sequence.add(0, insn);
            insn = insn.getPrevious();
        }
        sequence.add(0, insn);
        sequence.add(0, insn.getPrevious());
        Map<LabelNode, LabelNode> labels = new HashMap<>();
        InsnList copy = new InsnList();
        sequence.forEach(original -> copy.add(original.clone(labels)));
        method.instructions.insert(call, copy);
    }

    private static StackTraceElement npeTop(Executable call) {
        NullPointerException error = assertThrows(NullPointerException.class, call);
        return error.getStackTrace()[0];
    }

    private static Object installSystem(PatchTestKit.StandInLoader loader) throws Throwable {
        Object system = PatchTestKit.construct(loader.load(PHYSICS_SYSTEM), (Object) null);
        loader.load(SERVER_CONTAINER).getField("system").set(null, system);
        return system;
    }

    private static List<String> probed() {
        return Probe.hits().stream().map(hit -> hit.label() + ":" + hit.holdsLock()).toList();
    }
}
