package org.texboobcat.tessellate.compat.enderio;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.compat.mixin.enderio.ObeliskAreaManagerMixin;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;

class ObelisksTest {

    private static Object find(Set<Object> known) throws Exception {
        Method handler = ObeliskAreaManagerMixin.class.getDeclaredMethod("tessellate$copyObelisks",
            BlockPos.class, Operation.class);
        handler.setAccessible(true);
        Operation<Set<Object>> original = arguments -> known;
        return handler.invoke(new ObeliskAreaManagerMixin() { }, null, original);
    }

    // Ender IO before 8.2.13 returns null for a chunk without any.
    @Test
    void aChunkWithoutObelisksIsNoError() throws Exception {
        assertNull(find(null));
    }

    @Test
    void theObelisksAreACopy() throws Exception {
        Set<Object> known = new HashSet<>(Set.of("obelisk"));
        assertEquals(known, find(known));
        assertNotSame(known, find(known));
    }
}
