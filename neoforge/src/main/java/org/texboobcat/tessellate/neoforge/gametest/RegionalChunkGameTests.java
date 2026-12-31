package org.texboobcat.tessellate.neoforge.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandler;
import io.netty.channel.ChannelHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.core.NonNullList;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BellBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.common.crafting.DifferenceIngredient;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.texboobcat.tessellate.PlatformHooks;
import org.texboobcat.tessellate.compat.fastsuite.RecipeIndex;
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
import org.texboobcat.tessellate.region.PartMap;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class RegionalChunkGameTests {

    private RegionalChunkGameTests() {
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aMoveIntoAnUnloadedChunkStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aMoveIntoAnUnloadedChunkStaysParallel(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 1200, batch = "entityMove")
    public static void aFastEntityExplodesWhereNothingIsLoaded(GameTestHelper helper) {
        EntityMoveGameTestCases.aFastEntityExplodesWhereNothingIsLoaded(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aFastEntityLeavesTheLoadedChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aFastEntityLeavesTheLoadedChunks(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aFakePlayerIsMadeFarFromLoadedSpawnChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aFakePlayerIsMadeFarFromLoadedSpawnChunks(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aCarriedEntityFallsThroughUnloadedChunks(GameTestHelper helper) {
        EntityMoveGameTestCases.aCarriedEntityFallsThroughUnloadedChunks(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void concretePowderFliesFarWithoutLoadingTheWay(GameTestHelper helper) {
        EntityMoveGameTestCases.concretePowderFliesFarWithoutLoadingTheWay(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aLongMoveStopsWhereVanillaStopsIt(GameTestHelper helper) {
        EntityMoveGameTestCases.aLongMoveStopsWhereVanillaStopsIt(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aPassengerFarFromItsVehicleStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aPassengerFarFromItsVehicleStaysParallel(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aPetWhoseOwnerIsFarAwayStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aPetWhoseOwnerIsFarAwayStaysParallel(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void regionsShareScoresAndAdvancements(GameTestHelper helper) {
        EntityMoveGameTestCases.regionsShareScoresAndAdvancements(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void regionsShareRandomSequences(GameTestHelper helper) {
        EntityMoveGameTestCases.regionsShareRandomSequences(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aRegionFindsAStructureWithoutItsChunk(GameTestHelper helper) {
        EntityMoveGameTestCases.aRegionFindsAStructureWithoutItsChunk(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aMobFarFromWhatItRemembersStaysParallel(GameTestHelper helper) {
        EntityMoveGameTestCases.aMobFarFromWhatItRemembersStaysParallel(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "carried")
    public static void anEntityMakesUpForTheTicksItMissed(GameTestHelper helper) {
        CarriedEntityGameTestCases.anEntityMakesUpForTheTicksItMissed(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "carried")
    public static void aTeleportedEntityMakesUpForWhatComesAfter(GameTestHelper helper) {
        CarriedEntityGameTestCases.aTeleportedEntityMakesUpForWhatComesAfter(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "carried")
    public static void aCancelledTickMovesNothing(GameTestHelper helper) {
        CarriedEntityGameTestCases.aCancelledTickMovesNothing(helper, cancelled ->
            NeoForge.EVENT_BUS.addListener((EntityTickEvent.Pre event) -> {
                if (cancelled.test(event.getEntity())) {
                    event.setCanceled(true);
                }
            }));
    }

    @GameTest(template = "bastion/blocks/air", batch = "entityLookup")
    public static void noEntityHasANullUuid(GameTestHelper helper) {
        EntityLookupGameTestCases.noEntityHasANullUuid(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "entityTracking")
    public static void aPlayerSeesWhatIsAroundIt(GameTestHelper helper) {
        EntityTrackingGameTestCases.aPlayerSeesWhatIsAroundIt(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = "entityTrackingIndex")
    public static void theIndexFollowsEntities(GameTestHelper helper) {
        EntityTrackingGameTestCases.theIndexFollowsEntities(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400,
        batch = "tracking_clientsKeepUp")
    public static void clientsKeepUp(GameTestHelper helper) {
        ParallelTrackingGameTestCases.clientsKeepUp(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400,
        batch = "tracking_theMainThreadSendsWhatIsShared")
    public static void theMainThreadSendsWhatIsShared(GameTestHelper helper) {
        ParallelTrackingGameTestCases.theMainThreadSendsWhatIsShared(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400,
        batch = "tracking_aCameraEntityIsKnownFirst")
    public static void aCameraEntityIsKnownFirst(GameTestHelper helper) {
        ParallelTrackingGameTestCases.aCameraEntityIsKnownFirst(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400,
        batch = "tracking_nothingFollowsAPlayerToAnotherLevel")
    public static void nothingFollowsAPlayerToAnotherLevel(GameTestHelper helper) {
        ParallelTrackingGameTestCases.nothingFollowsAPlayerToAnotherLevel(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200,
        batch = "tracking_aBrokenEntityHidesNothingElse")
    public static void aBrokenEntityHidesNothingElse(GameTestHelper helper) {
        ParallelTrackingGameTestCases.aBrokenEntityHidesNothingElse(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200,
        batch = "tracking_itCanBeTurnedOff")
    public static void itCanBeTurnedOff(GameTestHelper helper) {
        ParallelTrackingGameTestCases.itCanBeTurnedOff(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    // Test server ticks take about a millisecond, so allow many of them for a chunk to load.
    @GameTest(template = "bastion/blocks/air", batch = "tickingChunkSet", timeoutTicks = 20_000)
    public static void theSetHasEveryChunkThatTicks(GameTestHelper helper) {
        LevelScanGameTestCases.theSetHasEveryChunkThatTicks(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "mobCensus")
    public static void severalThreadsCountTheMobsLikeVanilla(GameTestHelper helper) {
        LevelScanGameTestCases.severalThreadsCountTheMobsLikeVanilla(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = "longSearches")
    public static void aRayOutOfTheWorldEndsSoon(GameTestHelper helper) {
        LongSearchGameTestCases.aRayOutOfTheWorldEndsSoon(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "longSearches")
    public static void aTallSearchFindsEachSectionOnce(GameTestHelper helper) {
        LongSearchGameTestCases.aTallSearchFindsEachSectionOnce(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "longSearches")
    public static void aSearchFindsPartsThatMoved(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        EnderDragon dragon = EntityType.ENDER_DRAGON.create(level);
        dragon.setNoAi(true);
        dragon.setPos(helper.absoluteVec(new Vec3(0.0, 60.0, 0.0)));
        level.addFreshEntity(dragon);
        try {
            for (int step = 0; step < 6; step++) {
                for (PartEntity<?> part : dragon.getParts()) {
                    part.setPos(part.position().add(step * 23.0, 0.0, step * -9.0));
                    if (Collections.frequency(level.getEntities((Entity) null,
                            part.getBoundingBox()), part) != 1
                        || Collections.frequency(level.getEntitiesOfClass(Entity.class,
                            part.getBoundingBox()), part) != 1) {
                        helper.fail("a part was not found once at " + part.position());
                    }
                }
            }
            PartEntity<?> part = dragon.getParts()[0];
            Collection<?> near = PartMap.near(level.getPartEntities(),
                part.getBoundingBox().move(5000.0, 0.0, 0.0));
            if (!near.isEmpty()) {
                helper.fail("a search far away looks at " + near);
            }
        } finally {
            dragon.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "bastion/blocks/air", batch = "sharedReads")
    public static void loadedEntitiesStayLoaded(GameTestHelper helper) {
        SharedReadGameTestCases.loadedEntitiesStayLoaded(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "sharedReads")
    public static void tickingEntitiesStayListed(GameTestHelper helper) {
        SharedReadGameTestCases.tickingEntitiesStayListed(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "sharedReads")
    public static void trackingPlayersStayListed(GameTestHelper helper) {
        SharedReadGameTestCases.trackingPlayersStayListed(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "sharedReads")
    public static void pendingChunksStayPending(GameTestHelper helper) {
        SharedReadGameTestCases.pendingChunksStayPending(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "poi")
    public static void poiSearchesFarApartRunTogether(GameTestHelper helper) {
        PoiGameTestCases.searchesFarApartRunTogether(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "poi")
    public static void poiSearchWhilePointsChange(GameTestHelper helper) {
        PoiGameTestCases.searchWhilePointsChange(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "player-files")
    public static void pathsInTheSaveFromManyThreads(GameTestHelper helper) {
        PlayerFileGameTestCases.pathsInTheSaveFromManyThreads(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "player-files")
    public static void playersWithTheSameIdShareTheirStats(GameTestHelper helper) {
        PlayerFileGameTestCases.playersWithTheSameIdShareTheirStats(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "player-files")
    public static void statsAddedFromManyThreads(GameTestHelper helper) {
        PlayerFileGameTestCases.statsAddedFromManyThreads(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "redstone-ownership")
    public static void loadedUnownedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.loadedUnownedUpdates(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "redstone-torches")
    public static void torchBurnoutStaysLocal(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.torchBurnoutStaysLocal(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "redstone-boundary")
    public static void unloadedRedstoneUpdates(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.unloadedUpdates(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "dev-mode")
    public static void devModeCatchesCrossRegionWrites(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.devModeCatchesCrossRegionWrites(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "redstone-circuits")
    public static void redstoneCircuitsAndConcurrentSignals(GameTestHelper helper) {
        org.texboobcat.tessellate.gametest.RedstoneGameTestCases.circuitsAndConcurrentSignals(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100)
    public static void mainThreadBoundaryHandoffs(GameTestHelper helper) {
        RegionalChunkGameTestCases.mainThreadBoundaryHandoffs(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100, batch = "random-teleport")
    public static void randomTeleportValidatesOnWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.randomTeleportValidatesOnWorkers(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100, batch = "command-blocks")
    public static void commandBlockTicksRunOnTheMainThread(GameTestHelper helper) {
        RegionalChunkGameTestCases.commandBlockTicksRunOnTheMainThread(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200)
    public static void compatibilityApiRunsOnLiveOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.compatibilityApiRunsOnLiveOwners(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200)
    public static void entityAndFutureApiReachOwners(GameTestHelper helper) {
        RegionalChunkGameTestCases.entityAndFutureApiReachOwners(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 4800, skyAccess = true)
    public static void regionalChunkTicksAndNaturalSpawning(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionalChunkTicksAndNaturalSpawning(
            helper, RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "unowned-work")
    public static void entityWorkWaitsForRegionsInReach(GameTestHelper helper) {
        RegionalChunkGameTestCases.entityWorkWaitsForRegionsInReach(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 4800, batch = "unowned-claim")
    public static void regionWaitsForUnownedBlockEntities(GameTestHelper helper) {
        RegionalChunkGameTestCases.regionWaitsForUnownedBlockEntities(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 4800, batch = "unowned-piston")
    public static void movingPistonKeepsItsTimingBesideARunningRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.movingPistonKeepsItsTimingBesideARunningRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = RecipeGameTestCases.BATCH)
    public static void aNewShapelessRecipeMatchesOnEveryThread(GameTestHelper helper) {
        RecipeGameTestCases.aNewShapelessRecipeMatchesOnEveryThread(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = RecipeGameTestCases.BATCH)
    public static void regionThreadsFindTheRecipesTheMainThreadFinds(GameTestHelper helper) {
        RecipeGameTestCases.regionThreadsFindTheRecipesTheMainThreadFinds(helper);
    }

    // This one lists nothing: the undamaged sword is all that the first ingredient lists.
    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = RecipeGameTestCases.BATCH)
    public static void anIngredientThatListsTooLittleStillMatches(GameTestHelper helper) {
        ItemStack damaged = new ItemStack(Items.IRON_SWORD);
        damaged.setDamageValue(5);
        Ingredient damagedSword = DifferenceIngredient.of(Ingredient.of(Items.IRON_SWORD),
            DataComponentIngredient.of(true, new ItemStack(Items.IRON_SWORD)));
        Ingredient swordOrStick = CompoundIngredient.of(damagedSword, Ingredient.of(Items.STICK));
        RecipeHolder<?> recipe = new RecipeHolder<>(ResourceLocation.withDefaultNamespace("test"),
            new ShapelessRecipe("", CraftingBookCategory.MISC, new ItemStack(Items.IRON_INGOT),
                NonNullList.of(Ingredient.EMPTY, swordOrStick)));
        RecipeIndex index = new RecipeIndex(List.of(recipe), PlatformHooks::listsAllItems);

        helper.assertTrue(index.first(CraftingInput.of(1, 1, List.of(damaged)), helper.getLevel())
            .isPresent(), "the damaged sword does not match");
        helper.assertTrue(index.first(CraftingInput.of(1, 1, List.of(new ItemStack(Items.IRON_SWORD))),
            helper.getLevel()).isEmpty(), "the undamaged sword matches");
        helper.succeed();
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "missed-turns")
    public static void periodicBlockEntitiesTakeMissedTurns(GameTestHelper helper) {
        PeriodicTurnGameTestCases.periodicBlockEntitiesTakeMissedTurns(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "missed-turns")
    public static void trialSpawnersAndVaultsTakeMissedTurns(GameTestHelper helper) {
        PeriodicTurnGameTestCases.trialSpawnersAndVaultsTakeMissedTurns(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400, batch = "missed-turns")
    public static void trialSpawnerKeepsItsTurnsAcrossStates(GameTestHelper helper) {
        PeriodicTurnGameTestCases.trialSpawnerKeepsItsTurnsAcrossStates(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 4800, batch = "unowned-tick")
    public static void unownedBlockEntityPausesBesideARunningRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.unownedBlockEntityPausesBesideARunningRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "player-saves")
    public static void playerSavesWaitForTheirRegion(GameTestHelper helper) {
        RegionalChunkGameTestCases.playerSavesWaitForTheirRegion(
            helper, RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200)
    public static void pathfindingIsConcurrentOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.pathfindingIsConcurrentOnRegionWorkers(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 400)
    public static void mobAiTicksOnRegionWorkers(GameTestHelper helper) {
        RegionalChunkGameTestCases.mobAiTicksOnRegionWorkers(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100)
    public static void scheduledTickRouterPreservesVanillaContainerSemantics(
            GameTestHelper helper) {
        RegionalChunkGameTestCases.scheduledTickRouterPreservesVanillaContainerSemantics(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 100)
    public static void blockEventRouterPreservesOrderDedupAndMainThreadPackets(
            GameTestHelper helper) {
        RegionalChunkGameTestCases.blockEventRouterPreservesOrderDedupAndMainThreadPackets(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void slowBlockEntitiesDoNotHoldUpTheServer(GameTestHelper helper) {
        SlowRegionGameTestCases.slowBlockEntitiesDoNotHoldUpTheServer(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void slowEntitiesKeepTheirRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.slowEntitiesKeepTheirRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void playersTickEveryTickInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickEveryTickInASlowRegion(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void slowScheduledTicksAllRunInOrder(GameTestHelper helper) {
        SlowRegionGameTestCases.slowScheduledTicksAllRunInOrder(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void slowBlockEventsAllRunInOrder(GameTestHelper helper) {
        SlowRegionGameTestCases.slowBlockEventsAllRunInOrder(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void slowRegionsMergeAndSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.slowRegionsMergeAndSplit(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void onlyLinkedRegionsAreWaitedFor(GameTestHelper helper) {
        SlowRegionGameTestCases.onlyLinkedRegionsAreWaitedFor(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void otherThreadsLeaveRegionsAlone(GameTestHelper helper) {
        SlowRegionGameTestCases.otherThreadsLeaveRegionsAlone(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.MODE_BATCH,
        timeoutTicks = 1200)
    public static void switchingModesEndsAnUnfinishedPass(GameTestHelper helper) {
        SlowRegionGameTestCases.switchingModesEndsAnUnfinishedPass(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void aRideTicksOnceWhenItsPlayerGetsOff(GameTestHelper helper) {
        SlowRegionGameTestCases.aRideTicksOnceWhenItsPlayerGetsOff(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Turns", timeoutTicks = 1200)
    public static void slowRegionsTakeTurnsOnOneWorker(GameTestHelper helper) {
        SlowRegionGameTestCases.slowRegionsTakeTurnsOnOneWorker(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Players", timeoutTicks = 1200)
    public static void playersTickWhenTheirRegionMakesRoom(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhenTheirRegionMakesRoom(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Busy", timeoutTicks = 1200)
    public static void playersTickWithoutAFreeWorker(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWithoutAFreeWorker(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.THROTTLED_BATCH + "Players", timeoutTicks = 1200)
    public static void playersTickEveryTickInAThrottledRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickEveryTickInAThrottledRegion(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Needed", timeoutTicks = 1200)
    public static void aNeededRegionGoesFirst(GameTestHelper helper) {
        SlowRegionGameTestCases.aNeededRegionGoesFirst(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void delaysAreAsInVanilla(GameTestHelper helper) {
        SlowRegionGameTestCases.delaysAreAsInVanilla(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void delaysLastWhileRegionsGrowAndShrink(GameTestHelper helper) {
        SlowRegionGameTestCases.delaysLastWhileRegionsGrowAndShrink(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void aLoadedChunkKeepsItsDelays(GameTestHelper helper) {
        SlowRegionGameTestCases.aLoadedChunkKeepsItsDelays(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void aTickAcrossTheBorderKeepsItsDelay(GameTestHelper helper) {
        SlowRegionGameTestCases.aTickAcrossTheBorderKeepsItsDelay(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void aBlockEntityLeavesWithItsChunk(GameTestHelper helper) {
        SlowRegionGameTestCases.aBlockEntityLeavesWithItsChunk(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void removedBlockEntitiesAreForgotten(GameTestHelper helper) {
        SlowRegionGameTestCases.removedBlockEntitiesAreForgotten(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void ticksDueTogetherRunInOneTick(GameTestHelper helper) {
        SlowRegionGameTestCases.ticksDueTogetherRunInOneTick(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.CLOCK_BATCH, timeoutTicks = 3000)
    public static void workersKnowTheirPhase(GameTestHelper helper) {
        SlowRegionGameTestCases.workersKnowTheirPhase(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "slowRegionsSitOut",
        timeoutTicks = 6000)
    public static void playersTickWhenTheirRegionSitsOut(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhenTheirRegionSitsOut(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsLook", timeoutTicks = 3000)
    public static void aLookAtScheduledTicksStopsTheirRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aLookAtScheduledTicksStopsTheirRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsMake", timeoutTicks = 6000)
    public static void whatARegionMakesTicksInItsNextTick(GameTestHelper helper) {
        SlowRegionGameTestCases.whatARegionMakesTicksInItsNextTick(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsMakeSlow", timeoutTicks = 6000)
    public static void whatASlowRegionMakesTicksInItsNextTick(GameTestHelper helper) {
        SlowRegionGameTestCases.whatASlowRegionMakesTicksInItsNextTick(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsMakeMain", timeoutTicks = 6000)
    public static void whatTheMainThreadMakesKeepsInStep(GameTestHelper helper) {
        SlowRegionGameTestCases.whatTheMainThreadMakesKeepsInStep(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsMakeLoaded", timeoutTicks = 6000)
    public static void aNewBlockEntityIsLoadedBeforeItTicks(GameTestHelper helper) {
        SlowRegionGameTestCases.aNewBlockEntityIsLoadedBeforeItTicks(helper, (pos, onLoad) ->
            new BellBlockEntity(pos, Blocks.BELL.defaultBlockState()) {
                @Override
                public void onLoad() {
                    super.onLoad();
                    onLoad.run();
                }
            });
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsMakeStop", timeoutTicks = 6000)
    public static void aStoppedRegionGoesOnInTheSameTick(GameTestHelper helper) {
        SlowRegionGameTestCases.aStoppedRegionGoesOnInTheSameTick(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.THROTTLED_BATCH + "Slices", timeoutTicks = 6000)
    public static void aThrottledRegionLeavesNothingOut(GameTestHelper helper) {
        SlowRegionGameTestCases.aThrottledRegionLeavesNothingOut(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "slowRegionsRide",
        timeoutTicks = 3000)
    public static void aRegionWithASlowRideGetsOn(GameTestHelper helper) {
        SlowRegionGameTestCases.aRegionWithASlowRideGetsOn(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public static void dueTicksWaitUntilTheirChunkTicksAgain(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksWaitUntilTheirChunkTicksAgain(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public static void dueTicksWaitInAChunkThatStaysInItsRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksWaitInAChunkThatStaysInItsRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public static void dueTicksKeepTheirTimeWhenRegionsSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.dueTicksKeepTheirTimeWhenRegionsSplit(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerAsksForTheScheduledTicksOfAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerAsksForTheScheduledTicksOfAnotherRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerSearchesCopiesBetweenRegions(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerSearchesCopiesBetweenRegions(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerFindsEntitiesInAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerFindsEntitiesInAnotherRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerMovesAnEntityIntoAnotherRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerMovesAnEntityIntoAnotherRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void anEntityRemovedWhileItMovesStaysGone(GameTestHelper helper) {
        SlowRegionGameTestCases.anEntityRemovedWhileItMovesStaysGone(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerLoadsAChunkThatIsOnlyInMemory(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerLoadsAChunkThatIsOnlyInMemory(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aChunkIsNotUnloadedInTheMiddleOfItsTick(GameTestHelper helper) {
        SlowRegionGameTestCases.aChunkIsNotUnloadedInTheMiddleOfItsTick(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        SlowRegionGameTestCases.aWorkerGetsAChunkThatIsNotLoaded(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.ASK_BATCH, timeoutTicks = 3000)
    public static void aBarrierWorkerGetsAChunkThatIsNotLoaded(GameTestHelper helper) {
        SlowRegionGameTestCases.aBarrierWorkerGetsAChunkThatIsNotLoaded(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public static void anUnloadedChunkKeepsItsDelays(GameTestHelper helper) {
        SlowRegionGameTestCases.anUnloadedChunkKeepsItsDelays(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = SlowRegionGameTestCases.DUE_BATCH, timeoutTicks = 3000)
    public static void regionsNumberTheirTicksOneByOne(GameTestHelper helper) {
        SlowRegionGameTestCases.regionsNumberTheirTicksOneByOne(helper);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsSetBack", timeoutTicks = 3000)
    public static void ticksGoOnWhenTheTimeIsSetBack(GameTestHelper helper) {
        SlowRegionGameTestCases.ticksGoOnWhenTheTimeIsSetBack(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "slowRegionsEvents",
        timeoutTicks = 3000)
    public static void blockEventsThatHaveToWaitHoldNothingUp(GameTestHelper helper) {
        SlowRegionGameTestCases.blockEventsThatHaveToWaitHoldNothingUp(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air",
        batch = "slowRegionsSearch", timeoutTicks = 8000)
    public static void mobsDoNotSearchMoreOftenInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.mobsDoNotSearchMoreOftenInASlowRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = "slowRegionsTraveller", timeoutTicks = 1200)
    public static void playersTickWhileTheyTravel(GameTestHelper helper) {
        SlowRegionGameTestCases.playersTickWhileTheyTravel(helper,
            RegionalChunkGameTests::makeNegotiatedMockPlayer);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.ONE_WORKER_BATCH
        + "Flood", timeoutTicks = 1200)
    public static void aFloodOfScheduledTicksKeepsMoving(GameTestHelper helper) {
        SlowRegionGameTestCases.aFloodOfScheduledTicksKeepsMoving(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void redstoneStaysInStepInASlowRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.redstoneStaysInStepInASlowRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void redstoneStaysInStepWhenRegionsMergeAndSplit(GameTestHelper helper) {
        SlowRegionGameTestCases.redstoneStaysInStepWhenRegionsMergeAndSplit(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void aDelayCountsTheTicksOfItsRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.aDelayCountsTheTicksOfItsRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.THROTTLED_BATCH,
        timeoutTicks = 1200)
    public static void pistonsStayInStepInAThrottledRegion(GameTestHelper helper) {
        SlowRegionGameTestCases.pistonsStayInStepInAThrottledRegion(helper);
    }

    @GameTest(template = "bastion/blocks/air", batch = SlowRegionGameTestCases.BATCH,
        timeoutTicks = 1200)
    public static void aLateRegionStartsBetweenServerTicks(GameTestHelper helper) {
        SlowRegionGameTestCases.aLateRegionStartsBetweenServerTicks(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "entityMove")
    public static void aPathMayEndWhileABlockChangeReadsIt(GameTestHelper helper) {
        EntityMoveGameTestCases.aPathMayEndWhileABlockChangeReadsIt(helper);
    }

    @GameTest(template = "bastion/blocks/air", timeoutTicks = 200, batch = "poi")
    public static void theDistanceToAVillageFollowsThePoints(GameTestHelper helper) {
        PoiGameTestCases.theDistanceToAVillageFollowsThePoints(helper);
    }

    private static ServerPlayer makeNegotiatedMockPlayer(ServerLevel level, String name) {
        return makeNegotiatedMockPlayer(level, name, new ChannelHandlerAdapter() { });
    }

    private static ServerPlayer makeNegotiatedMockPlayer(ServerLevel level, String name,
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
        NetworkRegistry.configureMockConnection(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }
}
