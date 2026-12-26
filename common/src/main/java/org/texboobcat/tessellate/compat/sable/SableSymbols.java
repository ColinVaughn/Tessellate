package org.texboobcat.tessellate.compat.sable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.List;
import java.util.function.Predicate;

/**
 * Symbol table for {@link SablePatches}; see
 * {@link org.texboobcat.tessellate.compat.patch.SymbolTable}. Never loaded: it is read as a class
 * file after Loom has remapped its references. Each method name is a symbol for the single call
 * in its body.
 */
@SuppressWarnings({"unused", "DataFlowIssue"})
final class SableSymbols {

    static final String TABLE = "org.texboobcat.tessellate.compat.sable.SableSymbols";

    private SableSymbols() {
    }

    // Calls Sable makes that can load a chunk.

    static Object levelGetChunk(Level level) {
        return level.getChunk(0, 0);
    }

    static Object serverLevelGetBlockState(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos);
    }

    static Object levelGetBlockState(Level level, BlockPos pos) {
        return level.getBlockState(pos);
    }

    // Shape queries Sable's voxel memo makes through the level, at BlockPos.ZERO.

    static Object blockStateGetCollisionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return state.getCollisionShape(level, pos);
    }

    static boolean blockStateIsCollisionShapeFullBlock(BlockState state, BlockGetter level,
                                                      BlockPos pos) {
        return state.isCollisionShapeFullBlock(level, pos);
    }

    static Object hookGetChunk(Level level) {
        return SableHooks.getChunk(level, 0, 0);
    }

    static Object hookGetBlockState(Level level, BlockPos pos) {
        return SableHooks.getBlockState(level, pos);
    }

    static void hookPhysicsBlockChange(Object system, SectionPos sectionPos,
                                       LevelChunkSection section, int x, int y, int z,
                                       BlockState oldState, BlockState newState) {
        SableHooks.physicsBlockChange(system, sectionPos, section, x, y, z, oldState, newState);
    }

    static Object hookMemoCollisionShape(BlockState state, BlockGetter level, BlockPos pos) {
        return SableHooks.memoCollisionShape(state, level, pos);
    }

    static boolean hookMemoIsCollisionShapeFullBlock(BlockState state, BlockGetter level,
                                                    BlockPos pos) {
        return SableHooks.memoIsCollisionShapeFullBlock(state, level, pos);
    }

    static boolean hookAddObject(Object system, Object object) {
        return SableHooks.addObject(system, object);
    }

    static boolean hookRemoveObject(Object system, Object object) {
        return SableHooks.removeObject(system, object);
    }

    static java.util.Set<Object> hookConcurrentSet() {
        return SableHooks.concurrentSet();
    }

    static boolean hookSkipUnseenChange(Object pipeline, SectionPos sectionPos,
                                        LevelChunkSection section, int x, int y, int z,
                                        BlockState oldState, BlockState newState) {
        return SableHooks.skipUnseenChange(pipeline, sectionPos, section, x, y, z, oldState,
            newState);
    }

    static void hookEnterPhysicsStep(Object system) {
        SableHooks.enterPhysicsStep(system);
    }

    static void hookExitPhysicsStep(Object system) {
        SableHooks.exitPhysicsStep(system);
    }

    static Object hookConcurrentMap() {
        return SableHooks.concurrentMap();
    }

    static Object hookConcurrentIndex() {
        return SableHooks.concurrentIndex();
    }

    static Object hookCopyOnWriteList() {
        return SableHooks.copyOnWriteList();
    }

    static Object hookSnapshotFilter(Predicate<Object> filter, List<?> list) {
        return SableHooks.snapshotFilter(filter, list);
    }

    static boolean hookDeferContraptionAdd(Object pipeline, Object contraption) {
        return SableHooks.deferContraptionAdd(pipeline, contraption);
    }

    static boolean hookDeferContraptionRemove(Object pipeline, Object contraption) {
        return SableHooks.deferContraptionRemove(pipeline, contraption);
    }

    static boolean hookDeferImpulse(Object pipeline, Object body, Vector3dc point,
                                    Vector3dc impulse) {
        return SableHooks.deferImpulse(pipeline, body, point, impulse);
    }

    static boolean hookDeferLinearAndAngularImpulse(Object pipeline, Object body,
                                                    Vector3dc linear, Vector3dc angular,
                                                    boolean wakeUp) {
        return SableHooks.deferLinearAndAngularImpulse(pipeline, body, linear, angular, wakeUp);
    }

    static boolean hookDeferVelocityChange(Object pipeline, Object body, Vector3dc linear,
                                           Vector3dc angular) {
        return SableHooks.deferVelocityChange(pipeline, body, linear, angular);
    }

    static boolean hookDeferTeleport(Object pipeline, Object body, Vector3dc position,
                                     Quaterniondc orientation) {
        return SableHooks.deferTeleport(pipeline, body, position, orientation);
    }

    static void hookHandleAdded(Object pipeline) {
        SableHooks.handleAdded(pipeline);
    }

    static void hookRecordVelocities(Object container) {
        SableHooks.recordVelocities(container);
    }

    static boolean hookLinearVelocity(Object pipeline, Object body, Vector3d into) {
        return SableHooks.linearVelocity(pipeline, body, into);
    }

    static boolean hookAngularVelocity(Object pipeline, Object body, Vector3d into) {
        return SableHooks.angularVelocity(pipeline, body, into);
    }

    static void hookLeaseLinkedRegions(Object container) {
        SableHooks.leaseLinkedRegions(container);
    }

    static void hookUpdateLinks(Object container) {
        SableHooks.updateLinks(container);
    }

    static boolean hookLeaseMovedBlocks(ServerLevel level, Object transform,
                                        Iterable<BlockPos> blocks) {
        return SableHooks.leaseMovedBlocks(level, transform, blocks);
    }

    static void hookNewPlotChunk(Object plot, ChunkPos pos) {
        SableHooks.newPlotChunk(plot, pos);
    }

    static void hookSplitSubLevel(Object heatMap) {
        SableHooks.splitSubLevel(heatMap);
    }

    static Vector3d hookSavedLinearVelocity(Object handle, Vector3d into) {
        return SableHooks.savedLinearVelocity(handle, into);
    }

    static Vector3d hookSavedAngularVelocity(Object handle, Vector3d into) {
        return SableHooks.savedAngularVelocity(handle, into);
    }

    static boolean hookSkipRemoved(Object system, Object subLevel, BlockPos pos,
                                   BlockState oldState, BlockState newState, boolean notify) {
        return SableHooks.skipRemoved(system, subLevel, pos, oldState, newState, notify);
    }

    static Object blocksBetween(BlockPos min, BlockPos max) {
        return BlockPos.betweenClosed(min, max);
    }

    static Object hookCollisionBlocks(BlockPos min, BlockPos max, Object subLevel) {
        return SableHooks.collisionBlocks(min, max, subLevel);
    }

    static boolean hookDeferWakeUp(Object pipeline, Object body) {
        return SableHooks.deferWakeUp(pipeline, body);
    }
}
