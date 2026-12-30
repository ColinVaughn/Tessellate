package org.texboobcat.tessellate.compat.servercore;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import org.junit.jupiter.api.Test;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class PendingBroadcastsTest {

    private static class ChunkSource {
        private final ReferenceLinkedOpenHashSet<Object> servercore$requiresBroadcast =
            new ReferenceLinkedOpenHashSet<>(128);
    }

    @Test
    void replacesTheSetOfServerCore() {
        ChunkSource source = new ChunkSource();
        PendingBroadcasts<Object> pending =
            PendingBroadcasts.install(source, ChunkSource.class);
        assertSame(pending, source.servercore$requiresBroadcast);
    }

    @Test
    void isNotThereWithoutServerCore() {
        assertNull(PendingBroadcasts.install(new Object(), Object.class));
    }

    @Test
    void regionsAddChunksWhileOthersAreSent() {
        PendingBroadcasts<Integer> pending = new PendingBroadcasts<>();
        Integer[] chunks = IntStream.range(0, 512).boxed().toArray(Integer[]::new);
        IntStream.range(0, 400_000).parallel().forEach(i -> {
            pending.add(chunks[i % 512]);
            pending.remove(chunks[(i + 7) % 512]);
        });
        for (Integer chunk : chunks) {
            pending.remove(chunk);
        }
        assertEquals(0, pending.size());
    }
}
