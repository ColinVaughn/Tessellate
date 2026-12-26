package org.texboobcat.tessellate.region;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import javax.annotation.Nullable;

/**
 * Keeps entities on what carries them, such as a moving structure, while their region is behind.
 *
 * The main thread moves the structure once per server tick, and an entity on it moves along when it
 * ticks. An entity of a slow region can miss a server tick and tick twice in a later one, or tick
 * only every few server ticks. It would miss some of the movements and get others twice.
 */
public final class CarriedEntities {

    /** What moves entities along, once for each of their ticks. */
    @FunctionalInterface
    public interface Carrier {
        /**
         * Moves an entity, right before its tick, to where it would be had it ticked once in each link
         * tick. It last ticked in {@code last}. If that is {@code now}, it is about to get the
         * movement of {@code now} again. Otherwise it missed those between the two. If it was
         * teleported in {@code last}, it may not be on what carried it any more.
         */
        void adjust(Entity entity, int last, int now, boolean teleported);
    }

    /** Implemented by every entity. */
    public interface Ticked {
        Progress tessellate$progress();
    }

    /** The last tick of an entity. */
    public static final class Progress {

        // The link tick that it was in. 0 if none.
        private int tick;
        // The one it was put in its place in, if that was after its own. 0 if not.
        private int placed;
        // Whether something else, such as an event, has kept it from ticking since beforeTick.
        private boolean cancelled;
        private boolean movedAlong;
        private boolean teleported;
        // The tick to adjust it from once its tick is sure to happen, or 0 if it needs nothing.
        private int adjustFrom;
        private boolean adjustTeleported;

        private void begin(int now) {
            this.tick = now;
            this.placed = 0;
            this.cancelled = true;
            this.teleported = false;
            this.adjustFrom = 0;
        }

        /**
         * The entity really ticks now. Living entities are moved along at the end of
         * {@code LivingEntity.travel}. Some never get there, such as a fish in water, and stay
         * behind in a fast region too.
         */
        void ticks(boolean living) {
            this.cancelled = false;
            this.movedAlong = !living;
            this.adjustFrom = 0;
        }

        /** The entity reached the end of {@code LivingEntity.travel}. */
        public void travelled() {
            this.movedAlong = true;
        }

        /**
         * It is somewhere else now, where it should be as of {@code now}.
         */
        void teleport(int now) {
            if (this.tick != 0) {
                this.placed = this.tick == now ? 0 : now;
                this.cancelled = false;
                this.teleported = true;
                // An event has teleported it right before its tick.
                this.adjustFrom = 0;
            }
        }

        /**
         * It was moved relative to where it was, so it is still to be moved along as much as
         * before, {@code since} then.
         */
        void teleportRelative(Progress since, boolean moved) {
            this.tick = since.tick;
            this.placed = since.placed;
            this.cancelled = since.cancelled;
            this.teleported = since.teleported || moved;
            this.adjustFrom = since.adjustFrom;
            this.adjustTeleported = since.adjustTeleported || moved;
        }

        Progress copy() {
            Progress copy = new Progress();
            copy.tick = this.tick;
            copy.placed = this.placed;
            copy.cancelled = this.cancelled;
            copy.teleported = this.teleported;
            copy.adjustFrom = this.adjustFrom;
            copy.adjustTeleported = this.adjustTeleported;
            return copy;
        }

        int adjustFrom() {
            return this.adjustFrom;
        }

        boolean adjustTeleported() {
            return this.adjustTeleported;
        }

        /** It is about to tick in {@code now}, unless something cancels that. */
        void next(int now) {
            // If it was put there earlier in this very tick, its own tick moves it along as in a
            // fast region, and it has missed nothing.
            int last = this.placed == 0 ? this.tick : Math.min(this.placed, now - 1);
            boolean wasTeleported = this.teleported;
            // Something that cancels its ticks keeps it from being moved along too.
            boolean adjusts = this.movedAlong && !this.cancelled && needsAdjusting(last, now);
            begin(now);
            if (adjusts) {
                this.adjustFrom = last;
                this.adjustTeleported = wasTeleported;
            }
        }
    }

    @Nullable
    private static volatile Carrier carrier;

    private CarriedEntities() {
    }

    /** Returns the carrier before. */
    @Nullable
    public static Carrier register(@Nullable Carrier newCarrier) {
        Carrier before = carrier;
        carrier = newCarrier;
        return before;
    }

    /**
     * Main thread: the link tick that the next {@link RegionLinks#update} starts, or 0 if the level
     * has no regions. Movements since the last one belong to it.
     */
    public static int nextTick(ServerLevel level) {
        LevelRegionIndex index = RegionTracker.index(level);
        return index == null ? 0 : index.linkTick() + 1;
    }

    /** Before the tick of an entity that rides on nothing, which may still be cancelled. */
    public static void beforeTick(ServerLevel level, Entity entity) {
        LevelRegionIndex index = carrier == null ? null : RegionTracker.index(level);
        if (index != null) {
            ((Ticked) entity).tessellate$progress().next(index.linkTick());
        }
    }

    /** The entity's own tick starts, which nothing has cancelled. */
    public static void ticks(Entity entity) {
        Progress progress = ((Ticked) entity).tessellate$progress();
        Carrier current = carrier;
        int last = progress.adjustFrom;
        // A player's client moves the player.
        if (last != 0 && current != null && !(entity instanceof ServerPlayer)) {
            current.adjust(entity, last, progress.tick, progress.adjustTeleported);
            // It is as if it had been there all along.
            entity.setOldPosAndRot();
        }
        progress.ticks(entity instanceof LivingEntity);
    }

    /** The tick of a passenger starts, which moves with its vehicle. */
    public static void beforePassengerTick(ServerLevel level, Entity passenger) {
        LevelRegionIndex index = carrier == null ? null : RegionTracker.index(level);
        if (index != null) {
            ((Ticked) passenger).tessellate$progress().begin(index.linkTick());
            ticks(passenger);
        }
    }

    /** The entity is about to be put somewhere else in its level. */
    public static void teleported(Entity entity) {
        Progress progress = ((Ticked) entity).tessellate$progress();
        if (carrier != null && progress.tick != 0 && entity.level() instanceof ServerLevel level) {
            LevelRegionIndex index = RegionTracker.index(level);
            if (index != null) {
                progress.teleport(index.linkTick());
            }
        }
    }

    /**
     * Runs a command that teleports an entity, {@code relative} if to a place worked out from where
     * the entity is. Only the command knows that.
     */
    public static void teleporting(Entity entity, boolean relative, Runnable teleport) {
        Vec3 before = entity.position();
        Progress progress = ((Ticked) entity).tessellate$progress();
        Progress since = progress.copy();
        teleport.run();
        if (relative) {
            progress.teleportRelative(since, !entity.position().equals(before));
        } else {
            // Also if it was there already.
            teleported(entity);
        }
    }

    /** The entity no longer ticks, so it is not moved for anything until its next tick. */
    public static void forget(Entity entity) {
        ((Ticked) entity).tessellate$progress().tick = 0;
    }

    // The entity may come from a level that has had more ticks.
    static boolean needsAdjusting(int last, int now) {
        return last != 0 && last <= now && last != now - 1;
    }
}
