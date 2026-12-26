package org.texboobcat.tessellate.region;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.Structure;

/** The structures of a level that a map leads to since the level loaded. */
public interface StructureClaims {

    /** Whether this is the first map for the structure that starts in the chunk. */
    boolean tessellate$claim(ChunkPos start, Structure structure);
}
