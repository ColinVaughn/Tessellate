package org.texboobcat.tessellate.guard;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.Regionizer;
import org.texboobcat.tessellate.region.RegionizerListener;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class RegionThreadContextTest {

    @AfterEach
    void tearDown() {
        RegionThreadContext.clear();
    }

    @Test
    void nestedExitRestoresTheOuterBinding() {
        Regionizer regionizer = new Regionizer(2, 2, RegionizerListener.NOOP);
        regionizer.queueAddChunk(0, 0);
        regionizer.queueAddChunk(400, 400);
        regionizer.update();
        Region outer = regionizer.regionForChunk(0, 0);
        Region inner = regionizer.regionForChunk(400, 400);

        RegionThreadContext.enter(outer, "minecraft:overworld");
        RegionThreadContext.enter(inner, "minecraft:overworld");
        assertSame(inner, RegionThreadContext.current());
        RegionThreadContext.exit();
        assertSame(outer, RegionThreadContext.current());
        RegionThreadContext.exit();
        assertNull(RegionThreadContext.currentBinding());
    }
}
