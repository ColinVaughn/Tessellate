package org.texboobcat.tessellate.region;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.api.TessellateApi;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MainThreadTypesTest {

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @AfterEach
    void tearDown() {
        MainThreadTypes.configureEntities(List.of());
        MainThreadTypes.configureRemoteEntities(List.of());
        MainThreadTypes.configureBlockEntities(List.of());
        RegionTracker.reset();
    }

    @Test
    void idRegistrationNamesTheCaller() {
        assertFalse(TessellateApi.requiresMainThreadEntityTick(EntityType.CAMEL));
        TessellateApi.registerMainThreadEntityId(ResourceLocation.withDefaultNamespace("camel"));
        TessellateApi.registerMainThreadBlockEntityId(ResourceLocation.withDefaultNamespace("smoker"));

        assertTrue(TessellateApi.requiresMainThreadEntityTick(EntityType.CAMEL));
        assertTrue(TessellateApi.requiresMainThreadBlockEntityTick(BlockEntityType.SMOKER));
        assertTrue(MainThreadTypes.describe().contains(new MainThreadTypes.Entry("entity",
            "minecraft:camel", MainThreadTypes.Source.API, MainThreadTypesTest.class.getName())));
    }

    @Test
    void describeReportsEachSource() {
        MainThreadTypes.configureEntities(List.of("minecraft:goat"));
        MainThreadTypes.configureRemoteEntities(List.of("minecraft:frog"));

        List<MainThreadTypes.Entry> entries = MainThreadTypes.describe();
        assertTrue(entries.contains(new MainThreadTypes.Entry("entity", "minecraft:goat",
            MainThreadTypes.Source.CONFIG, "")));
        assertTrue(entries.contains(new MainThreadTypes.Entry("entity", "minecraft:frog",
            MainThreadTypes.Source.REMOTE, "")));
    }

    @Test
    void apiVersionIsCurrent() {
        assertEquals(2, TessellateApi.apiVersion());
    }

    @Test
    void fallbackResetNeverUndoesAForcedSerialDecision() {
        assertFalse(RegionTracker.resetDegradedSerial(), "nothing to reset while parallel");

        RegionTracker.forceSerial("configured override");
        assertFalse(RegionTracker.resetDegradedSerial());
        assertFalse(RegionTracker.parallelAllowed());
    }
}
