package org.texboobcat.tessellate.compat;

import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;

/** A mod object tied to the block at one position. */
public interface ControllerPlaced {

    @Nullable
    BlockPos tessellate$controllerPos();
}
