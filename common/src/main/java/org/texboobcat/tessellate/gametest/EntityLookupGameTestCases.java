package org.texboobcat.tessellate.gametest;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import org.texboobcat.tessellate.mixin.accessor.ServerLevelEntityManagerAccessor;

import java.util.UUID;

public final class EntityLookupGameTestCases {

    private EntityLookupGameTestCases() {
    }

    // Mods look up a pet's owner without checking that it has one.
    public static void noEntityHasANullUuid(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        if (level.getEntity((UUID) null) != null) {
            helper.fail("found an entity without a UUID");
        }
        if (((ServerLevelEntityManagerAccessor) level).tessellate$getEntityManager()
                .isLoaded(null)) {
            helper.fail("an entity without a UUID is loaded");
        }
        helper.succeed();
    }
}
