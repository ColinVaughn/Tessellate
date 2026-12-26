package org.texboobcat.tessellate.compat.sable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.texboobcat.tessellate.compat.WorkerBatch;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Probe;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_GETTER;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_POS;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.BLOCK_STATE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.HOOKS;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.PHYSICS_SYSTEM;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SERVER_CONTAINER;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.SHAPE;
import static org.texboobcat.tessellate.compat.sable.SableStandIns.TICK_PIPELINE;

/**
 * The Sable patches that keep region workers from waiting on the main thread's physics step and
 * that make Sable's shared collections safe for them: what each changes in a class shaped like
 * Sable 2.0.6's, and how the patched class behaves with workers.
 */
// A lost hand-off or a replay that queues itself again hangs rather than fails.
@Timeout(60)
class SableThreadingPatchesTest {

    private static final String SERIALIZE_BLOCK_CHANGES =
        "sable.physics-system.serialize-block-changes";
    private static final String SOLID_MEMO = "sable.voxel-memo.solid-without-level";
    private static final String FULL_BLOCK_MEMO = "sable.voxel-memo.full-block-without-level";
    private static final String CONCURRENT_TICKETS = "sable.physics-tickets.concurrent-map";
    private static final String SNAPSHOT_READS = "sable.sub-level-container.snapshot-reads";
    private static final String MAIN_THREAD_CONTRAPTIONS =
        "sable.rapier-pipeline.main-thread-contraptions";
    private static final String WORKER_BODY_CHANGES = "sable.rapier-pipeline.worker-body-changes";
    private static final String QUERY = "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)";

    private BiFunction<String, String, Boolean> hierarchy;

    @BeforeAll
    static void installBatching() {
        // As the mod does at startup: flushes at task end, hand-off while the main thread waits.
        WorkerBatch.install();
    }

    @BeforeEach
    void reset() {
        Probe.reset();
        DuringStep.action = null;
        DuringStep.beforeStep = null;
        this.hierarchy = PatchTestKit.useHierarchy(PatchTestKit.classpathHierarchy());
    }

    @AfterEach
    void restore() {
        PatchTestKit.useHierarchy(this.hierarchy);
        DuringStep.action = null;
        DuringStep.beforeStep = null;
        RegionWorkers.stop();
    }

    // ---- The physics step ----

    @Test
    void aBlockChangeTheStepMakesIsAppliedWhenTheStepEnds() throws Throwable {
        // A collision callback breaking a block inside the native step; applying the change
        // there can deadlock Rapier, so it waits for the step to end.
        DuringStep.action = system -> SableHooks.physicsBlockChange(system, null, null, 7, 8, 9,
            null, null);
        Object system = steppingSystem();

        tick(system);

        assertEquals(List.of("tickPipelinePhysics:true", "stepEnd:true", "handleBlockChange:true"),
            probed());
        assertEquals(List.of(7, 8, 9), change().values());
        assertSame(Thread.currentThread(), change().thread());
    }

    @Test
    void aWorkerFlushingWhileTheStepWaitsForItsRegionHandsItsBatchOver() throws Throwable {
        // The step, holding the system's lock, waits for a region task (as a collision callback
        // breaking a block in an in-flight region does). That task's worker flushes a Sable block
        // change at its end; it must not wait for the lock.
        DuringStep.action = system -> onWorker(() -> {
            SableHooks.physicsBlockChange(system, null, null, 1, 2, 3, null, null);
            flushThisWorker();
        });
        Object system = steppingSystem();

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> tick(system),
            "the step and the region task waited for each other");

