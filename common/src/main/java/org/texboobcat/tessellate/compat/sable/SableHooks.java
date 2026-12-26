package org.texboobcat.tessellate.compat.sable;

import com.google.common.collect.MapMaker;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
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
import org.joml.Matrix3d;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.texboobcat.tessellate.compat.WorkerBatch;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionLinks;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.RegionPause;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;
import org.texboobcat.tessellate.region.MainThreadCalls;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Queue;
import java.util.Set;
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
        physicsDepth++;
        try {
            beginPause();
            WorkerBatch.enterExclusive(system);
        } catch (RuntimeException | Error e) {
            // The physics tick does not run then, nor exitPhysicsStep.
            endPause();
            throw e;
        }
    }

    private static void beginPause() {
        ServerLevel level = leasedLevel;
        leasedLevel = null;
        if (level != null) {
            Object pipeline = leasedPipeline;
            leasedPipeline = null;
            // A worker that adds the first handle from here on waits. One has done so since the
            // lease if this returns false.
            boolean leasedAll = SableHooks.leasedAll;
            if (!RegionPause.begin(pipeline,
                key -> leasedAll || SCENES_WITH_HANDLES.contains(key)) && !leasedAll) {
                RegionLinks.leaseAll(level);
            }
        }
        if (physicsDepth == 1) {
            // Sable tells the engine about every chunk that loads, which must not be in a step.
            holdsWorkerCalls = MainThreadCalls.hold();
        }
    }

    private static void endPause() {
        if (--physicsDepth == 0) {
            MainThreadCalls.release(holdsWorkerCalls);
            holdsWorkerCalls = false;
            RegionPause.end();
        }
    }

    /** Runs after the step or tick lets the lock go: applies what was postponed or handed over. */
    public static void exitPhysicsStep(Object system) {
        try {
            WorkerBatch.exitExclusive(system);
        } finally {
            endPause();
        }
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
        return deferBodyChange(pipeline, body, APPLY_IMPULSE,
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
        return deferBodyChange(pipeline, body, APPLY_LINEAR_AND_ANGULAR_IMPULSE,
            handle -> handle.invoke(pipeline, body, by, around, wakeUp));
    }

    // Marks a call that comes from a batch, and so has been counted.
    private static final class BatchedVector extends Vector3d {
        BatchedVector(Vector3dc vector) {
            super(vector);
        }
    }

    /**
     * As {@link #deferImpulse}, for {@code addLinearAndAngularVelocity}. A worker that asks for the
     * velocity sees the change from now on, whichever thread makes it.
     */
    public static boolean deferVelocityChange(Object pipeline, Object body, Vector3dc linear,
                                              Vector3dc angular) {
        boolean worker = RegionWorkers.isWorkerThread();
        if (linear instanceof BatchedVector || !worker && !RegionTracker.parallelAllowed()) {
            return false;
        }
        Vector3d by = new BatchedVector(linear);
        Vector3d around = new Vector3d(angular);
        // Before the batch gets it, which may be full then and run at once.
        VELOCITIES.add(pipeline, body, by, around);
        boolean[] reached = new boolean[1];
        boolean deferred = worker && deferBodyChange(pipeline, body, ADD_LINEAR_AND_ANGULAR_VELOCITY,
            handle -> {
                handle.invoke(pipeline, body, by, around);
                reached[0] = true;
            }, () -> VELOCITIES.made(pipeline, body, by, around, reached[0]));
        if (!deferred) {
            VELOCITIES.made(pipeline, body, by, around, true);
        }
        return deferred;
    }

    /** As {@link #deferImpulse}, for {@code teleport}. */
    public static boolean deferTeleport(Object pipeline, Object body, Vector3dc position,
                                        Quaterniondc orientation) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        Vector3d to = new Vector3d(position);
        Quaterniond facing = new Quaterniond(orientation);
        return deferBodyChange(pipeline, body, TELEPORT,
            handle -> handle.invoke(pipeline, body, to, facing));
    }

    /** As {@link #deferImpulse}, for {@code wakeUp}. */
    public static boolean deferWakeUp(Object pipeline, Object body) {
        return RegionWorkers.isWorkerThread()
            && deferBodyChange(pipeline, body, WAKE_UP,
                handle -> handle.invoke(pipeline, body));
    }

    @FunctionalInterface
    private interface BodyCall {
        void make(MethodHandle method) throws Throwable;
    }

    // False when this worker is replaying its batch, so the guarded call is made at once.
    private static boolean deferBodyChange(Object pipeline, Object body,
                                           ClassValue<MethodHandle> method, BodyCall call) {
        return deferBodyChange(pipeline, body, method, call, () -> { });
    }

    // Runs "after" once the batch is past the call, whether or not it was made.
    private static boolean deferBodyChange(Object pipeline, Object body,
                                           ClassValue<MethodHandle> method, BodyCall call,
                                           Runnable after) {
        MethodHandle handle = method.get(pipeline.getClass());
        return WorkerBatch.defer(pipeline, () -> {
            try {
                // Sable throws for a body that has been removed, here since the call was made.
                if (body == null || !isRemoved(body)) {
                    call.make(handle);
                }
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            } finally {
                after.run();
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
     * fails if it shrinks meanwhile. This one filters a snapshot taken when it is created, and on
     * a worker leaves out the sub-levels that are not near its region: the main thread may be
     * moving those, and the filter reads their bounds.
     */
    public static Iterator<Object> snapshotFilter(Predicate<Object> filter, List<?> list) {
        Object[] items = list.toArray();
        Region limit = RegionLinks.limit();
        return new Iterator<>() {
            private int index;
            private Object next = this.advance();

            private Object advance() {
                while (this.index < items.length) {
                    Object item = items[this.index++];
                    if (item != null && (limit == null || limit.isLinkedTo(item))
                        && filter.test(item)) {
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
            throw unchecked(failure);
        }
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

    private static ClassValue<MethodHandle> objectMethod(String name) {
        return lookup(name, type -> MethodHandles.publicLookup().findVirtual(type, name,
            MethodType.methodType(void.class, Class.forName(SablePatches.PHYSICS_OBJECT, false,
                type.getClassLoader()))));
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

    private static final ClassValue<MethodHandle> GET_LEVEL = getter("getLevel", Level.class);
    private static final Set<Object> SCENES_WITH_HANDLES =
        Collections.newSetFromMap(new MapMaker().weakKeys().makeMap());
    // Main thread only: how deep it is in enterPhysicsStep.
    private static int physicsDepth;
    // Main thread only: whether it holds the calls of workers for the main thread.
    private static boolean holdsWorkerCalls;
    // Main thread only: whether the last lease was for all regions of its level.
    private static boolean leasedAll;
    // Main thread only: set from the lease to the physics tick.
    @Nullable
    private static ServerLevel leasedLevel;
    @Nullable
    private static Object leasedPipeline;
    private static final SableVelocities VELOCITIES = new SableVelocities();
    private static final ClassValue<MethodHandle> GET_LINEAR_VELOCITY =
        bodyMethod("getLinearVelocity", 2);
    private static final ClassValue<MethodHandle> GET_ANGULAR_VELOCITY =
        bodyMethod("getAngularVelocity", 2);
    private static final ClassValue<MethodHandle> ADD_OBJECT = objectMethod("addObject");
    private static final ClassValue<MethodHandle> REMOVE_OBJECT = objectMethod("removeObject");
    private static final ClassValue<MethodHandle> ALL_SUB_LEVELS =
        getter("getAllSubLevels", List.class);
    private static final ClassValue<MethodHandle> PHYSICS_SYSTEM =
        sableGetter("physicsSystem", SablePatches.PHYSICS_SYSTEM);
    private static final ClassValue<MethodHandle> GET_PIPELINE =
        sableGetter("getPipeline", SablePatches.PHYSICS_PIPELINE);
    // Found on Sable's interface where there is one: another mod's body need not be a public class.
    private static final ClassValue<MethodHandle> IS_REMOVED = lookup("isRemoved", type -> {
        Class<?> body = bodyInterface(type);
        return MethodHandles.publicLookup()
            .findVirtual(body == null ? type : body, "isRemoved",
                MethodType.methodType(boolean.class))
            .asType(MethodType.methodType(boolean.class, Object.class));
    });
    private static final ClassValue<MethodHandle> GET_SERVER_LEVEL =
        getter("getLevel", ServerLevel.class);
    private static final ClassValue<MethodHandle> TRANSFORM = lookup("apply", type ->
        MethodHandles.publicLookup()
            .findVirtual(type, "apply", MethodType.methodType(BlockPos.class, BlockPos.class))
            .asType(MethodType.methodType(BlockPos.class, Object.class, BlockPos.class)));
    private static final ClassValue<MethodHandle> GET_SUB_LEVEL =
        plotMethod("getSubLevel", Object.class);
    private static final ClassValue<MethodHandle> IS_VALID = getter("isValid", boolean.class);
    private static final ClassValue<MethodHandle> HANDLE_LINEAR_VELOCITY =
        handleVelocity("getLinearVelocity");
    private static final ClassValue<MethodHandle> HANDLE_ANGULAR_VELOCITY =
        handleVelocity("getAngularVelocity");
    private static final String SPLIT_OF_REMOVED =
        "Sub-level assembly attempted inside plot of already removed sub-level";
    private static final ClassValue<MethodHandle> TICK_HEAT_MAP = getter("tick", void.class);
    private static final ClassValue<MethodHandle> NEW_EMPTY_CHUNK =
        plotMethod("newEmptyChunk", void.class, ChunkPos.class);
    private static final ClassValue<MethodHandle> TO_LOCAL =
        plotMethod("toLocal", ChunkPos.class, ChunkPos.class);
    private static final ClassValue<MethodHandle> GET_CHUNK_HOLDER =
        plotMethod("getChunkHolder", Object.class, ChunkPos.class);

    /**
     * Runs before {@code ServerSubLevelContainer.tick}. It moves and splits sub-levels and ticks
     * their light, all of which the workers of the regions they are in read and change (see
     * {@link SableRegionLinks}). So the main thread first waits for those regions. They stay idle
     * until the level starts its regions, after the entity tracker has looked at the entities on
     * the sub-levels. Other regions keep running.
     */
    public static void leaseLinkedRegions(Object container) {
        if (call(GET_LEVEL, container) instanceof ServerLevel level) {
            Object pipeline = pipelineOf(container);
            leasedLevel = level;
            leasedPipeline = pipeline;
            // If entities tick one at a time, a worker that waits for the end of the physics tick
            // can keep the others from ending theirs, in any level.
            boolean oneAtATime = CompatibilityTicks.serializesEntityTicks();
            leasedAll = oneAtATime || SCENES_WITH_HANDLES.contains(pipeline);
            if (oneAtATime) {
                level.getServer().getAllLevels().forEach(RegionLinks::leaseAll);
            } else if (leasedAll) {
                RegionLinks.leaseAll(level);
            } else {
                RegionLinks.lease(level);
            }
        }
    }

    /**
     * Runs after {@code ServerSubLevelContainer.tick}, when the sub-levels are where they stay for
     * this tick, and new ones, pieces of split ones and loaded ones are in the container.
     */
    public static void updateLinks(Object container) {
        if (call(GET_LEVEL, container) instanceof ServerLevel level) {
            SableCarry.record(level, (List<?>) call(ALL_SUB_LEVELS, container));
            RegionLinks.update(level);
        }
    }

    /**
     * Runs when {@code RapierPhysicsPipeline} adds a constraint, rope or box. Whoever holds one can
     * call the physics engine through it from any region, past {@link #deferImpulse} and the like,
     * so from now on the main thread waits for all regions of the level before the physics tick.
     * One that runs already has not, so a worker first waits for its end. In the library the two
     * could block each other for good: it takes its locks in one order in the step and in another
     * to add a joint.
     */
    public static void handleAdded(Object pipeline) {
        SCENES_WITH_HANDLES.add(pipeline);
        // The physics tick waits for a worker that runs its batch.
        if (!WorkerBatch.isRunning()) {
            RegionPause.await(pipeline);
        }
    }

    /**
     * Guards {@code SubLevelPhysicsSystem.addObject}, for ropes, boxes and what other mods have
     * like that. Sable lists the object before it has its handle, and block changes wake all
     * listed ones near them, so a worker does it under the lock that those are applied under. It
     * waits for the physics tick before the object is listed; see {@link #handleAdded}.
     */
    public static boolean addObject(Object system, Object object) {
        return changeObjects(system, object, ADD_OBJECT);
    }

    /** As {@link #addObject}, for {@code removeObject}. */
    public static boolean removeObject(Object system, Object object) {
        return changeObjects(system, object, REMOVE_OBJECT);
    }

    private static boolean changeObjects(Object system, Object object,
                                         ClassValue<MethodHandle> method) {
        if (!RegionWorkers.isWorkerThread() || WorkerBatch.isRunning()) {
            return false;
        }
        Object pipeline = call(GET_PIPELINE, system);
        handleAdded(pipeline);
        Runnable change = () -> {
            try {
                method.get(system.getClass()).invoke(system, object);
            } catch (Throwable t) {
                throw unchecked(t);
            }
        };
        // In a physics tick, also of another level, runUnder leaves it to the caller. So again if
        // one began since the wait. Twice without one, and the main thread waits for this region.
        for (int without = 0; without < 2; ) {
            without = RegionPause.awaitAny(pipeline) ? 0 : without + 1;
            if (WorkerBatch.runUnder(system, change)) {
                return true;
            }
        }
        return false;
    }

    /** Replaces the set of those objects, which the main thread looks through without a lock. */
    public static Set<Object> concurrentSet() {
        return ConcurrentHashMap.newKeySet();
    }

    /**
     * Guards {@code RapierPhysicsPipeline.handleBlockChange}, which works out the shape of the
     * block and its six neighbours again and sends all seven to the physics engine. That gives what
     * the engine has already if physics cannot tell the two states apart, as with most redstone.
     */
    public static boolean skipUnseenChange(Object pipeline, SectionPos sectionPos,
                                           LevelChunkSection section, int x, int y, int z,
                                           BlockState oldState, BlockState newState) {
        return SableBlockPhysics.looksTheSame(pipeline, oldState, newState);
    }

    /**
     * Runs when {@code ServerSubLevelContainer.tick} returns. Not when it throws: a sub-level it
     * was removing may then be listed without a body, and before Sable 2.0 asking Rapier about that
     * one ends the process.
     */
    public static void recordVelocities(Object container) {
        // Only workers read them.
        if (RegionTracker.parallelAllowed()
            && call(GET_LEVEL, container) instanceof ServerLevel) {
            recordVelocities(pipelineOf(container), (List<?>) call(ALL_SUB_LEVELS, container));
        }
    }

    private static Object pipelineOf(Object container) {
        return call(GET_PIPELINE, call(PHYSICS_SYSTEM, container));
    }

    static void recordVelocities(Object pipeline, List<?> subLevels) {
        MethodHandle linear = GET_LINEAR_VELOCITY.get(pipeline.getClass());
        MethodHandle angular = GET_ANGULAR_VELOCITY.get(pipeline.getClass());
        // No batch may change a velocity between the read and the record of it.
        WorkerBatch.runAhead(pipeline, () ->
            VELOCITIES.record(pipeline, subLevels, SableHooks::isRemoved,
                (body, into) -> readVelocity(linear, pipeline, body, into),
                (body, into) -> readVelocity(angular, pipeline, body, into)));
    }

    private static void readVelocity(MethodHandle getter, Object pipeline, Object body,
                                     Vector3d into) {
        try {
            getter.invoke(pipeline, body, into);
        } catch (Throwable t) {
            throw unchecked(t);
        }
    }

    /**
     * Guards {@code RapierPhysicsPipeline.getLinearVelocity}. On a worker, {@code into} gets the
     * velocity as of the end of the last physics tick, with what workers added to it since; see
     * {@link SableVelocities}.
     */
    public static boolean linearVelocity(Object pipeline, Object body, Vector3d into) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        VELOCITIES.linear(pipeline, body, into);
        return true;
    }

    /** As {@link #linearVelocity}, for {@code getAngularVelocity}. */
    public static boolean angularVelocity(Object pipeline, Object body, Vector3d into) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        VELOCITIES.angular(pipeline, body, into);
        return true;
    }

    /**
     * Guards {@code SubLevelAssemblyHelper.moveBlocks}, and never skips it. It changes the chunks
     * the blocks come from and go to directly, past the wait that {@code Level.setBlock} has on the
     * main thread.
     */
    public static boolean leaseMovedBlocks(ServerLevel level, Object transform,
                                           Iterable<BlockPos> blocks) {
        if (RegionWorkers.isWorkerThread() || !RegionWorkers.anyTaskInFlight()) {
            return false;
        }
        LongSet from = new LongOpenHashSet();
        LongSet to = new LongOpenHashSet();
        MethodHandle apply = TRANSFORM.get(transform.getClass());
        try {
            for (BlockPos pos : blocks) {
                from.add(ChunkPos.asLong(pos));
                to.add(ChunkPos.asLong((BlockPos) apply.invokeExact(transform, pos)));
            }
        } catch (Throwable t) {
            throw unchecked(t);
        }
        leaseChunks(level, from);
        if (call(GET_SERVER_LEVEL, transform) instanceof ServerLevel target) {
            leaseChunks(target, to);
        }
        return false;
    }

    private static void leaseChunks(ServerLevel level, LongSet chunks) {
        LevelRegionIndex index = RegionTracker.index(level);
        if (index != null) {
            chunks.forEach(index::leaseChunk);
        }
    }

    /**
     * Replaces {@code newEmptyChunk} in {@code LevelPlot.expandIfNecessary}. Adding a chunk changes
     * the level's chunk map, tells the entity storage and the region tracking about it and fires
     * the load event, so for a worker's block change the main thread does it once the region is
     * idle.
     */
    public static void newPlotChunk(Object plot, ChunkPos pos) {
        if (!RegionWorkers.isWorkerThread()) {
            addPlotChunk(plot, pos);
            return;
        }
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, () -> {
            // Several blocks can ask for one chunk, and the sub-level can be gone by now.
            if (!isRemoved(call(GET_SUB_LEVEL, plot)) && !hasChunk(plot, pos)) {
                addPlotChunk(plot, pos);
            }
        });
    }

    private static boolean hasChunk(Object plot, ChunkPos pos) {
        try {
            ChunkPos local = (ChunkPos) TO_LOCAL.get(plot.getClass()).invokeExact(plot, pos);
            Object holder = GET_CHUNK_HOLDER.get(plot.getClass()).invokeExact(plot, local);
            return holder != null;
        } catch (Throwable t) {
            throw unchecked(t);
        }
    }

    private static void addPlotChunk(Object plot, ChunkPos pos) {
        try {
            NEW_EMPTY_CHUNK.get(plot.getClass()).invokeExact(plot, pos);
        } catch (Throwable t) {
            throw unchecked(t);
        }
    }

    /**
     * Replaces the tick of the heat map in {@code ServerSubLevel.tick}, which splits off the parts
     * of a sub-level that no longer hold together, one after the other. A sub-level that has no
     * mass left loses all its blocks, and that can come with one part, or before the first. Sable
     * throws for the next part then, with or without parallel ticking, and the server stops.
     * There is nothing left to split off, and the heat map has forgotten the parts already.
     */
    public static void splitSubLevel(Object heatMap) {
        try {
            TICK_HEAT_MAP.get(heatMap.getClass()).invokeExact(heatMap);
        } catch (Throwable t) {
            if (!(t instanceof RuntimeException) || !SPLIT_OF_REMOVED.equals(t.getMessage())) {
                throw unchecked(t);
            }
        }
    }

    /**
     * Replaces the reads of a sub-level's velocity in {@code SubLevelSerializer.serialize}. One that
     * has lost its last block is there until the next tick, but its body is not. Sable 2.0 and later
     * throw for it, with or without parallel ticking, and an autosave then stops the server.
     */
    public static Vector3d savedLinearVelocity(Object handle, Vector3d into) {
        return savedVelocity(HANDLE_LINEAR_VELOCITY, handle, into);
    }

    /** As {@link #savedLinearVelocity}. */
    public static Vector3d savedAngularVelocity(Object handle, Vector3d into) {
        return savedVelocity(HANDLE_ANGULAR_VELOCITY, handle, into);
    }

    private static Vector3d savedVelocity(ClassValue<MethodHandle> velocity, Object handle,
                                          Vector3d into) {
        if (!(boolean) call(IS_VALID, handle)) {
            return into.zero();
        }
        try {
            return (Vector3d) velocity.get(handle.getClass()).invokeExact(handle, into);
        } catch (Throwable t) {
            throw unchecked(t);
        }
    }

    /**
     * Guards {@code SubLevelPhysicsSystem.updateMassDataFromBlockChange}: skips a sub-level that is
     * gone. Sable makes the call only while the sub-level is there, but a worker's change waits in
     * its batch, and a later one can take the last block. Rapier's body is then gone, and Sable
     * throws when it notifies the pipeline of the new mass.
     */
    public static boolean skipRemoved(Object system, Object subLevel, BlockPos pos,
                                      BlockState oldState, BlockState newState, boolean notify) {
        return notify && subLevel != null && isRemoved(subLevel);
    }

    private static final ThreadLocal<double[]> POSE_BUFFER = new ThreadLocal<>();

    /**
     * Wraps reads of the array that Rapier writes a pose or velocity to, one per level. A worker
     * reads a sub-level's pose when a block change of its batch moves the center of mass.
     */
    public static double[] poseBuffer(double[] shared) {
        if (!RegionWorkers.isWorkerThread()) {
            return shared;
        }
        double[] own = POSE_BUFFER.get();
        if (own == null || own.length != shared.length) {
            own = new double[shared.length];
            POSE_BUFFER.set(own);
        }
        return own;
    }

    private static final ClassValue<MethodHandle> GET_PLOT =
        sableGetter("getPlot", SablePatches.LEVEL_PLOT);
    private static final ClassValue<MethodHandle> PLOT_BOUNDS =
        sableGetter("getBoundingBox", "dev.ryanhcode.sable.companion.math.BoundingBox3ic");
    private static final ClassValue<MethodHandle> MIN_X = getter("minX", int.class);
    private static final ClassValue<MethodHandle> MIN_Y = getter("minY", int.class);
    private static final ClassValue<MethodHandle> MIN_Z = getter("minZ", int.class);
    private static final ClassValue<MethodHandle> MAX_X = getter("maxX", int.class);
    private static final ClassValue<MethodHandle> MAX_Y = getter("maxY", int.class);
    private static final ClassValue<MethodHandle> MAX_Z = getter("maxZ", int.class);

    /**
     * Replaces {@code BlockPos.betweenClosed} where Sable collides an entity with a sub-level: the
     * same without the air around the sub-level's blocks, if there is much of it. Not on a client,
     * which learns the bounds only after the blocks.
     */
    public static Iterable<BlockPos> collisionBlocks(BlockPos min, BlockPos max, Object subLevel) {
        if (SableCollisionBox.isSmall(min, max)
            || !(call(GET_LEVEL, subLevel) instanceof ServerLevel)) {
            return BlockPos.betweenClosed(min, max);
        }
        SableCollisionBox.Bounds bounds = SableCollisionBox.boundsFor(RegionLinks.limit(),
            subLevel, SableHooks::boundsOf);
        return bounds == null ? BlockPos.betweenClosed(min, max) : bounds.within(min, max);
    }

    static SableCollisionBox.Bounds boundsOf(Object subLevel) {
        Object bounds = call(PLOT_BOUNDS, call(GET_PLOT, subLevel));
        return new SableCollisionBox.Bounds((int) call(MIN_X, bounds), (int) call(MIN_Y, bounds),
            (int) call(MIN_Z, bounds), (int) call(MAX_X, bounds), (int) call(MAX_Y, bounds),
            (int) call(MAX_Z, bounds));
    }

    private static final ThreadLocal<Matrix3d> SCRATCH_MATRIX =
        ThreadLocal.withInitial(Matrix3d::new);
    private static final ThreadLocal<Vector3d> SCRATCH_VECTOR =
        ThreadLocal.withInitial(Vector3d::new);

    /** Wraps reads of the matrix that Sable works out the lift of all floating blocks in. */
    public static Matrix3d scratchMatrix(Matrix3d shared) {
        return RegionWorkers.isWorkerThread() ? SCRATCH_MATRIX.get() : shared;
    }

    /** As {@link #scratchMatrix}, for the vector. */
    public static Vector3d scratchVector(Vector3d shared) {
        return RegionWorkers.isWorkerThread() ? SCRATCH_VECTOR.get() : shared;
    }

    private static final ThreadLocal<Object> SCRATCH_VECTORS = new ThreadLocal<>();

    /** The worker's own copy of a level's scratch vectors. They hold nothing between two uses. */
    public static Object scratchVectors(Object shared) {
        if (!RegionWorkers.isWorkerThread()) {
            return shared;
        }
        Object own = SCRATCH_VECTORS.get();
        if (own == null) {
            try {
                own = shared.getClass().getConstructor().newInstance();
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("cannot copy Sable's " + shared.getClass(), e);
            }
            SCRATCH_VECTORS.set(own);
        }
        return own;
    }

    private static Class<?> bodyInterface(Class<?> type) {
        for (Class<?> each = type; each != null; each = each.getSuperclass()) {
            for (Class<?> implemented : each.getInterfaces()) {
                if (implemented.getName().equals(PIPELINE_BODY)) {
                    return implemented;
                }
                Class<?> extended = bodyInterface(implemented);
                if (extended != null) {
                    return extended;
                }
            }
        }
        return null;
    }

    private static boolean isRemoved(Object body) {
        return (boolean) call(IS_REMOVED, body);
    }

    private static Object call(ClassValue<MethodHandle> getter, Object of) {
        try {
            return getter.get(of.getClass()).invoke(of);
        } catch (Throwable t) {
            throw unchecked(t);
        }
    }

    private static RuntimeException unchecked(Throwable t) {
        if (t instanceof Error e) {
            throw e;
        }
        return t instanceof RuntimeException e ? e : new IllegalStateException(t);
    }

    // Not Class.getMethod: it loads the classes in the signatures of all of the class's methods.
    // Sable's container has one that takes a ClientLevel, which a dedicated server refuses to load,
    // and a body can be any mod's entity.
    private static ClassValue<MethodHandle> getter(String name, Class<?> result) {
        return lookup(name, type -> MethodHandles.publicLookup()
            .findVirtual(type, name, MethodType.methodType(result))
            .asType(MethodType.methodType(result, Object.class)));
    }

    private static ClassValue<MethodHandle> handleVelocity(String name) {
        return lookup(name, type -> MethodHandles.publicLookup()
            .findVirtual(type, name, MethodType.methodType(Vector3d.class, Vector3d.class))
            .asType(MethodType.methodType(Vector3d.class, Object.class, Vector3d.class)));
    }

    // As above, for a getter that returns one of Sable's classes.
    private static ClassValue<MethodHandle> sableGetter(String name, String result) {
        return lookup(name, type -> MethodHandles.publicLookup()
            .findVirtual(type, name, MethodType.methodType(
                Class.forName(result, false, type.getClassLoader())))
            .asType(MethodType.methodType(Object.class, Object.class)));
    }

    // Some of the plot's methods return Sable's classes. None takes or returns a client class.
    private static ClassValue<MethodHandle> plotMethod(String name, Class<?> result,
                                                       Class<?>... parameters) {
        return lookup(name, type -> MethodHandles.publicLookup()
            .unreflect(type.getMethod(name, parameters))
            .asType(MethodType.methodType(result, parameters)
                .insertParameterTypes(0, Object.class)));
    }

    @FunctionalInterface
    private interface Finder {
        MethodHandle find(Class<?> type) throws ReflectiveOperationException;
    }

    private static ClassValue<MethodHandle> lookup(String name, Finder finder) {
        return new ClassValue<>() {
            @Override
            protected MethodHandle computeValue(Class<?> type) {
                try {
                    return finder.find(type);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Sable's " + type.getName() + " has no "
                        + name, e);
                }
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
