package org.texboobcat.tessellate.region;

/**
 * Two places far apart in a level that belong together, such as a moving structure's own chunks and
 * the part of the world it is in: whatever ticks near either also reads and changes the other. All
 * regions near one of the two are one region.
 *
 * Both are rectangles of cells, ends included. {@code owner} is what the link stands for, compared
 * by identity.
 */
public record RegionLink(Object owner, Cells home, Cells away) {

    public record Cells(int minX, int minZ, int maxX, int maxZ) {

        /** The cells that hold the given blocks. */
        public static Cells ofBlocks(double minX, double minZ, double maxX, double maxZ,
                                     int sectionShift) {
            return new Cells(cell(minX, sectionShift), cell(minZ, sectionShift),
                cell(maxX, sectionShift), cell(maxZ, sectionShift));
        }

        private static int cell(double block, int sectionShift) {
            return (int) Math.floor(block) >> 4 + sectionShift;
        }

        boolean within(int radius, Cells other) {
            return (long) this.minX - radius <= other.maxX && (long) other.minX - radius <= this.maxX
                && (long) this.minZ - radius <= other.maxZ && (long) other.minZ - radius <= this.maxZ;
        }

        boolean contains(Cells other) {
            return this.minX <= other.minX && this.maxX >= other.maxX
                && this.minZ <= other.minZ && this.maxZ >= other.maxZ;
        }

        private Cells grown(int by) {
            return new Cells(this.minX - by, this.minZ - by, this.maxX + by, this.maxZ + by);
        }

        // So that something on the border between two cells does not change the regions each time
        // it moves by a block.
        Cells settle(Cells next) {
            return this.contains(next) && next.grown(1).contains(this) ? this : next;
        }
    }

    RegionLink settle(RegionLink next) {
        return new RegionLink(next.owner, this.home.settle(next.home), this.away.settle(next.away));
    }

    boolean within(int radius, RegionLink other) {
        return this.home.within(radius, other.home) || this.home.within(radius, other.away)
            || this.away.within(radius, other.home) || this.away.within(radius, other.away);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof RegionLink link && link.owner == this.owner
            && link.home.equals(this.home) && link.away.equals(this.away);
    }

    @Override
    public int hashCode() {
        return System.identityHashCode(this.owner) * 31 + this.away.hashCode();
    }
}
