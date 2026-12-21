package org.texboobcat.tessellate.neoforge.gametest;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.texboobcat.tessellate.gametest.RegionalChunkGameTestCases;

import java.util.UUID;

@GameTestHolder("minecraft")
@PrefixGameTestTemplate(false)
public final class RegionalChunkGameTests {

    private RegionalChunkGameTests() {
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

    private static ServerPlayer makeNegotiatedMockPlayer(ServerLevel level, String name) {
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
        new EmbeddedChannel(connection);
        NetworkRegistry.configureMockConnection(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        return player;
    }
}
