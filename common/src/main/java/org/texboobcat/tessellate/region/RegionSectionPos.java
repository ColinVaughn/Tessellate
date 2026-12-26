package org.texboobcat.tessellate.region;

// Packed 2D coordinates of a section, a square of 2^shift x 2^shift chunks and the unit of region
// ownership. Free of Minecraft types for unit tests.
public final class RegionSectionPos {

    private RegionSectionPos() {
    }

    public static long pack(int sectionX, int sectionZ) {
        return ((long) sectionX << 32) | (sectionZ & 0xFFFFFFFFL);
    }

    public static int x(long packed) {
        return (int) (packed >> 32);
    }

    public static int z(long packed) {
        return (int) packed;
    }

    // Shifts rather than divides: chunk -1 with shift 2 is in section -1, but -1 / 4 is 0.
    public static long fromChunk(int chunkX, int chunkZ, int shift) {
        return pack(chunkX >> shift, chunkZ >> shift);
    }

    // Takes the encoding of ChunkPos#asLong: x in the low 32 bits, z in the high 32 bits.
    public static long fromChunkLong(long chunkPos, int shift) {
        return fromChunk((int) chunkPos, (int) (chunkPos >> 32), shift);
    }

    // Chebyshev (chessboard) distance, the metric that defines section adjacency.
    public static int chebyshev(long a, long b) {
        return Math.max(Math.abs(x(a) - x(b)), Math.abs(z(a) - z(b)));
    }

    static boolean isWithin(long packed, long minX, long maxX, long minZ, long maxZ) {
        int x = x(packed);
        int z = z(packed);
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public static String toString(long packed) {
        return "[" + x(packed) + ", " + z(packed) + "]";
    }
}
