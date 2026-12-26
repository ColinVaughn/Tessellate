package org.texboobcat.tessellate.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.texboobcat.tessellate.region.CarriedEntities;
import org.texboobcat.tessellate.region.RegionLinks;
import org.texboobcat.tessellate.region.RegionTracker;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Which movements an entity that ticks irregularly is told to make up for. */
public final class CarriedEntityGameTestCases {

    private CarriedEntityGameTestCases() {
    }

    public static void anEntityMakesUpForTheTicksItMissed(GameTestHelper helper) {
        run(helper, entity -> {
            entity.tick();
            entity.pass(1);
            entity.expect("in each tick");
            entity.pass(3);
            entity.expect("after two missed ones", "3 back");
            entity.expect("a second time in one tick", "0 back");
        });
    }

    public static void aTeleportedEntityMakesUpForWhatComesAfter(GameTestHelper helper) {
        run(helper, entity -> {
            entity.tick();
            entity.pass(4);
            entity.moveOneBlock();
            entity.pass(2);
            entity.expect("teleported between ticks", "2 back, teleported");
            entity.pass(4);
            entity.moveOneBlock();
            entity.expect("teleported right before its tick");
            entity.moveOneBlock();
            entity.expect("ticks again after its tick and a teleport", "0 back, teleported");
            entity.pass(4);
            entity.command("tp @s ~ ~1 ~");
            entity.expect("moved relative to itself", "4 back, teleported");
            entity.pass(4);
            entity.command("execute positioned ~0.2 ~ ~ run tp @s ~ ~ ~");
            entity.expect("moved from beside itself", "4 back, teleported");
            entity.pass(4);
            entity.command("execute positioned ~5 ~ ~ run tp @s ~ ~ ~");
            entity.pass(2);
            entity.expect("moved to another place", "2 back, teleported");
            entity.pass(4);
            entity.command("tp @s ~ ~ ~ ~90 ~");
            entity.expect("turned", "4 back");
            entity.pass(4);
            // Exactly, and not as 1.0E7.
            entity.command("tp @s " + new BigDecimal(entity.entity.getX()).toPlainString() + " "
                + new BigDecimal(entity.entity.getY()).toPlainString() + " "
                + new BigDecimal(entity.entity.getZ()).toPlainString());
            entity.pass(2);
            entity.expect("teleported to where it is", "2 back, teleported");
        });
    }

    /** {@code cancelTicks} has the mod loader cancel the ticks of the entities that match. */
    public static void aCancelledTickMovesNothing(GameTestHelper helper,
                                                  Consumer<Predicate<Entity>> cancelTicks) {
        run(helper, entity -> {
            boolean[] cancelled = new boolean[1];
            cancelTicks.accept(other -> cancelled[0] && other == entity.entity);
            entity.tick();
            cancelled[0] = true;
            int ticks = entity.entity.tickCount;
            entity.expect("a second tick that is cancelled");
            entity.pass(4);
            entity.expect("cancelled after missed ones");
            entity.pass(4);
            entity.expect("cancelled again");
            helper.assertTrue(entity.entity.tickCount == ticks + 3, "it was not its turn");
            cancelled[0] = false;
            entity.pass(1);
            entity.expect("free again");
            entity.pass(3);
            entity.expect("after two missed ones", "3 back");
        });
    }

    private static void run(GameTestHelper helper, Consumer<Carried> test) {
        RegionTracker.quiesceAndDrain();
        Carried carried = new Carried(helper);
        CarriedEntities.Carrier[] before = new CarriedEntities.Carrier[1];
        before[0] = CarriedEntities.register((entity, last, now, teleported) -> {
            if (entity == carried.entity) {
                carried.adjusted.add(now - last + " back" + (teleported ? ", teleported" : ""));
            } else if (before[0] != null) {
                before[0].adjust(entity, last, now, teleported);
            }
        });
        try {
            test.accept(carried);
        } finally {
            CarriedEntities.register(before[0]);
        }
        helper.succeed();
    }

    private static final class Carried {

        private final GameTestHelper helper;
        private final ServerLevel level;
        // Not in the level, so that only the test ticks it.
        private final Entity entity;
        private final List<String> adjusted = new ArrayList<>();

        private Carried(GameTestHelper helper) {
            this.helper = helper;
            this.level = helper.getLevel();
            this.entity = EntityType.ARMOR_STAND.create(this.level);
            BlockPos start = helper.absolutePos(BlockPos.ZERO).above(2);
            this.entity.setPos(start.getX() + 0.5, start.getY(), start.getZ() + 0.5);
            pass(1);
        }

        private void pass(int levelTicks) {
            for (int i = 0; i < levelTicks; i++) {
                RegionLinks.update(this.level);
            }
        }

        private void moveOneBlock() {
            this.entity.moveTo(this.entity.getX() + 1.0, this.entity.getY(), this.entity.getZ(),
                0.0F, 0.0F);
        }

        private void tick() {
            this.level.tickNonPassenger(this.entity);
        }

        private void expect(String when, String... adjustments) {
            this.adjusted.clear();
            tick();
            this.helper.assertTrue(this.adjusted.equals(List.of(adjustments)),
                when + ": " + this.adjusted);
        }

        private void command(String command) {
            this.level.getServer().getCommands().performPrefixedCommand(
                this.level.getServer().createCommandSourceStack().withLevel(this.level)
                    .withEntity(this.entity).withPosition(this.entity.position())
                    .withSuppressedOutput(), command);
        }
    }
}
