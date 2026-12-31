package org.texboobcat.tessellate.fabric.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import org.texboobcat.tessellate.gametest.CarriedEntityGameTestCases;
import org.texboobcat.tessellate.gametest.EntityLookupGameTestCases;
import org.texboobcat.tessellate.gametest.EntityMoveGameTestCases;
import org.texboobcat.tessellate.gametest.EntityTrackingGameTestCases;
import org.texboobcat.tessellate.gametest.LongSearchGameTestCases;
import org.texboobcat.tessellate.gametest.LevelScanGameTestCases;
import org.texboobcat.tessellate.gametest.PeriodicTurnGameTestCases;
import org.texboobcat.tessellate.gametest.PlayerFileGameTestCases;
import org.texboobcat.tessellate.gametest.ParallelTrackingGameTestCases;
import org.texboobcat.tessellate.gametest.PoiGameTestCases;
import org.texboobcat.tessellate.gametest.RecipeGameTestCases;
import org.texboobcat.tessellate.gametest.RegionalChunkGameTestCases;
import org.texboobcat.tessellate.gametest.SharedReadGameTestCases;
import org.texboobcat.tessellate.gametest.SlowRegionGameTestCases;

import java.util.UUID;

public final class RegionalChunkGameTests {

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aMoveIntoAnUnloadedChunkStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aMoveIntoAnUnloadedChunkStaysParallel(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 1200, batch = "entityMove")
    public void aFastEntityExplodesWhereNothingIsLoaded(GameTestHelper helper) {
        EntityMoveGameTestCases.aFastEntityExplodesWhereNothingIsLoaded(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aFastEntityLeavesTheLoadedChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aFastEntityLeavesTheLoadedChunks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aFakePlayerIsMadeFarFromLoadedSpawnChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aFakePlayerIsMadeFarFromLoadedSpawnChunks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aCarriedEntityFallsThroughUnloadedChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aCarriedEntityFallsThroughUnloadedChunks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void concretePowderFliesFarWithoutLoadingTheWay(GameTestHelper helper) {
        EntityMoveGameTestCases.concretePowderFliesFarWithoutLoadingTheWay(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aLongMoveStopsWhereVanillaStopsIt(GameTestHelper helper) {
        EntityMoveGameTestCases.aLongMoveStopsWhereVanillaStopsIt(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aPassengerFarFromItsVehicleStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aPassengerFarFromItsVehicleStaysParallel(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aPetWhoseOwnerIsFarAwayStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aPetWhoseOwnerIsFarAwayStaysParallel(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void regionsShareScoresAndAdvancements(GameTestHelper helper) {
        EntityMoveGameTestCases.regionsShareScoresAndAdvancements(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void regionsShareRandomSequences(GameTestHelper helper) {
        EntityMoveGameTestCases.regionsShareRandomSequences(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aRegionFindsAStructureWithoutItsChunk(GameTestHelper helper) {
        EntityMoveGameTestCases.aRegionFindsAStructureWithoutItsChunk(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aMobFarFromWhatItRemembersStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aMobFarFromWhatItRemembersStaysParallel(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "carried")
    public void anEntityMakesUpForTheTicksItMissed(GameTestHelper helper) {
        CarriedEntityGameTestCases.anEntityMakesUpForTheTicksItMissed(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "carried")
    public void aTeleportedEntityMakesUpForWhatComesAfter(GameTestHelper helper) {
        CarriedEntityGameTestCases.aTeleportedEntityMakesUpForWhatComesAfter(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "entityLookup")
    public void noEntityHasANullUuid(GameTestHelper helper) {
        EntityLookupGameTestCases.noEntityHasANullUuid(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "entityTracking")
    public void aPlayerSeesWhatIsAroundIt(GameTestHelper helper) {
        EntityTrackingGameTestCases.aPlayerSeesWhatIsAroundIt(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "entityTrackingIndex")
    public void theIndexFollowsEntities(GameTestHelper helper) {
        EntityTrackingGameTestCases.theIndexFollowsEntities(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400,
        batch = "tracking_clientsKeepUp")
    public void clientsKeepUp(GameTestHelper helper) {
        ParallelTrackingGameTestCases.clientsKeepUp(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400,
        batch = "tracking_theMainThreadSendsWhatIsShared")
    public void theMainThreadSendsWhatIsShared(GameTestHelper helper) {
        ParallelTrackingGameTestCases.theMainThreadSendsWhatIsShared(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400,
        batch = "tracking_aCameraEntityIsKnownFirst")
    public void aCameraEntityIsKnownFirst(GameTestHelper helper) {
        ParallelTrackingGameTestCases.aCameraEntityIsKnownFirst(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400,
        batch = "tracking_nothingFollowsAPlayerToAnotherLevel")
    public void nothingFollowsAPlayerToAnotherLevel(GameTestHelper helper) {
        ParallelTrackingGameTestCases.nothingFollowsAPlayerToAnotherLevel(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200,
        batch = "tracking_aBrokenEntityHidesNothingElse")
    public void aBrokenEntityHidesNothingElse(GameTestHelper helper) {
        ParallelTrackingGameTestCases.aBrokenEntityHidesNothingElse(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200,
        batch = "tracking_itCanBeTurnedOff")
    public void itCanBeTurnedOff(GameTestHelper helper) {
        ParallelTrackingGameTestCases.itCanBeTurnedOff(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    // Test server ticks take about a millisecond, so allow many of them for a chunk to load.
    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "tickingChunkSet",
        timeoutTicks = 20_000)
    public void theSetHasEveryChunkThatTicks(GameTestHelper helper) {
        LevelScanGameTestCases.theSetHasEveryChunkThatTicks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "mobCensus")
    public void severalThreadsCountTheMobsLikeVanilla(GameTestHelper helper) {
        LevelScanGameTestCases.severalThreadsCountTheMobsLikeVanilla(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "longSearches")
    public void aRayOutOfTheWorldEndsSoon(GameTestHelper helper) {
        LongSearchGameTestCases.aRayOutOfTheWorldEndsSoon(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "longSearches")
    public void aTallSearchFindsEachSectionOnce(GameTestHelper helper) {
        LongSearchGameTestCases.aTallSearchFindsEachSectionOnce(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "sharedReads")
    public void loadedEntitiesStayLoaded(GameTestHelper helper) {
        SharedReadGameTestCases.loadedEntitiesStayLoaded(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "sharedReads")
    public void tickingEntitiesStayListed(GameTestHelper helper) {
        SharedReadGameTestCases.tickingEntitiesStayListed(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "sharedReads")
    public void trackingPlayersStayListed(GameTestHelper helper) {
        SharedReadGameTestCases.trackingPlayersStayListed(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "sharedReads")
    public void pendingChunksStayPending(GameTestHelper helper) {
        SharedReadGameTestCases.pendingChunksStayPending(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "poi")
    public void poiSearchesFarApartRunTogether(GameTestHelper helper) {
        PoiGameTestCases.searchesFarApartRunTogether(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "poi")
    public void poiSearchWhilePointsChange(GameTestHelper helper) {
        PoiGameTestCases.searchWhilePointsChange(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "player-files")
    public void pathsInTheSaveFromManyThreads(GameTestHelper helper) {
        PlayerFileGameTestCases.pathsInTheSaveFromManyThreads(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "player-files")
    public void playersWithTheSameIdShareTheirStats(GameTestHelper helper) {
        PlayerFileGameTestCases.playersWithTheSameIdShareTheirStats(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "player-files")
    public void statsAddedFromManyThreads(GameTestHelper helper) {
        PlayerFileGameTestCases.statsAddedFromManyThreads(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-ownership")
    public void loadedUnownedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.loadedUnownedUpdates(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-torches")
    public void torchBurnoutStaysLocal(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.torchBurnoutStaysLocal(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "redstone-boundary")
    public void unloadedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.unloadedUpdates(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "dev-mode")
    public void devModeCatchesCrossRegionWrites(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.devModeCatchesCrossRegionWrites(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "redstone-circuits")
    public void redstoneCircuitsAndConcurrentSignals(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.circuitsAndConcurrentSignals(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void mainThreadBoundaryHandoffs(GameTestHelper helper) {
        RegionalChunkGameTestCases.mainThreadBoundaryHandoffs(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100, batch = "random-teleport")
    public void randomTeleportValidatesOnWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.randomTeleportValidatesOnWorkers(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100, batch = "command-blocks")
    public void commandBlockTicksRunOnTheMainThread(GameTestHelper helper) {
        RegionalChunkGameTestCases.commandBlockTicksRunOnTheMainThread(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void compatibilityApiRunsOnLiveOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.compatibilityApiRunsOnLiveOwners(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void entityAndFutureApiReachOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.entityAndFutureApiReachOwners(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 4800, skyAccess = true)
    public void regionalChunkTicksAndNaturalSpawning(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionalChunkTicksAndNaturalSpawning(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "unowned-work")
    public void entityWorkWaitsForRegionsInReach(GameTestHelper helper) {
        RegionalChunkGameTestCases.entityWorkWaitsForRegionsInReach(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 4800, batch = "unowned-claim")
    public void regionWaitsForUnownedBlockEntities(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionWaitsForUnownedBlockEntities(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 4800, batch = "unowned-piston")
    public void movingPistonKeepsItsTimingBesideARunningRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.movingPistonKeepsItsTimingBesideARunningRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = RecipeGameTestCases.BATCH)
    public void aNewShapelessRecipeMatchesOnEveryThread(GameTestHelper helper) {
        RecipeGameTestCases.aNewShapelessRecipeMatchesOnEveryThread(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = RecipeGameTestCases.BATCH)
    public void regionThreadsFindTheRecipesTheMainThreadFinds(GameTestHelper helper) {
        RecipeGameTestCases.regionThreadsFindTheRecipesTheMainThreadFinds(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "missed-turns")
    public void periodicBlockEntitiesTakeMissedTurns(GameTestHelper helper) {
        PeriodicTurnGameTestCases.periodicBlockEntitiesTakeMissedTurns(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "missed-turns")
    public void trialSpawnersAndVaultsTakeMissedTurns(GameTestHelper helper) {
        PeriodicTurnGameTestCases.trialSpawnersAndVaultsTakeMissedTurns(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400, batch = "missed-turns")
    public void trialSpawnerKeepsItsTurnsAcrossStates(GameTestHelper helper) {
        PeriodicTurnGameTestCases.trialSpawnerKeepsItsTurnsAcrossStates(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 4800, batch = "unowned-tick")
    public void unownedBlockEntityPausesBesideARunningRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.unownedBlockEntityPausesBesideARunningRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "player-saves")
    public void playerSavesWaitForTheirRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.playerSavesWaitForTheirRegion(
            helper, RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200)
    public void pathfindingIsConcurrentOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.pathfindingIsConcurrentOnRegionWorkers(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 400)
    public void mobAiTicksOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.mobAiTicksOnRegionWorkers(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void scheduledTickRouterPreservesVanillaContainerSemantics(GameTestHelper helper) {
        RegionalChunkGameTestCases.scheduledTickRouterPreservesVanillaContainerSemantics(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 100)
    public void blockEventRouterPreservesOrderDedupAndMainThreadPackets(GameTestHelper helper) {
        RegionalChunkGameTestCases.blockEventRouterPreservesOrderDedupAndMainThreadPackets(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void slowBlockEntitiesDoNotHoldUpTheServer(GameTestHelper helper) {
        SlowRegionGameTestCases.slowBlockEntitiesDoNotHoldUpTheServer(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void slowEntitiesKeepTheirRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.slowEntitiesKeepTheirRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void playersTickEveryTickInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickEveryTickInASlowRegion(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void slowScheduledTicksAllRunInOrder(GameTestHelper helper) {
        SlowRegionGameTestCases.slowScheduledTicksAllRunInOrder(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void slowBlockEventsAllRunInOrder(GameTestHelper helper) {
        SlowRegionGameTestCases.slowBlockEventsAllRunInOrder(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void slowRegionsMergeAndSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.slowRegionsMergeAndSplit(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void onlyLinkedRegionsAreWaitedFor(GameTestHelper helper) {
        SlowRegionGameTestCases.onlyLinkedRegionsAreWaitedFor(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void otherThreadsLeaveRegionsAlone(GameTestHelper helper) {
        SlowRegionGameTestCases.otherThreadsLeaveRegionsAlone(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.MODE_BATCH,
        timeoutTicks = 1200)
    public void switchingModesEndsAnUnfinishedPass(GameTestHelper helper) {
        SlowRegionGameTestCases.switchingModesEndsAnUnfinishedPass(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void aRideTicksOnceWhenItsPlayerGetsOff(GameTestHelper helper) {
        SlowRegionGameTestCases.aRideTicksOnceWhenItsPlayerGetsOff(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Turns", timeoutTicks = 1200)
    public void slowRegionsTakeTurnsOnOneWorker(GameTestHelper helper) {
        SlowRegionGameTestCases.slowRegionsTakeTurnsOnOneWorker(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Players", timeoutTicks = 1200)
    public void playersTickWhenTheirRegionMakesRoom(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhenTheirRegionMakesRoom(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Busy", timeoutTicks = 1200)
    public void playersTickWithoutAFreeWorker(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWithoutAFreeWorker(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.THROTTLED_BATCH + "Players", timeoutTicks = 1200)
    public void playersTickEveryTickInAThrottledRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickEveryTickInAThrottledRegion(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Needed", timeoutTicks = 1200)
    public void aNeededRegionGoesFirst(GameTestHelper helper) {
        SlowRegionGameTestCases.aNeededRegionGoesFirst(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void delaysAreAsInVanilla(GameTestHelper helper) {
        SlowRegionGameTestCases.delaysAreAsInVanilla(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void delaysLastWhileRegionsGrowAndShrink(GameTestHelper helper) {
        SlowRegionGameTestCases.delaysLastWhileRegionsGrowAndShrink(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void aLoadedChunkKeepsItsDelays(GameTestHelper helper) {
        SlowRegionGameTestCases.aLoadedChunkKeepsItsDelays(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void aTickAcrossTheBorderKeepsItsDelay(GameTestHelper helper) {
        SlowRegionGameTestCases.aTickAcrossTheBorderKeepsItsDelay(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void aBlockEntityLeavesWithItsChunk(GameTestHelper helper) {
        SlowRegionGameTestCases.aBlockEntityLeavesWithItsChunk(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void removedBlockEntitiesAreForgotten(GameTestHelper helper) {
        SlowRegionGameTestCases.removedBlockEntitiesAreForgotten(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void ticksDueTogetherRunInOneTick(GameTestHelper helper) {
        SlowRegionGameTestCases.ticksDueTogetherRunInOneTick(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public void workersKnowTheirPhase(GameTestHelper helper) {
        SlowRegionGameTestCases.workersKnowTheirPhase(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "slowRegionsSitOut",
        timeoutTicks = 6000)
    public void playersTickWhenTheirRegionSitsOut(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhenTheirRegionSitsOut(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsLook", timeoutTicks = 3000)
    public void aLookAtScheduledTicksStopsTheirRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aLookAtScheduledTicksStopsTheirRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsMake", timeoutTicks = 6000)
    public void whatARegionMakesTicksInItsNextTick(GameTestHelper helper) {
        SlowRegionGameTestCases.whatARegionMakesTicksInItsNextTick(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsMakeSlow", timeoutTicks = 6000)
    public void whatASlowRegionMakesTicksInItsNextTick(GameTestHelper helper) {
        SlowRegionGameTestCases.whatASlowRegionMakesTicksInItsNextTick(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsMakeMain", timeoutTicks = 6000)
    public void whatTheMainThreadMakesKeepsInStep(GameTestHelper helper) {
        SlowRegionGameTestCases.whatTheMainThreadMakesKeepsInStep(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsMakeStop", timeoutTicks = 6000)
    public void aStoppedRegionGoesOnInTheSameTick(GameTestHelper helper) {
        SlowRegionGameTestCases.aStoppedRegionGoesOnInTheSameTick(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.THROTTLED_BATCH + "Slices", timeoutTicks = 6000)
    public void aThrottledRegionLeavesNothingOut(GameTestHelper helper) {
        SlowRegionGameTestCases.aThrottledRegionLeavesNothingOut(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "slowRegionsRide",
        timeoutTicks = 3000)
    public void aRegionWithASlowRideGetsOn(GameTestHelper helper) {
        SlowRegionGameTestCases.aRegionWithASlowRideGetsOn(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public void dueTicksWaitUntilTheirChunkTicksAgain(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksWaitUntilTheirChunkTicksAgain(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public void dueTicksWaitInAChunkThatStaysInItsRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksWaitInAChunkThatStaysInItsRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public void dueTicksKeepTheirTimeWhenRegionsSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksKeepTheirTimeWhenRegionsSplit(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerAsksForTheScheduledTicksOfAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerAsksForTheScheduledTicksOfAnotherRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerSearchesCopiesBetweenRegions(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerSearchesCopiesBetweenRegions(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerFindsEntitiesInAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerFindsEntitiesInAnotherRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerMovesAnEntityIntoAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerMovesAnEntityIntoAnotherRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void anEntityRemovedWhileItMovesStaysGone(GameTestHelper helper) {
        SlowRegionGameTestCases.anEntityRemovedWhileItMovesStaysGone(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerLoadsAChunkThatIsOnlyInMemory(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerLoadsAChunkThatIsOnlyInMemory(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aChunkIsNotUnloadedInTheMiddleOfItsTick(GameTestHelper helper) {
        SlowRegionGameTestCases.aChunkIsNotUnloadedInTheMiddleOfItsTick(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerGetsAChunkThatIsNotLoaded(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public void aBarrierWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        SlowRegionGameTestCases.aBarrierWorkerGetsAChunkThatIsNotLoaded(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public void anUnloadedChunkKeepsItsDelays(GameTestHelper helper) {
        SlowRegionGameTestCases.anUnloadedChunkKeepsItsDelays(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public void regionsNumberTheirTicksOneByOne(GameTestHelper helper) {
        SlowRegionGameTestCases.regionsNumberTheirTicksOneByOne(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsSetBack", timeoutTicks = 3000)
    public void ticksGoOnWhenTheTimeIsSetBack(GameTestHelper helper) {
        SlowRegionGameTestCases.ticksGoOnWhenTheTimeIsSetBack(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "slowRegionsEvents",
        timeoutTicks = 3000)
    public void blockEventsThatHaveToWaitHoldNothingUp(GameTestHelper helper) {
        SlowRegionGameTestCases.blockEventsThatHaveToWaitHoldNothingUp(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE,
        batch = "slowRegionsSearch", timeoutTicks = 8000)
    public void mobsDoNotSearchMoreOftenInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.mobsDoNotSearchMoreOftenInASlowRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = "slowRegionsTraveller",
        timeoutTicks = 1200)
    public void playersTickWhileTheyTravel(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhileTheyTravel(helper,
            RegionalChunkGameTests::makeMockPlayer);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Flood", timeoutTicks = 1200)
    public void aFloodOfScheduledTicksKeepsMoving(GameTestHelper helper) {
        SlowRegionGameTestCases.aFloodOfScheduledTicksKeepsMoving(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void redstoneStaysInStepInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.redstoneStaysInStepInASlowRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void redstoneStaysInStepWhenRegionsMergeAndSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.redstoneStaysInStepWhenRegionsMergeAndSplit(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void aDelayCountsTheTicksOfItsRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aDelayCountsTheTicksOfItsRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.THROTTLED_BATCH,
        timeoutTicks = 1200)
    public void pistonsStayInStepInAThrottledRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.pistonsStayInStepInAThrottledRegion(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public void aLateRegionStartsBetweenServerTicks(GameTestHelper helper) {
        SlowRegionGameTestCases.aLateRegionStartsBetweenServerTicks(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "entityMove")
    public void aPathMayEndWhileABlockChangeReadsIt(GameTestHelper helper) {
        EntityMoveGameTestCases.aPathMayEndWhileABlockChangeReadsIt(helper);
    }

    @GameTest(template = FabricGameTest.EMPTY_STRUCTURE, timeoutTicks = 200, batch = "poi")
    public void theDistanceToAVillageFollowsThePoints(GameTestHelper helper) {
        PoiGameTestCases.theDistanceToAVillageFollowsThePoints(helper);
    }

    private static ServerPlayer makeMockPlayer(ServerLevel level, String name) {
        return makeMockPlayer(level, name, new ChannelHandlerAdapter() { });
    }

    private static ServerPlayer makeMockPlayer(ServerLevel level, String name,
                                   ChannelHandler client) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, profile,
            ClientInformation.createDefault()) {
            @Override
            public boolean isSpectator() {
                return false;
            }

            @Override
            public boolean isCreative() {
                return true;
            }
        };
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(client, connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }
}
