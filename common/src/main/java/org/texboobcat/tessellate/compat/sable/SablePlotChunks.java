package org.texboobcat.tessellate.compat.sable;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.slf4j.Logger;
import org.texboobcat.tessellate.api.WorkerChunkResolver;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * Resolves region-worker reads of Sable plot chunks, which have no chunk holder. On the main
 * thread Sable's {@code ServerChunkCache} mixin answers these, but worker reads bypass it, so this
 * asks {@code SubLevelContainer} instead.
 *
 * Method handles avoid a build dependency on Sable. Sable's names aren't remapped and the
 * Minecraft parameter types are class literals that Loom remaps, so lookups work on both loaders.
 */
final class SablePlotChunks implements WorkerChunkResolver {

    static final String CONTAINER = "dev.ryanhcode.sable.api.sublevel.SubLevelContainer";
    private static final Logger LOGGER = LogUtils.getLogger();

    private final MethodHandle getContainer;
    private final MethodHandle inBounds;
    private final MethodHandle getChunk;

    private SablePlotChunks(MethodHandle getContainer, MethodHandle inBounds,
                            MethodHandle getChunk) {
        this.getContainer = getContainer;
        this.inBounds = inBounds;
        this.getChunk = getChunk;
    }

    static SablePlotChunks create() throws ReflectiveOperationException {
        Class<?> container = Class.forName(CONTAINER, false, SablePlotChunks.class.getClassLoader());
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        MethodHandle getContainer = lookup.findStatic(container, "getContainer",
            MethodType.methodType(container, Level.class));
        MethodHandle inBounds = lookup.findVirtual(container, "inBounds",
            MethodType.methodType(boolean.class, int.class, int.class));
        MethodHandle getChunk = lookup.findVirtual(container, "getChunk",
            MethodType.methodType(LevelChunk.class,
                ChunkPos.class));
        return new SablePlotChunks(
            getContainer.asType(MethodType.methodType(Object.class, Level.class)),
            inBounds.asType(MethodType.methodType(boolean.class, Object.class, int.class,
                int.class)),
            getChunk.asType(MethodType.methodType(LevelChunk.class,
                Object.class, ChunkPos.class)));
    }

    @Override
    @Nullable
    public ChunkAccess resolve(ServerLevel level, int chunkX, int chunkZ, ChunkStatus status) {
        try {
            Object container = this.getContainer.invokeExact((Level) level);
            if (container == null || !(boolean) this.inBounds.invokeExact(container, chunkX,
                chunkZ)) {
                return null;
            }
            ChunkAccess chunk = (LevelChunk)
                this.getChunk.invokeExact(container, new ChunkPos(chunkX, chunkZ));
            return chunk != null ? chunk : SableHooks.emptyChunk(level);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            LOGGER.debug("tessellate: Sable plot lookup failed", e);
            return null;
        }
    }
}
