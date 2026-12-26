package org.texboobcat.tessellate.compat.sable;

import com.google.common.collect.MapMaker;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import javax.annotation.Nullable;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The velocities of the bodies in each physics pipeline, for region workers. The main thread
 * records them once a tick, after the physics, so that a worker never asks Rapier: before Sable
 * 2.0 it has no lock, and since then the worker would wait for a step that may wait for the
 * worker's region. What was added to them since then counts too.
 */
final class SableVelocities {

    /** Reads one of a body's velocities from the physics engine into the vector. */
    @FunctionalInterface
    interface Reader {
        void read(Object body, Vector3d into);
    }

    // Never changed once other threads can see it. "waiting" is what workers have added that is still
    // in their batches, in "changes" calls. "made" is what reached the engine since the record.
    private record Motion(Vector3d linear, Vector3d angular, Vector3d madeLinear,
                          Vector3d madeAngular, Vector3d waitingLinear, Vector3d waitingAngular,
                          int changes) {

        Motion(Vector3d linear, Vector3d angular) {
            this(linear, angular, NONE, NONE, NONE, NONE, 0);
        }

        Motion add(Vector3dc byLinear, Vector3dc byAngular) {
            return new Motion(this.linear, this.angular, this.madeLinear, this.madeAngular,
                this.waitingLinear.add(byLinear, new Vector3d()),
                this.waitingAngular.add(byAngular, new Vector3d()), this.changes + 1);
        }

        Motion made(Vector3dc byLinear, Vector3dc byAngular, boolean reached) {
            // Back to exactly nothing after the last one.
            boolean last = this.changes == 1;
            return new Motion(this.linear, this.angular,
                reached ? this.madeLinear.add(byLinear, new Vector3d()) : this.madeLinear,
                reached ? this.madeAngular.add(byAngular, new Vector3d()) : this.madeAngular,
                last ? NONE : this.waitingLinear.sub(byLinear, new Vector3d()),
                last ? NONE : this.waitingAngular.sub(byAngular, new Vector3d()),
                this.changes - 1);
        }

        Motion recorded(Vector3d along, Vector3d around) {
            return this.madeLinear == NONE && this.madeAngular == NONE
                && this.linear.equals(along) && this.angular.equals(around) ? this
                : new Motion(new Vector3d(along), new Vector3d(around), NONE, NONE,
                    this.waitingLinear, this.waitingAngular, this.changes);
        }
    }

    // Before AT_REST, which uses it.
    private static final Vector3d NONE = new Vector3d();
    private static final Motion AT_REST = new Motion(NONE, NONE);

    // Weak keys compare by identity. No value refers to its key.
    private final Map<Object, Map<Object, Motion>> pipelines = new MapMaker().weakKeys().makeMap();

    private Map<Object, Motion> bodies(Object pipeline) {
        Map<Object, Motion> bodies = this.pipelines.get(pipeline);
        return bodies != null ? bodies : this.pipelines.computeIfAbsent(pipeline,
            key -> new MapMaker().weakKeys().makeMap());
    }

    void linear(Object pipeline, Object body, Vector3d into) {
        Motion motion = this.motion(pipeline, body);
        into.set(motion.linear).add(motion.madeLinear).add(motion.waitingLinear);
    }

    void angular(Object pipeline, Object body, Vector3d into) {
        Motion motion = this.motion(pipeline, body);
        into.set(motion.angular).add(motion.madeAngular).add(motion.waitingAngular);
    }

    /** The velocity of a body changes. The engine gets that with a batch, or see {@link #made}. */
    void add(Object pipeline, @Nullable Object body, Vector3dc linear, Vector3dc angular) {
        if (body == null) {
            return;
        }
        this.bodies(pipeline).compute(body, (key, motion) ->
            (motion == null ? AT_REST : motion).add(linear, angular));
    }

    /**
     * The change is not, or no longer, in a batch. It {@code reached} the engine, or was dropped.
     * The caller holds the lock of the batch, as whoever calls {@link #record} does, or it is the
     * same thread.
     */
    void made(Object pipeline, @Nullable Object body, Vector3dc linear, Vector3dc angular,
              boolean reached) {
        if (body == null) {
            return;
        }
        // Not there any more once the body was removed.
        this.bodies(pipeline).computeIfPresent(body, (key, motion) -> motion.changes == 0
            ? motion : motion.made(linear, angular, reached));
    }

    // At rest if it joined the scene in this tick. Asking adds a body that is not a sub-level, such
    // as another mod's box, to those that are recorded.
    private Motion motion(Object pipeline, Object body) {
        Map<Object, Motion> bodies = this.bodies(pipeline);
        Motion motion = bodies.get(body);
        if (motion != null) {
            return motion;
        }
        motion = bodies.putIfAbsent(body, AT_REST);
        return motion == null ? AT_REST : motion;
    }

    /**
     * Records the velocities of the sub-levels and of the other bodies workers asked for. Main
     * thread only. Rapier must not be asked about a removed body.
     */
    void record(Object pipeline, Iterable<?> subLevels, Predicate<Object> removed, Reader linear,
                Reader angular) {
        Map<Object, Motion> bodies = this.bodies(pipeline);
        for (Object subLevel : subLevels) {
            bodies.putIfAbsent(subLevel, AT_REST);
        }
        Vector3d along = new Vector3d();
        Vector3d around = new Vector3d();
        for (Map.Entry<Object, Motion> entry : bodies.entrySet()) {
            Object body = entry.getKey();
            if (removed.test(body)) {
                bodies.remove(body);
                continue;
            }
            linear.read(body, along);
            angular.read(body, around);
            bodies.computeIfPresent(body, (key, last) -> last.recorded(along, around));
        }
    }
}
