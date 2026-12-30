package org.texboobcat.tessellate.region;

import net.minecraft.world.phys.AABB;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReferenceArray;

/**
 * Finds parts of large entities by position. NeoForge compares every entity search with every part
 * in the level.
 *
 * <p>The level is divided into columns of 32 by 32 blocks, which share a fixed number of buckets. A
 * part is in the bucket of each column its box touches. Any thread may search while others add,
 * move and remove parts.
 */
public final class PartIndex {

    public interface Part {
        AABB getBoundingBox();

        @Nullable
        Place tessellate$place();

        void tessellate$setPlace(@Nullable Place place);
    }

    private static final int COLUMN_BITS = 5;
    private static final int MOST_COLUMNS = 4;
    private static final int BUCKETS = 1024;
    private static final int ATTEMPTS = 3;
    private static final Part[] NONE = {};

    private final AtomicReferenceArray<Part[]> buckets = new AtomicReferenceArray<>(BUCKETS);
    // Parts whose box spans too many columns, or that are in another index too.
    private volatile Part[] everywhere = NONE;
    // Odd while a part moves. A search visits columns one by one, so it could miss a part that
    // changes columns meanwhile, or find it twice.
    private volatile int moves;

    private record Columns(int minX, int minZ, int maxX, int maxZ) {

        static Columns of(AABB box) {
            return new Columns(column(box.minX), column(box.minZ), column(box.maxX),
                column(box.maxZ));
        }

        private static int column(double block) {
            return (int) Math.floor(block) >> COLUMN_BITS;
        }

        boolean areOf(AABB box) {
            return this.minX == column(box.minX) && this.minZ == column(box.minZ)
                && this.maxX == column(box.maxX) && this.maxZ == column(box.maxZ);
        }

        boolean areMany() {
            return (long) this.maxX - this.minX >= MOST_COLUMNS
                || (long) this.maxZ - this.minZ >= MOST_COLUMNS;
        }

        int[] buckets() {
            int[] found = new int[(this.maxX - this.minX + 1) * (this.maxZ - this.minZ + 1)];
            int count = 0;
            for (int x = this.minX; x <= this.maxX; x++) {
                for (int z = this.minZ; z <= this.maxZ; z++) {
                    found[count++] = bucket(x, z);
                }
            }
            return found;
        }
    }

    public final class Place {
        private final Part part;
        private volatile Columns columns;

        private Place(Part part, Columns columns) {
            this.part = part;
            this.columns = columns;
        }

        /** Must be called whenever the part's box changes. */
        public void moved(AABB box) {
            if (!this.columns.areOf(box)) {
                move(this, Columns.of(box));
            }
        }

        private PartIndex index() {
            return PartIndex.this;
        }
    }

    synchronized void add(Part part) {
        if (part.tessellate$place() != null) {
            this.everywhere = with(this.everywhere, part);
            return;
        }
        Place place = new Place(part, Columns.of(part.getBoundingBox()));
        put(part, place.columns);
        part.tessellate$setPlace(place);
    }

    synchronized void remove(Part part) {
        this.everywhere = without(this.everywhere, part);
        Place place = part.tessellate$place();
        if (place != null && place.index() == this) {
            part.tessellate$setPlace(null);
            if (!place.columns.areMany()) {
                for (int bucket : place.columns.buckets()) {
                    this.buckets.set(bucket, without(this.buckets.get(bucket), part));
                }
            }
        }
    }

    private synchronized void move(Place place, Columns to) {
        Part part = place.part;
        if (part.tessellate$place() != place) {
            return;
        }
        this.moves++;
        try {
            change(place, place.columns, to);
        } finally {
            this.moves++;
        }
    }

