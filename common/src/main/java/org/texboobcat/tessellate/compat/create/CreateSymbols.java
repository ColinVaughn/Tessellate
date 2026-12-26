package org.texboobcat.tessellate.compat.create;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.monster.ZombieVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Symbol table for {@link CreatePatches}; see
 * {@link org.texboobcat.tessellate.compat.patch.SymbolTable}. Never loaded.
 */
@SuppressWarnings({"unused", "DataFlowIssue"})
final class CreateSymbols {

    static final String TABLE = "org.texboobcat.tessellate.compat.create.CreateSymbols";

    private CreateSymbols() {
    }

    // Calls Create makes.

    static void runnableRun(Runnable change) {
        change.run();
    }

    static RandomSource randomCreate() {
        return RandomSource.create();
    }

    static Object levelGetBlockEntity(Level level, BlockPos pos) {
        return level.getBlockEntity(pos);
    }

    static Object mapGet(Map<?, ?> map, Object key) {
        return map.get(key);
    }

    static Object mapRemove(Map<?, ?> map, Object key) {
        return map.remove(key);
    }

    static BlockState serverLevelGetBlockState(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos);
    }

    static InteractionResult zombieVillagerInteract(ZombieVillager villager, Player player,
                                                    InteractionHand hand) {
        return villager.mobInteract(player, hand);
    }

    // Hooks.

    static InteractionResult hookCure(ZombieVillager villager, Player player,
                                      InteractionHand hand) {
        return CreateHooks.cure(villager, player, hand);
    }

    static Map<?, ?> hookConcurrentMap() {
        return SharedCollections.concurrentMap();
    }

    static Set<?> hookConcurrentSet() {
        return SharedCollections.concurrentSet();
    }

    static Map<?, ?> hookLevelMap() {
        return SharedCollections.levelMap();
    }

    static Map<?, ?> hookThreadMap() {
        return SharedCollections.perThreadMap();
    }

    static Map<?, ?> hookThreadIdentityMap() {
        return SharedCollections.perThreadIdentityMap();
    }

    static Set<?> hookThreadSet() {
        return SharedCollections.perThreadSet();
    }

    static RandomSource hookThreadSafeRandom() {
        return CreateHooks.threadSafeRandom();
    }

    static void hookRunChange(Runnable change) {
        CreateHooks.runChange(change);
    }

    static DamageSource hookGetDamageSource() {
        return CreateHooks.damageSource();
    }

    static void hookSetDamageSource(DamageSource source) {
        CreateHooks.damageSource(source);
    }

    static boolean hookSendRequests(Object requests) {
        return CreateHooks.sendRequests(requests);
    }

    static Object[] hookKnownItems(Object packager) {
        return CreateHooks.knownItems(packager);
    }

    static Collection<?> hookConnectedRails(Collection<?> connected, LevelAccessor level,
                                            BlockPos pos, BlockState state) {
        return CreateHooks.connectedRails(connected, level, pos, state);
    }

    static Object[] hookAddRail(LevelAccessor level, BlockPos pos, BlockState state) {
        return CreateHooks.addRail(level, pos, state);
    }

    static boolean hookConnectPortal(Object block, ServerLevel level, BlockPos pos,
                                     BlockState state) {
        return CreateHooks.connectToPortal(block, level, pos, state);
    }

    static Object hookFindRail(Object targeting) {
        return CreateHooks.findRail(targeting);
    }

    static boolean hookRemoveEdgePoint(Object targeting) {
        return CreateHooks.removeEdgePoint(targeting);
    }

    static boolean hookAutoSchedule(Object station) {
        return CreateHooks.applyAutoSchedule(station);
    }

    static boolean hookLeaseCarriages(Object train, Level level) {
        return CreateHooks.leaseCarriages(train, level);
    }

    static BlockState hookPortalRail(ServerLevel level, BlockPos pos) {
        return CreateHooks.portalRail(level, pos);
    }

    static BlockState hookLeftPortalRail(ServerLevel level, BlockPos pos) {
        return CreateHooks.leftPortalRail(level, pos);
    }

    static Object hookNetworkFor(Map<Object, Object> networks, Object id) {
        return CreateHooks.networkFor(networks, id);
    }

    static Object hookRemoveUnlessJoined(Map<?, ?> map, Object key) {
        return CreateHooks.removeUnlessJoined(map, key);
    }

    static boolean hookJoin(Object network, Object kineticBlock) {
        return CreateHooks.join(network, kineticBlock);
    }

    static boolean hookJoinSilently(Object network, Object kineticBlock, float capacity,
                                    float stress) {
        return CreateHooks.joinSilently(network, kineticBlock, capacity, stress);
    }

    static int hookSails(Object windmill) {
        return CreateHooks.sails(windmill);
    }

    static void hookTellingSignal(Object link) {
        CreateHooks.tellingSignal(link);
    }

    static boolean hookLeaseContraption(Object contraption) {
        return CreateHooks.leaseContraption(contraption);
    }

    static Object hookCacheFirst(ConcurrentHashMap<Object, Object> cache, Object key,
                                 Object value) {
        return CreateHooks.cacheFirst(cache, key, value);
    }

    static Object hookPresent(Object kineticBlock) {
        return CreateHooks.present(kineticBlock);
    }

    static Object hookOrZero(Map<?, ?> amounts, Object kineticBlock) {
        return CreateHooks.orZero(amounts, kineticBlock);
    }

    static boolean hookInitNetwork(Object network, float capacity, float stress, int members) {
        return CreateHooks.initNetwork(network, capacity, stress, members);
    }

    static boolean hookUpdateNetwork(Object network) {
        return CreateHooks.updateNetwork(network);
    }

    static boolean hookUpdateCapacity(Object network) {
        return CreateHooks.updateCapacity(network);
    }

    static boolean hookUpdateStress(Object network) {
        return CreateHooks.updateStress(network);
    }

    static boolean hookTellMember(Object network, Object kineticBlock) {
        return CreateHooks.tellMember(network, kineticBlock);
    }

    static Object[] hookMarkMember(Object kineticBlock) {
        return CreateHooks.markMember(kineticBlock);
    }

    static boolean hookLeaseCarts(Level level, Object carts) {
        return CreateHooks.leaseCarts(level, carts);
    }
}
