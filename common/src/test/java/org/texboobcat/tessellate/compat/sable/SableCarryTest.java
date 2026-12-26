package org.texboobcat.tessellate.compat.sable;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;
import org.texboobcat.tessellate.compat.sable.SableCarry.Movements;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SableCarryTest {

    // An entity that stands still on a sub-level has to end where it would be in a region that
    // keeps up, whatever ticks it misses and makes up for.
    @Test
    void anEntityThatTicksIrregularlyStaysWhereItIsOnTheSubLevel() {
        Random random = new Random(3);
        for (int round = 0; round < 200; round++) {
            Movements movements = new Movements();
            Vec3 start = new Vec3(1.0e7 + 3.0, 70.0, -1.0e7 + 5.0);
            Vector3d expected = new Vector3d(start.x, start.y, start.z);
            Vec3 entity = start;
            int last = 1;
            for (int now = 2; now < 200; now++) {
                Matrix4d movement = movement(random, expected);
                movements.add(now, movement);
                movement.transformPosition(expected);
                int ticks = now - last > 20 ? 1 : random.nextInt(4) - 1;
                for (int i = 0; i < ticks; i++) {
                    if (last != now - 1) {
                        entity = moved(entity, movements.between(entity, last, now));
                    }
                    // What Sable does in each tick of the entity.
                    Vector3d carried = movement.transformPosition(
                        new Vector3d(entity.x, entity.y, entity.z));
                    entity = new Vec3(carried.x, carried.y, carried.z);
                    last = now;
                }
                if (ticks > 0) {
                    assertEquals(0.0, entity.distanceTo(
                        new Vec3(expected.x, expected.y, expected.z)), 1.0e-4);
                }
            }
        }
    }

    @Test
    void onlyTheMissedMovementsCount() {
        Movements movements = new Movements();
        for (int tick = 1; tick <= 5; tick++) {
            movements.add(tick, new Matrix4d().translation(Math.pow(10.0, tick), 0.0, 0.0));
        }

        assertEquals(new Vec3(11000.0, 0.0, 0.0), movements.between(Vec3.ZERO, 2, 5));
        assertEquals(new Vec3(-100000.0, 0.0, 0.0), movements.between(Vec3.ZERO, 5, 5));
        assertNull(movements.between(Vec3.ZERO, 7, 9), "it did not move then");
    }

    @Test
    void movementsFromLongAgoAreForgotten() {
        Movements movements = new Movements();
        movements.add(3, new Matrix4d().translation(1.0, 0.0, 0.0));
        movements.add(90, new Matrix4d().translation(2.0, 0.0, 0.0));

        assertEquals(new Vec3(3.0, 0.0, 0.0), movements.between(Vec3.ZERO, 2, 130));
        assertNull(movements.between(Vec3.ZERO, 2, 131), "not only some of them");
        movements.add(131, new Matrix4d().translation(4.0, 0.0, 0.0));
        assertEquals(new Vec3(2.0, 0.0, 0.0), movements.between(Vec3.ZERO, 10, 131));
    }

    // Around the entity, with a jump now and then.
    private static Matrix4d movement(Random random, Vector3d around) {
        double reach = random.nextInt(50) == 0 ? 500.0 : 0.5;
        return new Matrix4d()
            .translation(around.x + random.nextDouble() * reach, around.y,
                around.z + random.nextDouble() * reach)
            .rotateY(random.nextDouble() * 0.1)
            .translate(-around.x, -around.y, -around.z);
    }

    private static Vec3 moved(Vec3 entity, Vec3 movement) {
        return movement == null ? entity : entity.add(movement);
    }
}