        assertEquals(List.of("tickPipelinePhysics:true", "stepEnd:true", "handleBlockChange:true"),
            probed());
        assertEquals(List.of(1, 2, 3), change().values());
    }

    @Test
    void afterTheStepWorkersFlushUnderTheLockAgain() throws Throwable {
        Object system = steppingSystem();
        tick(system);
        Probe.reset();

        Thread worker = onWorker(() -> {
            SableHooks.physicsBlockChange(system, null, null, 4, 5, 6, null, null);
            flushThisWorker();
        });

        assertEquals(List.of("handleBlockChange:true"), probed());
        assertSame(worker, change().thread(), "the worker makes its own change");
    }

    @Test
    void aBlockChangeMadeEarlierInTheTickReachesTheStep() throws Throwable {
        // A block-entity actor, or the ticket update, changing a block before the step: it is
        // postponed while the tick holds the lock, and applied as the step begins.
        DuringStep.beforeStep = system -> SableHooks.physicsBlockChange(system, null, null, 2, 4,
            6, null, null);
        Object system = steppingSystem();

        tick(system);

        assertEquals(List.of("ticketUpdate:true", "handleBlockChange:true",
            "tickPipelinePhysics:true", "stepEnd:true"), probedWithTickets());
        assertEquals(List.of(2, 4, 6), change().values());
    }

    @Test
    void aWorkerFlushingWhileTheTicketUpdateWaitsForItsRegionHandsItsBatchOver() throws Throwable {
        // The ticket update loads chunks, which can wait for a region in flight; that region's
        // worker flushes a Sable block change at the end of its task. Its change, and the ticket
        // check it makes, wait for the update and reach the scene before the step.
        AtomicReference<Thread> ticking = new AtomicReference<>();
        DuringStep.beforeStep = system -> {
            ticking.set(Thread.currentThread());
            onWorker(() -> {
                SableHooks.physicsBlockChange(system, null, null, 3, 5, 7, null, null);
                flushThisWorker();
            });
        };
        Object system = steppingSystem();

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> tick(system),
            "the ticket update and the region task waited for each other");

        assertEquals(List.of("ticketUpdate:true", "handleBlockChange:true",
            "tickPipelinePhysics:true", "stepEnd:true"), probedWithTickets());
        assertSame(ticking.get(), change().thread(), "applied by the tick");
    }

    // ---- sable.rapier-pipeline.worker-body-changes ----

    @Test
    void aWorkerPushingASubLevelDuringTheTickWaitsForTheTickToEnd() throws Throwable {
        // A collision callback spawns primed TNT in a region in flight and waits for it; that
        // region's worker has an explosion push a sub-level. Rapier holds its own lock during
        // the step, so the push must not reach it until the tick ends.
        Object pipeline = bodyPipeline();
        AtomicReference<Thread> ticking = new AtomicReference<>();
        DuringStep.action = system -> {
            ticking.set(Thread.currentThread());
            onWorker(() -> {
                push(pipeline);
                flushThisWorker();
            });
        };
        Object system = steppingSystem();

        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> tick(system),
            "the step and the region task waited for each other");

        assertEquals(List.of("tickPipelinePhysics:true", "stepEnd:true", "applyImpulse:true"),
            probed());
        assertSame(ticking.get(), Probe.hits().get(2).thread(), "applied by the tick");
    }

    @Test
    void aWorkersBodyChangesGoInItsBatchAndTheMainThreadsAreMadeAtOnce() throws Throwable {
        Object pipeline = bodyPipeline();

        push(pipeline);
        assertEquals(List.of("applyImpulse:false"), probed(), "off a worker, made at once");
        Probe.reset();

        Thread worker = onWorker(() -> {
            try {
                Class<?> type = pipeline.getClass();
                push(pipeline);
                PatchTestKit.invoke(type, "applyLinearAndAngularImpulse", pipeline, null,
                    new Vector3d(), new Vector3d(), true);
                PatchTestKit.invoke(type, "addLinearAndAngularVelocity", pipeline, null,
                    new Vector3d(), new Vector3d());
                PatchTestKit.invoke(type, "teleport", pipeline, null, new Vector3d(),
                    new Quaterniond());
                PatchTestKit.invoke(type, "wakeUp", pipeline, (Object) null);
                assertEquals(List.of(), probed(), "queued in the worker's batch");
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });

        assertEquals(List.of("applyImpulse:true", "applyLinearAndAngularImpulse:true",
            "addLinearAndAngularVelocity:true", "teleport:true", "wakeUp:true"), probed(),
            "made in order when the batch is flushed, under the pipeline's lock");
        assertTrue(Probe.hits().stream().allMatch(hit -> hit.thread() == worker));
    }

    @Test
    void aVelocityChangeCountsOnceWhicheverThreadMakesIt() throws Throwable {
        Object pipeline = bodyPipeline();
        Object body = body(pipeline, false);
        Vector3d read = new Vector3d();
        Runnable readsVelocity = () -> SableHooks.linearVelocity(pipeline, body, read);

        onWorker(() -> {
            speedUp(pipeline, body);
            readsVelocity.run();
        });
        assertEquals(new Vector3d(1, 0, 0), read, "still in the worker's batch");
        onWorker(readsVelocity);
        assertEquals(new Vector3d(1, 0, 0), read, "made by the worker");

        speedUp(pipeline, body);
        onWorker(readsVelocity);
        assertEquals(new Vector3d(2, 0, 0), read, "made by the main thread");

        // Handed over, and made by the main thread.
        WorkerBatch.enterExclusive(pipeline);
        onWorker(() -> speedUp(pipeline, body));
        WorkerBatch.exitExclusive(pipeline);
        onWorker(readsVelocity);
        assertEquals(new Vector3d(3, 0, 0), read);
        assertEquals(3, probed().size(), "the engine got each once");
    }

    private static void speedUp(Object pipeline, Object body) {
        try {
            PatchTestKit.invoke(pipeline.getClass(), "addLinearAndAngularVelocity", pipeline, body,
                new Vector3d(1, 0, 0), new Vector3d());
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
    }

    private static Object body(Object pipeline, boolean removed) throws Throwable {
        ClassNode node = PatchTestKit.newClass("test/Body", SableStandIns.BODY);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "isRemoved", "()Z").iconst(removed ? 1 : 0)
            .returnTop();
        PatchTestKit.StandInLoader loader =
            (PatchTestKit.StandInLoader) pipeline.getClass().getClassLoader();
        loader.add(PatchTestKit.finish(node));
        return PatchTestKit.construct(loader.load("test.Body"));
    }

    @Test
    void aWorkersPushIsDroppedWhenTheSubLevelIsGoneBeforeItIsMade() throws Throwable {
        Object pipeline = bodyPipeline();
        Object gone = body(pipeline, true);

        onWorker(() -> {
            try {
                PatchTestKit.invoke(pipeline.getClass(), "applyImpulse", pipeline, gone,
                    new Vector3d(), new Vector3d());
                PatchTestKit.invoke(pipeline.getClass(), "wakeUp", pipeline, (Object) null);
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });

        assertEquals(List.of("wakeUp:true"), probed());
    }

    // ---- sable.voxel-memo.* ----

    @Test
    void theMemosAskForShapesWithoutTheLevel() {
        ClassNode solid = SableStandIns.solidMemo();
        ClassNode solidBefore = PatchTestKit.copy(solid);
        ClassNode full = SableStandIns.fullBlockMemo();
        ClassNode fullBefore = PatchTestKit.copy(full);

        PatchTestKit.assertApplied(PatchTestKit.patch(SOLID_MEMO).apply(solid));
        PatchTestKit.assertApplied(PatchTestKit.patch(FULL_BLOCK_MEMO).apply(full));

        assertEquals(Map.of(SableStandIns.MEMO_APPLY, "code"),
            PatchTestKit.changedMethods(solidBefore, solid), "the bridge is left alone");
        PatchTestKit.assertCallsReplaced(solidBefore, solid, SableStandIns.MEMO_APPLY,
            PatchTestKit.callText(Opcodes.INVOKEVIRTUAL, BLOCK_STATE, "getCollisionShape",
                QUERY + "L" + SHAPE + ";", false),
            PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "memoCollisionShape",
                "(L" + BLOCK_STATE + ";" + QUERY.substring(1) + "L" + SHAPE + ";", false), 1);
        PatchTestKit.assertCallsReplaced(fullBefore, full, SableStandIns.MEMO_APPLY,
            PatchTestKit.callText(Opcodes.INVOKEVIRTUAL, BLOCK_STATE, "isCollisionShapeFullBlock",
                QUERY + "Z", false),
            PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "memoIsCollisionShapeFullBlock",
                "(L" + BLOCK_STATE + ";" + QUERY.substring(1) + "Z", false), 1);
        PatchTestKit.verify(solid, SableStandIns.loader(solid));
        PatchTestKit.verify(full, SableStandIns.loader(full));
    }

    @Test
    void beforeSable204TheMemoPatchFindsTheCallInTheLambda() {
        ClassNode node = SableStandIns.solidMemoBefore204();
        ClassNode before = PatchTestKit.copy(node);
        String lambda = "lambda$apply$0(L" + BLOCK_STATE + ";L" + BLOCK_GETTER + ";I)Z";

        PatchTestKit.assertApplied(PatchTestKit.patch(SOLID_MEMO).apply(node));

        assertEquals(Map.of(lambda, "code"), PatchTestKit.changedMethods(before, node));
        PatchTestKit.assertCallsReplaced(before, node, lambda,
            PatchTestKit.callText(Opcodes.INVOKEVIRTUAL, BLOCK_STATE, "getCollisionShape",
                QUERY + "L" + SHAPE + ";", false),
            PatchTestKit.callText(Opcodes.INVOKESTATIC, HOOKS, "memoCollisionShape",
                "(L" + BLOCK_STATE + ";" + QUERY.substring(1) + "L" + SHAPE + ";", false), 1);
        PatchTestKit.verify(node, SableStandIns.loader(node));
    }

    // ---- sable.physics-tickets.concurrent-map ----

    @Test
    void theTicketMapIsConcurrent() throws Throwable {
        ClassNode node = SableStandIns.ticketManager();
        PatchTestKit.assertApplied(PatchTestKit.patch(CONCURRENT_TICKETS).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(node.name);

        Object manager = PatchTestKit.construct(type);

        assertInstanceOf(ConcurrentHashMap.class,
            PatchTestKit.invoke(type, "physicsChunks", manager));
        Field other = type.getDeclaredField("forcedInhabitedChunks");
        other.setAccessible(true);
        assertEquals("it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap",
            other.get(manager).getClass().getName(), "only the ticket map is replaced");
    }

    // ---- sable.sub-level-container.snapshot-reads ----

    @Test
    void subLevelLookupsFilterASnapshot() throws Throwable {
        ClassNode node = SableStandIns.container();
        PatchTestKit.assertApplied(PatchTestKit.patch(SNAPSHOT_READS).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(node.name);
        Object container = PatchTestKit.construct(type);
        @SuppressWarnings("unchecked")
        List<Object> subLevels = (List<Object>) PatchTestKit.invoke(type, "getAllSubLevels",
            container);
        assertInstanceOf(CopyOnWriteArrayList.class, subLevels);
        Field observers = type.getDeclaredField("observers");
        observers.setAccessible(true);
        assertInstanceOf(CopyOnWriteArrayList.class, observers.get(container));
        Field indexField = type.getDeclaredField("subLevelsByUUID");
        indexField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<Object, Object> index = (Map<Object, Object>) indexField.get(container);
        assertInstanceOf(ConcurrentHashMap.class, index);
        java.util.UUID id = java.util.UUID.randomUUID();
        index.put(id, "ship");
        assertEquals("ship", PatchTestKit.invoke(type, "getSubLevel", container, id));
        assertEquals(null, PatchTestKit.invoke(type, "getSubLevel", container, (Object) null),
            "a null id finds nothing, as with the map it replaces");
        subLevels.addAll(List.of("a", "bb", "c", "dd"));
        Predicate<Object> twoLetters = item -> item.toString().length() == 2;

        Iterator<?> lookup = (Iterator<?>) PatchTestKit.invoke(type,
            "lambda$queryIntersecting$4", container, twoLetters);
        // The main thread removing sub-levels mid-lookup changes nothing for this lookup.
        subLevels.clear();

        List<Object> found = new ArrayList<>();
        lookup.forEachRemaining(found::add);
        assertEquals(List.of("bb", "dd"), found);
    }

    @Test
    void beforeSable2TheObjectArrayListsAreReplaced() throws Throwable {
        ClassNode node = SableStandIns.container(SableStandIns.OBJECT_LIST,
            SableStandIns.HASH_MAP);
        PatchTestKit.assertApplied(PatchTestKit.patch(SNAPSHOT_READS).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(node.name);

        Object container = PatchTestKit.construct(type);

        assertInstanceOf(CopyOnWriteArrayList.class,
            PatchTestKit.invoke(type, "getAllSubLevels", container));
        Field index = type.getDeclaredField("subLevelsByUUID");
        index.setAccessible(true);
        assertInstanceOf(ConcurrentHashMap.class, index.get(container));
    }

    @Test
    void theSnapshotSkipsAHoleALiveListCanLeave() {
        List<Object> list = new ArrayList<>(Arrays.asList("x", null, "y"));

        Iterator<Object> lookup = SableHooks.snapshotFilter(item -> true, list);

        List<Object> found = new ArrayList<>();
        lookup.forEachRemaining(found::add);
        assertEquals(List.of("x", "y"), found);
    }

    // ---- sable.rapier-pipeline.main-thread-contraptions ----

    @Test
    void contraptionsJoinTheSceneOnTheMainThreadInOrder() throws Throwable {
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.assertApplied(PatchTestKit.patch(MAIN_THREAD_CONTRAPTIONS).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(node.name);
        Object pipeline = PatchTestKit.construct(type, (Object) null);
        Object contraption = null;

        PatchTestKit.invoke(type, "add", pipeline, contraption);
        assertEquals(List.of("addContraption:false"), probed(), "off a worker, made at once");
        Probe.reset();

        onWorker(() -> {
            try {
                PatchTestKit.invoke(type, "add", pipeline, contraption);
                PatchTestKit.invoke(type, "remove", pipeline, contraption);
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });
        assertEquals(List.of(), probed(), "a worker's calls wait for the main thread");

        DeferredMainThreadWork.drain();

        assertEquals(List.of("addContraption:false", "removeContraption:false"), probed());
        assertTrue(Probe.hits().stream().allMatch(hit -> hit.thread() == Thread.currentThread()));
    }

    @Test
    void aMainThreadRemoveWaitsForAWorkersAddOfTheSameContraption() throws Throwable {
        // A contraption adds itself on a worker, then unloads on the main thread before the add
        // is replayed: the remove must not run first and leave a dead contraption in the scene.
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.assertApplied(PatchTestKit.patch(MAIN_THREAD_CONTRAPTIONS).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        Class<?> type = loader.load(node.name);
        Object pipeline = PatchTestKit.construct(type, (Object) null);
        Object contraption = null;

        onWorker(() -> {
            try {
                PatchTestKit.invoke(type, "add", pipeline, contraption);
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });
        PatchTestKit.invoke(type, "remove", pipeline, contraption);
        assertEquals(List.of(), probed(), "the remove waits behind the add");
        DeferredMainThreadWork.drain();
        assertEquals(List.of("addContraption:false", "removeContraption:false"), probed());

        Probe.reset();
        PatchTestKit.invoke(type, "remove", pipeline, contraption);
        assertEquals(List.of("removeContraption:false"), probed(),
            "with nothing waiting, the main thread's call is made at once");
    }

    /** Hooks the stand-in physics step calls, so a test can act from inside the step. */
    public static final class DuringStep {
        static volatile java.util.function.Consumer<Object> action;
        // Run at the start of the tick, before the step, as the ticket update is.
        static volatile java.util.function.Consumer<Object> beforeStep;

        private DuringStep() {
        }

        public static void run(Object system) {
            java.util.function.Consumer<Object> current = action;
            if (current != null) {
                current.accept(system);
            }
        }

        public static void runBeforeStep(Object system) {
            java.util.function.Consumer<Object> current = beforeStep;
            if (current != null) {
                current.accept(system);
            }
        }
    }

    // The stand-in physics system, patched: its tick first calls DuringStep.runBeforeStep(this),
    // and its step calls DuringStep.run(this) and then probes "stepEnd" under the lock.
    private static Object steppingSystem() throws Throwable {
        ClassNode node = SableStandIns.physicsSystem();
        MethodNode step = PatchTestKit.byKey(node, TICK_PIPELINE);
        AbstractInsnNode last = step.instructions.getLast();
        while (last.getOpcode() != Opcodes.RETURN) {
            last = last.getPrevious();
        }
        InsnList extra = new InsnList();
        extra.add(new VarInsnNode(Opcodes.ALOAD, 0));
        extra.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
            org.objectweb.asm.Type.getInternalName(DuringStep.class), "run",
            "(Ljava/lang/Object;)V", false));
        extra.add(new LdcInsnNode("stepEnd"));
        extra.add(new VarInsnNode(Opcodes.ALOAD, 0));
        extra.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
            org.objectweb.asm.Type.getInternalName(Probe.class), "hit",
            "(Ljava/lang/String;Ljava/lang/Object;)V", false));
        step.instructions.insertBefore(last, extra);
        step.maxStack = Math.max(step.maxStack, 2);
        MethodNode tick = PatchTestKit.byKey(node, "tick(L" + SableStandIns.CONTAINER + ";)V");
        InsnList first = new InsnList();
        first.add(new VarInsnNode(Opcodes.ALOAD, 0));
        first.add(new MethodInsnNode(Opcodes.INVOKESTATIC,
            org.objectweb.asm.Type.getInternalName(DuringStep.class), "runBeforeStep",
            "(Ljava/lang/Object;)V", false));
        tick.instructions.insert(first);
        PatchRecord record = PatchTestKit.patch(SERIALIZE_BLOCK_CHANGES).apply(node);
        PatchTestKit.assertApplied(record);
        PatchTestKit.assertApplied(
            PatchTestKit.patch("sable.physics-system.worker-objects").apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Class<?> type = loader.load(PHYSICS_SYSTEM);
        Object system = PatchTestKit.construct(type, (Object) null);
        assertNotNull(system);
        return system;
    }

    // ---- sable.rapier-pipeline.worker-velocities ----

    @Test
    void aWorkerReadsAVelocityWithoutEnteringThePhysicsEngine() throws Throwable {
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.assertApplied(PatchTestKit.patch(SablePatches.WORKER_VELOCITIES).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        Object pipeline = PatchTestKit.construct(loader.load(node.name), (Object) null);
        ClassNode shipType = PatchTestKit.newClass("testmod/Ship", SableStandIns.BODY);
        // Another mod's body need not be a public class.
        shipType.access &= ~Opcodes.ACC_PUBLIC;
        PatchTestKit.defaultConstructor(shipType);
        PatchTestKit.method(shipType, Opcodes.ACC_PUBLIC, "isRemoved", "()Z")
            .iconst(0).returnTop();
        loader.add(PatchTestKit.finish(shipType));
        Object ship = PatchTestKit.construct(loader.load(shipType.name));

        SableHooks.recordVelocities(pipeline, List.of(ship));
        assertEquals(List.of("getLinearVelocity:true", "getAngularVelocity:true"), probed(),
            "the main thread asks the engine");
        Probe.reset();

        onWorker(() -> {
            try {
                for (String getter : List.of("getLinearVelocity", "getAngularVelocity")) {
                    Vector3d into = new Vector3d(1, 2, 3);
                    assertSame(into, PatchTestKit.invoke(pipeline.getClass(), getter, pipeline,
                        ship, into));
                    assertEquals(new Vector3d(), into);
                }
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });
        assertEquals(List.of(), probed());
    }

    // ---- sable.physics-system.worker-objects ----

    @Test
    void aWorkerAddsAndRemovesObjectsUnderTheSystemsLock() throws Throwable {
        Object system = steppingSystem();

        PatchTestKit.invoke(system.getClass(), "addObject", system, (Object) null);
        assertEquals(List.of("addObject:false"), probed(), "off a worker, as written");
        Probe.reset();

        onWorker(() -> {
            try {
                PatchTestKit.invoke(system.getClass(), "addObject", system, (Object) null);
                PatchTestKit.invoke(system.getClass(), "removeObject", system, (Object) null);
            } catch (Throwable t) {
                throw new AssertionError(t);
            }
        });
        assertEquals(List.of("addObject:true", "removeObject:true"), probed());
    }

    // ---- sable.rapier-natives.serialize-calls ----

    @Test
    void everyNativeMethodButTheStepIsSynchronized() {
        assertOnlyTheStepIsNotSynchronized(SableStandIns.rapierNatives("I"));
        // Sable 2.0 and later.
        assertOnlyTheStepIsNotSynchronized(SableStandIns.rapierNatives("J"));
    }

    private static void assertOnlyTheStepIsNotSynchronized(ClassNode node) {
        PatchTestKit.assertApplied(
            PatchTestKit.patch(SablePatches.SERIALIZE_NATIVE_CALLS).apply(node));

        assertEquals(List.of("tick", "createSubLevel", "newVoxelCollider", "dispose"),
            synchronizedMethods(node));
    }

    @Test
    void aLibraryThatIsNeitherIsRefused() {
        ClassNode node = SableStandIns.rapierNatives("I");
        node.methods.removeIf(method -> method.name.equals("step"));

        PatchTestKit.assertFailed(
            PatchTestKit.patch(SablePatches.SERIALIZE_NATIVE_CALLS).apply(node));
        assertEquals(List.of(), synchronizedMethods(node));
    }

    private static List<String> synchronizedMethods(ClassNode node) {
        return node.methods.stream()
            .filter(method -> (method.access & Opcodes.ACC_SYNCHRONIZED) != 0)
            .map(method -> method.name).toList();
    }

    private static Object bodyPipeline() throws Throwable {
        ClassNode node = SableStandIns.rapierPipeline();
        PatchTestKit.assertApplied(PatchTestKit.patch(WORKER_BODY_CHANGES).apply(node));
        PatchTestKit.StandInLoader loader = SableStandIns.loader(node);
        PatchTestKit.verify(node, loader);
        return PatchTestKit.construct(loader.load(node.name), (Object) null);
    }

    private static void push(Object pipeline) {
        try {
            PatchTestKit.invoke(pipeline.getClass(), "applyImpulse", pipeline, null,
                new Vector3d(1, 2, 3), new Vector3d(0, 4, 0));
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
    }

    private static void tick(Object system) throws Throwable {
        Class<?> type = system.getClass();
        Object container = PatchTestKit.construct(type.getClassLoader().loadClass(
            SERVER_CONTAINER.replace('/', '.')));
        PatchTestKit.invoke(type, "tick", system, container);
    }

    private static Probe.Hit change() {
        return Probe.hits().stream().filter(hit -> hit.label().equals("handleBlockChange"))
            .findFirst().orElseThrow();
    }

    private static List<String> probedWithTickets() {
        return Probe.hits().stream().map(hit -> hit.label() + ":" + hit.holdsLock()).toList();
    }

    private static List<String> probed() {
        return Probe.hits().stream().filter(hit -> !hit.label().equals("ticketUpdate"))
            .map(hit -> hit.label() + ":" + hit.holdsLock()).toList();
    }

    // Runs the task as a region task, waits for it, and returns the worker thread it ran on.
    private static Thread onWorker(Runnable task) {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Thread> thread = new AtomicReference<>();
        RegionWorkers.start();
        RegionWorkers.submit(() -> {
            thread.set(Thread.currentThread());
            task.run();
        }, failure::set);
        RegionWorkers.awaitIdle();
        if (failure.get() != null) {
            throw new AssertionError("region task failed", failure.get());
        }
        assertNotNull(thread.get());
        return thread.get();
    }

    private static void flushThisWorker() {
        try {
            Field instance = WorkerBatch.class.getDeclaredField("INSTANCE");
            instance.setAccessible(true);
            Method flush = WorkerBatch.class.getDeclaredMethod("flush");
            flush.setAccessible(true);
            flush.invoke(instance.get(null));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