    private void change(Place place, Columns from, Columns to) {
        Part part = place.part;
        put(part, to);
        place.columns = to;
        if (from.areMany()) {
            if (!to.areMany()) {
                this.everywhere = without(this.everywhere, part);
            }
            return;
        }
        int[] kept = to.areMany() ? new int[0] : to.buckets();
        for (int bucket : from.buckets()) {
            if (Arrays.stream(kept).noneMatch(other -> other == bucket)) {
                this.buckets.set(bucket, without(this.buckets.get(bucket), part));
            }
        }
    }

    private void put(Part part, Columns columns) {
        if (columns.areMany()) {
            this.everywhere = with(this.everywhere, part);
            return;
        }
        for (int bucket : columns.buckets()) {
            this.buckets.set(bucket, with(this.buckets.get(bucket), part));
        }
    }

    /**
     * The parts whose boxes touch this one. Null if the box spans too many columns, or if parts
     * keep changing columns on other threads.
     */
    @Nullable
    List<Part> touching(AABB box) {
        int minX = Columns.column(box.minX);
        int minZ = Columns.column(box.minZ);
        int maxX = Columns.column(box.maxX);
        int maxZ = Columns.column(box.maxZ);
        if ((long) maxX - minX >= MOST_COLUMNS || (long) maxZ - minZ >= MOST_COLUMNS) {
            return null;
        }
        Columns columns = new Columns(minX, minZ, maxX, maxZ);
        for (int attempt = 0; attempt < ATTEMPTS; attempt++) {
            int before = this.moves;
            if ((before & 1) == 0) {
                List<Part> found = search(box, columns);
                if (this.moves == before) {
                    return found;
                }
            }
            Thread.onSpinWait();
        }
        return null;
    }

    private List<Part> search(AABB box, Columns columns) {
        List<Part> found = null;
        for (Part part : this.everywhere) {
            if (part.getBoundingBox().intersects(box)) {
                found = add(found, part);
            }
        }
        for (int x = columns.minX(); x <= columns.maxX(); x++) {
            for (int z = columns.minZ(); z <= columns.maxZ(); z++) {
                found = searchColumn(box, columns, x, z, found);
            }
        }
        return found == null ? List.of() : found;
    }

    @Nullable
    private List<Part> searchColumn(AABB box, Columns searched, int x, int z,
                                    @Nullable List<Part> before) {
        Part[] bucket = this.buckets.get(bucket(x, z));
        if (bucket == null) {
            return before;
        }
        List<Part> found = before;
        for (Part part : bucket) {
            if (part.getBoundingBox().intersects(box)
                    && isFirst(part.tessellate$place(), x, z, searched.minX(), searched.minZ())) {
                found = add(found, part);
            }
        }
        return found;
    }

    // Whether this is the first column shared by the part and the search, so each part is found
    // once.
    private static boolean isFirst(@Nullable Place place, int x, int z, int minX, int minZ) {
        if (place == null) {
            return false;
        }
        Columns columns = place.columns;
        return x == Math.max(minX, columns.minX()) && z == Math.max(minZ, columns.minZ());
    }

    private static List<Part> add(@Nullable List<Part> found, Part part) {
        List<Part> list = found == null ? new ArrayList<>() : found;
        list.add(part);
        return list;
    }

    private static int bucket(int x, int z) {
        int hash = x * 0x9E3779B1 + z * 0x85EBCA6B;
        return (hash ^ hash >>> 16) & BUCKETS - 1;
    }

    private static Part[] with(@Nullable Part[] parts, Part part) {
        if (parts == null) {
            return new Part[] {part};
        }
        for (Part other : parts) {
            if (other == part) {
                return parts;
            }
        }
        Part[] more = Arrays.copyOf(parts, parts.length + 1);
        more[parts.length] = part;
        return more;
    }

    private static Part[] without(@Nullable Part[] parts, Part part) {
        if (parts == null) {
            return null;
        }
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == part) {
                Part[] fewer = new Part[parts.length - 1];
                System.arraycopy(parts, 0, fewer, 0, i);
                System.arraycopy(parts, i + 1, fewer, i, fewer.length - i);
                return fewer;
            }
        }
        return parts;
    }
}
