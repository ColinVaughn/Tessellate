package org.texboobcat.tessellate.compat.sable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.texboobcat.tessellate.compat.WorkerBatch;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

/**
 * Redirect targets for {@link SablePatches}. When {@link #mayLoadChunks} forbids loading, the read
 * hooks read an unloaded chunk as empty, as Sable already does for missing plot chunks.
 */
public final class SableHooks {

    private static final MethodType BLOCK_CHANGE = MethodType.methodType(void.class,
        SectionPos.class, LevelChunkSection.class, int.class, int.class, int.class,
        BlockState.class, BlockState.class);
    // SubLevelPhysicsSystem.handleBlockChange, typed to take the system as an Object.
    private static final ClassValue<MethodHandle> HANDLE_BLOCK_CHANGE = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> type) {
            try {
                return MethodHandles.publicLookup()
                    .findVirtual(type, "handleBlockChange", BLOCK_CHANGE)
                    .asType(BLOCK_CHANGE.insertParameterTypes(0, Object.class));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Sable's " + type.getName()
                    + " has no handleBlockChange" + BLOCK_CHANGE, e);
            }
        }
    };

    static final String KINEMATIC_CONTRAPTION =
        "dev.ryanhcode.sable.api.sublevel.KinematicContraption";
    private static final ClassValue<MethodHandle> CONTRAPTION_ADD = pipelineMethod("add");
    private static final ClassValue<MethodHandle> CONTRAPTION_REMOVE = pipelineMethod("remove");

    static final String PIPELINE_BODY = "dev.ryanhcode.sable.api.physics.PhysicsPipelineBody";
    private static final ClassValue<MethodHandle> APPLY_IMPULSE = bodyMethod("applyImpulse", 3);
    private static final ClassValue<MethodHandle> APPLY_LINEAR_AND_ANGULAR_IMPULSE =
        bodyMethod("applyLinearAndAngularImpulse", 4);
    private static final ClassValue<MethodHandle> ADD_LINEAR_AND_ANGULAR_VELOCITY =
        bodyMethod("addLinearAndAngularVelocity", 3);
    private static final ClassValue<MethodHandle> TELEPORT = bodyMethod("teleport", 3);
    private static final ClassValue<MethodHandle> WAKE_UP = bodyMethod("wakeUp", 1);

    private SableHooks() {
    }

    /**
     * Replaces {@code SubLevelPhysicsSystem.handleBlockChange} in {@code SableCommonEvents}.
     * Region workers defer the change through {@link WorkerBatch}; that's safe because the physics
     * system reads the surrounding blocks when the change runs, not when it's queued. A change
     * made by the physics step itself, from a collision callback, waits until the step ends:
     * applying it inside the native step can deadlock Rapier (ice breaking into water builds a
     * new collider there). Other threads apply it immediately via {@link WorkerBatch#runAhead}.
     */
    public static void physicsBlockChange(Object system, SectionPos sectionPos,
                                          LevelChunkSection section, int x, int y, int z,
                                          BlockState oldState, BlockState newState) {
        Runnable change = () -> applyBlockChange(system, sectionPos, section, x, y, z, oldState,
            newState);
        if (!RegionWorkers.isWorkerThread()) {
            // Locks explicitly in case the lock patch is disabled or failed, so this can't overlap
            // a worker's batch.
            if (!WorkerBatch.postponeIfExclusive(system, change)) {
                WorkerBatch.runAhead(system, change);
            }
        } else if (!WorkerBatch.defer(system, change)) {
            // Made while this worker runs its batch, from a change of the batch: the patched
            // handleBlockChange takes the system's lock itself, re-entrantly for the same level.
            change.run();
        }
    }

    /**
     * Runs before {@code SubLevelPhysicsSystem.tick} takes the system's lock, and again before
     * {@code tickPipelinePhysics} inside it. The tick loads the chunks its tickets need, and the
     * step's collision callbacks change blocks and move entities; each can wait for a region whose
     * worker waits for this lock to flush its batch. So until {@link #exitPhysicsStep} workers
     * hand their batches over instead of waiting. Entering again before the step applies the
     * changes handed over or postponed so far.
     */
    public static void enterPhysicsStep(Object system) {
        // Workers hand over their batches for every lock, so the pipeline's body changes (see
        // deferImpulse) also wait for the tick to end rather than enter Rapier during the step.
        WorkerBatch.enterExclusive(system);
    }

    /** Runs after the step or tick lets the lock go: applies what was postponed or handed over. */
    public static void exitPhysicsStep(Object system) {
        WorkerBatch.exitExclusive(system);
    }

    /**
     * Guards {@code RapierPhysicsPipeline.applyImpulse}. Explosions, arrows, dispensers and Create
     * ejectors on a region worker push sub-levels straight into native Rapier, which the main
     * thread's physics step holds while its collision callbacks may wait for that worker's region
     * (a TNT block a sub-level lands on spawns its primed TNT there). From a worker the call joins
     * the worker's batch on the pipeline, with its vectors copied: it reaches the engine when the
     * batch is flushed, or after the physics tick if one is running. Elsewhere, and when the batch
     * replays it, the call is made as written.
     */
    public static boolean deferImpulse(Object pipeline, Object body, Vector3dc point,
                                       Vector3dc impulse) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        Vector3d at = new Vector3d(point);
        Vector3d by = new Vector3d(impulse);
        return deferBodyChange(pipeline, APPLY_IMPULSE,
            handle -> handle.invoke(pipeline, body, at, by));
    }

    /** As {@link #deferImpulse}, for {@code applyLinearAndAngularImpulse}. */
    public static boolean deferLinearAndAngularImpulse(Object pipeline, Object body,
                                                       Vector3dc linear, Vector3dc angular,
                                                       boolean wakeUp) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        Vector3d by = new Vector3d(linear);
        Vector3d around = new Vector3d(angular);
        return deferBodyChange(pipeline, APPLY_LINEAR_AND_ANGULAR_IMPULSE,
            handle -> handle.invoke(pipeline, body, by, around, wakeUp));
    }

    /** As {@link #deferImpulse}, for {@code addLinearAndAngularVelocity}. */
    public static boolean deferVelocityChange(Object pipeline, Object body, Vector3dc linear,
                                              Vector3dc angular) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        Vector3d by = new Vector3d(linear);
        Vector3d around = new Vector3d(angular);
        return deferBodyChange(pipeline, ADD_LINEAR_AND_ANGULAR_VELOCITY,
            handle -> handle.invoke(pipeline, body, by, around));
    }

    /** As {@link #deferImpulse}, for {@code teleport}. */
    public static boolean deferTeleport(Object pipeline, Object body, Vector3dc position,
                                        Quaterniondc orientation) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        Vector3d to = new Vector3d(position);
        Quaterniond facing = new Quaterniond(orientation);
        return deferBodyChange(pipeline, TELEPORT,
            handle -> handle.invoke(pipeline, body, to, facing));
    }

    /** As {@link #deferImpulse}, for {@code wakeUp}. */
    public static boolean deferWakeUp(Object pipeline, Object body) {
        return RegionWorkers.isWorkerThread()
            && deferBodyChange(pipeline, WAKE_UP, handle -> handle.invoke(pipeline, body));
    }

    @FunctionalInterface
    private interface BodyCall {
        void make(MethodHandle method) throws Throwable;
    }

    // False when this worker is replaying its batch, so the guarded call is made at once.
    private static boolean deferBodyChange(Object pipeline, ClassValue<MethodHandle> method,
                                           BodyCall call) {
        MethodHandle handle = method.get(pipeline.getClass());
        return WorkerBatch.defer(pipeline, () -> {
            try {
                call.make(handle);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        });
    }

    private static void applyBlockChange(Object system, SectionPos sectionPos,
                                         LevelChunkSection section, int x, int y, int z,
                                         BlockState oldState, BlockState newState) {
        try {
            HANDLE_BLOCK_CHANGE.get(system.getClass())
                .invokeExact(system, sectionPos, section, x, y, z, oldState, newState);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /**
     * Replaces {@code BlockState.getCollisionShape(BlockGetter, BlockPos)} in Sable's per-state
     * memo ({@code VoxelNeighborhoodState}). The memo asks at {@code BlockPos.ZERO} through the
     * level, so a block whose shape reads its block entity, such as a shulker box, reads the
     * world's origin: on the main thread that can load chunk (0, 0) or wait for its region while
     * Sable's locks are held. An empty getter gives the same answer for every state, as a memo
     * keyed by state assumes.
     */
    public static VoxelShape memoCollisionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos);
    }

    /** As {@link #memoCollisionShape}, for {@code BlockState.isCollisionShapeFullBlock}. */
    public static boolean memoIsCollisionShapeFullBlock(BlockState state, BlockGetter level,
                                                        BlockPos pos) {
        return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, pos);
    }

    /**
     * Replaces the map of physics chunk tickets. The ticket update and the batches workers flush
     * for plot chunks both change it under the system's lock, but a plot loading on the main
     * thread adds its tickets without it.
     */
    public static Map<Object, Object> concurrentMap() {
        return new ConcurrentHashMap<>();
    }

    /**
     * Replaces {@code SubLevelContainer}'s index of sub-levels by id, which the main thread changes
     * as sub-levels come and go while workers look them up. A ConcurrentHashMap throws on a null
     * id; this one finds nothing, as the map it replaces did.
     */
    public static Map<Object, Object> concurrentIndex() {
        return new NullTolerantIndex();
    }

    static final class NullTolerantIndex extends ConcurrentHashMap<Object, Object> {
        @Override
        public Object get(Object key) {
            return key == null ? null : super.get(key);
        }

        @Override
        public Object getOrDefault(Object key, Object defaultValue) {
            return key == null ? defaultValue : super.getOrDefault(key, defaultValue);
        }

        @Override
        public boolean containsKey(Object key) {
            return key != null && super.containsKey(key);
        }

        @Override
        public Object remove(Object key) {
            return key == null ? null : super.remove(key);
        }

        @Override
        public boolean remove(Object key, Object value) {
            return key != null && value != null && super.remove(key, value);
        }
    }

    /**
     * Replaces the sub-level lists of {@code SubLevelContainer}. The main thread adds and removes
     * sub-levels while workers look them up, for entity collisions and explosions.
     */
    public static List<Object> copyOnWriteList() {
        return new CopyOnWriteArrayList<>();
    }

    /**
     * Replaces Sable's filtering iterator over a sub-level list, which reads the list by index and
     * fails if it shrinks meanwhile. This one filters a snapshot taken when it is created.
     */
    public static Iterator<Object> snapshotFilter(Predicate<Object> filter, List<?> list) {
        Object[] items = list.toArray();
        return new Iterator<>() {
            private int index;
            private Object next = this.advance();

            private Object advance() {
                while (this.index < items.length) {
                    Object item = items[this.index++];
                    if (item != null && filter.test(item)) {
                        return item;
                    }
                }
                return null;
            }

            @Override
            public boolean hasNext() {
                return this.next != null;
            }

            @Override
            public Object next() {
                Object item = this.next;
                if (item == null) {
                    throw new NoSuchElementException();
                }
                this.next = this.advance();
                return item;
            }
        };
    }

    /**
     * Guards {@code RapierPhysicsPipeline.add(KinematicContraption)}. Create contraptions add
     * themselves from their entity tick, on a region worker, while the main thread's physics step
     * iterates the pipeline's contraptions. From a worker the call is made again on the main
     * thread once regions are idle. Calls for one contraption keep their order, including a call
     * the main thread makes while one from a worker is still waiting: a contraption unloaded on
     * the main thread right after it added itself on a worker is removed after the add.
     */
    public static boolean deferContraptionAdd(Object pipeline, Object contraption) {
        return deferContraptionChange(CONTRAPTION_ADD, pipeline, contraption);
    }

    /** As {@link #deferContraptionAdd}, for {@code remove(KinematicContraption)}. */
    public static boolean deferContraptionRemove(Object pipeline, Object contraption) {
        return deferContraptionChange(CONTRAPTION_REMOVE, pipeline, contraption);
    }

    // Contraptions with scene changes still to make on the main thread, in order; a key is present
    // only while its queue has calls in it or the main thread is making them.
    private static final ConcurrentHashMap<Identity, Queue<Runnable>> CONTRAPTION_CHANGES =
        new ConcurrentHashMap<>();

    // Set while the replay makes a queued call, which reaches the guarded method again.
    private static final ThreadLocal<Boolean> REPLAYING_CONTRAPTION =
        ThreadLocal.withInitial(() -> false);

    // Compares by identity: a contraption is one entity, whatever its equals says.
    private record Identity(Object object) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Identity identity && identity.object == this.object;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(this.object);
        }
    }

    private static boolean deferContraptionChange(ClassValue<MethodHandle> method,
                                                  Object pipeline, Object contraption) {
        Identity key = new Identity(contraption);
        if (!RegionWorkers.isWorkerThread()) {
            // The replay's own call goes through. Any other waits behind the worker's calls still
            // waiting, or is made at once if there are none; both this and the replay run on the
            // main thread, so the queue cannot empty in between.
            if (REPLAYING_CONTRAPTION.get() || !CONTRAPTION_CHANGES.containsKey(key)) {
                return false;
            }
        }
        MethodHandle handle = method.get(pipeline.getClass());
        Runnable change = () -> {
            boolean replaying = REPLAYING_CONTRAPTION.get();
            REPLAYING_CONTRAPTION.set(true);
            try {
                handle.invokeExact(pipeline, contraption);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            } finally {
                REPLAYING_CONTRAPTION.set(replaying);
            }
        };
        boolean[] first = {false};
        CONTRAPTION_CHANGES.compute(key, (k, queue) -> {
            Queue<Runnable> calls = queue;
            if (calls == null) {
                calls = new ConcurrentLinkedQueue<>();
                first[0] = true;
            }
            calls.add(change);
            return calls;
        });
        if (first[0]) {
            // Global, so it waits for every region: an add from one region and the remove from
            // another are both queued before it runs.
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY,
                () -> applyContraptionChanges(key));
        }
        return true;
    }

    // Makes every queued call for the contraption in order, including calls queued meanwhile.
    private static void applyContraptionChanges(Identity key) {
        Throwable failure = null;
        Queue<Runnable> calls;
        while ((calls = CONTRAPTION_CHANGES.get(key)) != null) {
            failure = runQueued(calls, failure);
            // Atomic with a worker's compute: either its call is in the queue and is made in the
            // next pass, or the key is gone and the worker queues a new replay.
            CONTRAPTION_CHANGES.computeIfPresent(key, (k, queue) -> queue.isEmpty() ? null : queue);
        }
        if (failure != null) {
            rethrow(failure);
        }
    }

    private static void rethrow(Throwable failure) {
        if (failure instanceof RuntimeException e) {
            throw e;
        }
        if (failure instanceof Error e) {
            throw e;
        }
        throw new IllegalStateException(failure);
    }

    // Makes the queued calls until it is empty, every one even if an earlier one fails; returns
    // the first failure, with later ones suppressed in it.
    private static Throwable runQueued(Queue<Runnable> calls, Throwable failure) {
        Throwable first = failure;
        Runnable call;
        while ((call = calls.poll()) != null) {
            try {
                call.run();
            } catch (Throwable t) {
                if (first == null) {
                    first = t;
                } else if (first != t) {
                    first.addSuppressed(t);
                }
            }
        }
        return first;
    }

    private static ClassValue<MethodHandle> bodyMethod(String name, int count) {
        return new ClassValue<>() {
            @Override
            protected MethodHandle computeValue(Class<?> type) {
                for (Method candidate : type.getMethods()) {
                    if (candidate.getName().equals(name) && candidate.getParameterCount() == count
                        && candidate.getParameterTypes()[0].getName().equals(PIPELINE_BODY)) {
                        try {
                            return MethodHandles.publicLookup().unreflect(candidate);
                        } catch (IllegalAccessException e) {
                            throw new IllegalStateException("cannot call Sable's " + type.getName()
                                + "." + name, e);
                        }
                    }
                }
                throw new IllegalStateException("Sable's " + type.getName() + " has no " + name
                    + "(" + PIPELINE_BODY + ", ...)");
            }
        };
    }

    private static ClassValue<MethodHandle> pipelineMethod(String name) {
        return new ClassValue<>() {
            @Override
            protected MethodHandle computeValue(Class<?> type) {
                for (Method candidate : type.getMethods()) {
                    if (candidate.getName().equals(name) && candidate.getParameterCount() == 1
                        && candidate.getParameterTypes()[0].getName()
                            .equals(KINEMATIC_CONTRAPTION)) {
                        try {
                            return MethodHandles.publicLookup().unreflect(candidate)
                                .asType(MethodType.methodType(void.class, Object.class,
                                    Object.class));
                        } catch (IllegalAccessException e) {
                            throw new IllegalStateException("cannot call Sable's " + type.getName()
                                + "." + name, e);
                        }
                    }
                }
                throw new IllegalStateException("Sable's " + type.getName() + " has no " + name
                    + "(" + KINEMATIC_CONTRAPTION + ")");
            }
        };
    }

    /** Replaces {@code Level.getChunk(int, int)} in {@code LevelAccelerator}. */
    public static LevelChunk getChunk(Level level, int chunkX, int chunkZ) {
        if (!(level instanceof ServerLevel serverLevel) || mayLoadChunks()) {
            return level.getChunk(chunkX, chunkZ);
        }
        ChunkAccess chunk = workerChunk(serverLevel, chunkX, chunkZ);
        return chunk instanceof LevelChunk levelChunk ? levelChunk : emptyChunk(serverLevel);
    }

    /** Replaces {@code ServerLevel.getBlockState(BlockPos)} in Sable's physics pipeline. */
    public static BlockState getBlockState(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel) || mayLoadChunks()) {
            return level.getBlockState(pos);
        }
        if (level.isOutsideBuildHeight(pos)) {
            return Blocks.VOID_AIR.defaultBlockState();
        }
        ChunkAccess chunk = workerChunk(serverLevel, pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
    }

    /**
     * Whether a read hook may load a missing chunk. Each runs under a Sable lock that region
     * workers take too (the accelerator's, or the physics system's). A worker cannot load at all:
     * a load needs the main thread, which is waiting for the worker. Nor may the main thread while
     * a region task is in flight: loading can demote a chunk of that region and wait for it to
     * finish, while its worker waits for the lock to flush its batch. Only the main thread submits
     * region tasks, so none can start during its load.
     */
    static boolean mayLoadChunks() {
        return !RegionWorkers.isWorkerThread() && !RegionWorkers.anyTaskInFlight();
    }

    /** Shared per-level empty chunk, like the one Sable returns for plot positions with no plot. */
    public static EmptyLevelChunk emptyChunk(ServerLevel level) {
        return ((LevelRegionIndex.RegionalChunkAccess) level.getChunkSource())
            .tessellate$emptyChunk();
    }

    // Never loads: answers from the chunk map, mod-managed holders and worker chunk resolvers.
    private static ChunkAccess workerChunk(ServerLevel level, int chunkX, int chunkZ) {
        return ((LevelRegionIndex.RegionalChunkAccess) level.getChunkSource())
            .tessellate$getChunkForWorker(chunkX, chunkZ, ChunkStatus.FULL, false);
    }
}
