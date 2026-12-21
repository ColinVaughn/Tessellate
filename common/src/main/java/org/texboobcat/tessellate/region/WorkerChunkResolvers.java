package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.slf4j.Logger;
import org.texboobcat.tessellate.api.WorkerChunkResolver;

import javax.annotation.Nullable;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** The registered {@link WorkerChunkResolver}s, asked in registration order. */
public final class WorkerChunkResolvers {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final CopyOnWriteArrayList<WorkerChunkResolver> RESOLVERS =
        new CopyOnWriteArrayList<>();
    private static final Set<Class<?>> REPORTED = ConcurrentHashMap.newKeySet();

    private WorkerChunkResolvers() {
    }

    public static void register(WorkerChunkResolver resolver) {
        // Atomic: NeoForge constructs mods in parallel, so two registrations can interleave.
        RESOLVERS.addIfAbsent(resolver);
    }

    @Nullable
    public static ChunkAccess resolve(ServerLevel level, int chunkX, int chunkZ,
                                      ChunkStatus status) {
        for (WorkerChunkResolver resolver : RESOLVERS) {
            try {
                ChunkAccess chunk = resolver.resolve(level, chunkX, chunkZ, status);
                if (chunk != null) {
                    return chunk;
                }
            } catch (RuntimeException | LinkageError e) {
                // A broken resolver must not take the worker down; log once per class.
                if (REPORTED.add(resolver.getClass())) {
                    LOGGER.error("tessellate: worker chunk resolver {} failed",
                        resolver.getClass().getName(), e);
                }
            }
        }
        return null;
    }

    // Tests only.
    static void clear() {
        RESOLVERS.clear();
        REPORTED.clear();
    }
}
