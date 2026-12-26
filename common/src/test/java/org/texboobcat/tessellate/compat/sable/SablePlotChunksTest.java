package org.texboobcat.tessellate.compat.sable;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link SablePlotChunks} against stand-ins with the signatures of Sable's classes. */
class SablePlotChunksTest {

    private static final String CONTAINER = SableStandIns.CONTAINER;
    private static final String SUB_LEVEL = SableStandIns.SUB_LEVEL;
    private static final String TRACKING_ENTITY =
        SablePlotChunks.TRACKING_ENTITY.replace('.', '/');
    private static final String POSE = "dev/ryanhcode/sable/companion/math/Pose3d";
    // From the world to the plot, in blocks.
    private static final double PLOT_X = 1600.0;
    private static final double PLOT_Z = -3200.0;

    @BeforeEach
    @AfterEach
    void clearLedger() {
        PatchTestKit.resetLedger();
    }

    @Test
    void theChunksAroundWhereAnEntityIsOnItsSubLevelAreKnown() throws Throwable {
        // The entity is at 8, 8 in the world, so in chunk 100, -200 on the sub-level.
        assertEquals(List.of(true, true, true, false, false, false),
            around("test/Rider", 100, -200, 97, -197, 103, -203, 104, -200, 100, -204, 0, 0));
    }

    @Test
    void anEntityOnNoSubLevelIsAtNoPlot() throws Throwable {
        assertEquals(List.of(false, false), around("test/Walker", 100, -200, 0, 0));
    }

    private static List<Boolean> around(String entity, int... chunks) throws Throwable {
        return PatchTestKit.withDisableSwitch("sable.level-accelerator.*", loader -> {
            standIns().forEach(loader::add);
            loader.add(entity("test/Rider", true));
            loader.add(entity("test/Walker", false));
            Class<?> type = loader.load(SablePlotChunks.class.getName());
            Method create = type.getDeclaredMethod("create");
            create.setAccessible(true);
            Object resolver = create.invoke(null);
            Class<?> vec3 = loader.load(Vec3.class.getName());
            Method isAround = type.getDeclaredMethod("isAroundOnSubLevel", Object.class, vec3,
                int.class, int.class);
            isAround.setAccessible(true);
            Object rider = PatchTestKit.construct(loader.load(entity.replace('/', '.')));
            Object position = vec3.getConstructor(double.class, double.class,
                double.class).newInstance(8.0, 64.0, 8.0);
            List<Boolean> answers = new ArrayList<>();
            for (int i = 0; i < chunks.length; i += 2) {
                answers.add((Boolean) isAround.invoke(resolver, rider, position, chunks[i],
                    chunks[i + 1]));
            }
            return answers;
        });
    }

    /** All that SablePlotChunks looks up. No chunk is in bounds. */
    static List<ClassNode> standIns() {
        ClassNode tracking = PatchTestKit.newInterface(TRACKING_ENTITY);
        tracking.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
            "sable$getTrackingSubLevel", "()L" + SUB_LEVEL + ";", null, null).visitEnd();
        ClassNode subLevel = PatchTestKit.newClass(SUB_LEVEL);
        PatchTestKit.defaultConstructor(subLevel);
        PatchTestKit.method(subLevel, Opcodes.ACC_PUBLIC, "logicalPose", "()L" + POSE + ";")
            .newObject(POSE).returnTop();
        return List.of(container(), PatchTestKit.finish(tracking), PatchTestKit.finish(subLevel),
            pose());
    }

    private static ClassNode container() {
        ClassNode node = PatchTestKit.newClass(CONTAINER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getContainer",
                "(L" + SableStandIns.LEVEL + ";)L" + CONTAINER + ";")
            .probe("getContainer").newObject(CONTAINER).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "inBounds", "(II)Z")
            .probe("inBounds").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getChunk",
            "(L" + SableStandIns.CHUNK_POS + ";)L" + SableStandIns.LEVEL_CHUNK + ";").ret();
        return PatchTestKit.finish(node);
    }

    private static ClassNode pose() {
        ClassNode node = PatchTestKit.newClass(POSE);
        PatchTestKit.defaultConstructor(node);
        var inverse = node.visitMethod(Opcodes.ACC_PUBLIC, "transformPositionInverse",
            "(Lorg/joml/Vector3d;)Lorg/joml/Vector3d;", null, null);
        inverse.visitVarInsn(Opcodes.ALOAD, 1);
        inverse.visitLdcInsn(PLOT_X);
        inverse.visitInsn(Opcodes.DCONST_0);
        inverse.visitLdcInsn(PLOT_Z);
        inverse.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/joml/Vector3d", "add",
            "(DDD)Lorg/joml/Vector3d;", false);
        inverse.visitInsn(Opcodes.ARETURN);
        return PatchTestKit.finish(node);
    }

    private static ClassNode entity(String name, boolean onSubLevel) {
        ClassNode node = PatchTestKit.newClass(name, TRACKING_ENTITY);
        PatchTestKit.defaultConstructor(node);
        var code = PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "sable$getTrackingSubLevel",
            "()L" + SUB_LEVEL + ";");
        if (onSubLevel) {
            code.newObject(SUB_LEVEL).returnTop();
        } else {
            code.ret();
        }
        return PatchTestKit.finish(node);
    }
}
