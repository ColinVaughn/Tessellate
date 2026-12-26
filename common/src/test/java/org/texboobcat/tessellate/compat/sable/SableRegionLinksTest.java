package org.texboobcat.tessellate.compat.sable;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.IsolatedLoader;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Probe;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link SableRegionLinks} against stand-ins with the signatures of Sable's classes. */
class SableRegionLinksTest {

    private static final String CONTAINER = SableStandIns.CONTAINER;
    private static final String SUB_LEVEL = SableStandIns.SUB_LEVEL;
    private static final String PLOT = SableStandIns.LEVEL_PLOT;
    private static final String BLOCK_BOX = "dev/ryanhcode/sable/companion/math/BoundingBox3ic";
    private static final String WORLD_BOX = "dev/ryanhcode/sable/companion/math/BoundingBox3dc";
    private static final String POSE = "dev/ryanhcode/sable/companion/math/Pose3d";
    private static final int EMPTY_MIN = Integer.MAX_VALUE;
    private static final int EMPTY_MAX = Integer.MIN_VALUE;

    @BeforeEach
    @AfterEach
    void clearLedger() {
        PatchTestKit.resetLedger();
    }

    @Test
    void aSubLevelLinksItsPlotToWhereItIs() throws Throwable {
        // Cells of 4 chunks. The plot's blocks are in chunk 100, 200, the sub-level in chunks -1
        // and 0.
        assertEquals(List.of("[25, 50, 25, 50] [-1, 0, 0, 0]"),
            links(new int[] {1600, 3200, 1610, 3215}, new int[] {-3, 2, 7, 9}, 2, 5));
    }

    @Test
    void aSubLevelWithoutBlocksLinksOnlyTheCenterOfItsPlot() throws Throwable {
        assertEquals(List.of("[25, 50, 25, 50] [25, 50, 25, 50]"), links(
            new int[] {EMPTY_MIN, EMPTY_MIN, EMPTY_MAX, EMPTY_MAX}, new int[] {1, 2, 7, 9}, 2, 5));
    }

    @Test
    void aSubLevelThatHasNotTickedComputesItsBoundsFirst() throws Throwable {
        Probe.reset();
        assertEquals(List.of("[25, 50, 25, 50] [25, 50, 25, 50]"),
            links(new int[] {1600, 3200, 1610, 3215}, new int[] {0, 0, 0, 0}, 0, 0));
        assertEquals(List.of("updateBoundingBox"), updates());
    }

    @Test
    void onlyASubLevelThatMovedOutOfItsBoundsComputesThemAgain() throws Throwable {
        int[] plot = {1600, 3200, 1610, 3215};
        int[] world = {-3, 2, 7, 9};
        Probe.reset();
        links(plot, world, 2, 5);
        links(plot, world, 20, -10);
        assertEquals(List.of(), updates());
        links(plot, world, 2, 5000);
        assertEquals(List.of("updateBoundingBox"), updates());
    }

    private static List<String> updates() {
        return Probe.hits().stream().map(Probe.Hit::label).toList();
    }

    // The links as "home away", collected in a copy of Tessellate's classes that sees the stand-ins.
    private static List<String> links(int[] plotBounds, int[] worldBounds, int x, int z)
            throws Throwable {
        return PatchTestKit.withDisableSwitch("sable.plot-chunks.*", loader -> {
            loader.add(box(BLOCK_BOX, "I"));
            loader.add(box(WORLD_BOX, "D"));
            loader.add(boxOf("test/PlotBox", BLOCK_BOX, "I", plotBounds));
            loader.add(boxOf("test/WorldBox", WORLD_BOX, "D", worldBounds));
            loader.add(plot());
            loader.add(pose(x, z));
            loader.add(subLevel());
            loader.add(container());
            return collect(loader);
        });
    }

    private static List<String> collect(IsolatedLoader loader) throws Throwable {
        PatchTestKit.invokeStatic(loader.load(SableCompat.class.getName()), "init", "2.0.6");
        assertTrue(PatchTestKit.isolatedRecords(loader).toString().contains(
            "id=sable.sub-levels.region-links, modId=sable, target="
                + CONTAINER.replace('/', '.') + ", status=APPLIED"),
            PatchTestKit.isolatedRecords(loader).toString());
        Class<?> type = loader.load(SableRegionLinks.class.getName());
        Method create = type.getDeclaredMethod("create");
        create.setAccessible(true);
        Object source = create.invoke(null);
        Method collect = null;
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals("collect")) {
                collect = method;
            }
        }
        collect.setAccessible(true);
        List<Object> links = new ArrayList<>();
        Consumer<Object> sink = links::add;
        collect.invoke(source, null, 2, sink);
        List<String> texts = new ArrayList<>();
        for (Object link : links) {
            texts.add(cells(link, "home") + " " + cells(link, "away"));
        }
        return texts;
    }

    private static String cells(Object link, String which) throws ReflectiveOperationException {
        Object cells = get(link, which);
        return List.of(get(cells, "minX"), get(cells, "minZ"), get(cells, "maxX"),
            get(cells, "maxZ")).toString();
    }

    private static Object get(Object record, String accessor) throws ReflectiveOperationException {
        Method method = record.getClass().getMethod(accessor);
        method.setAccessible(true);
        return method.invoke(record);
    }

    private static ClassNode box(String name, String unit) {
        ClassNode node = PatchTestKit.newInterface(name);
        for (String end : List.of("minX", "minY", "minZ", "maxX", "maxY", "maxZ")) {
            node.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, end, "()" + unit, null,
                null).visitEnd();
        }
        return PatchTestKit.finish(node);
    }

    private static ClassNode boxOf(String name, String type, String unit, int[] bounds) {
        ClassNode node = PatchTestKit.newClass(name, type);
        PatchTestKit.defaultConstructor(node);
        String[] ends = {"minX", "minZ", "maxX", "maxZ", "minY", "maxY"};
        for (int i = 0; i < ends.length; i++) {
            var method = node.visitMethod(Opcodes.ACC_PUBLIC, ends[i], "()" + unit, null, null);
            method.visitLdcInsn(i < bounds.length ? bounds[i] : 0);
            if (unit.equals("D")) {
                method.visitInsn(Opcodes.I2D);
            }
            method.visitInsn(unit.equals("D") ? Opcodes.DRETURN : Opcodes.IRETURN);
        }
        return PatchTestKit.finish(node);
    }

    private static ClassNode plot() {
        ClassNode node = PatchTestKit.newClass(PLOT);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getBoundingBox", "()L" + BLOCK_BOX + ";")
            .newObject("test/PlotBox").returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getCenterChunk",
                "()L" + SableStandIns.CHUNK_POS + ";")
            .typeInsn(Opcodes.NEW, SableStandIns.CHUNK_POS).op(Opcodes.DUP)
            .iconst(100).iconst(200)
            .invokespecial(SableStandIns.CHUNK_POS, "<init>", "(II)V")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    private static ClassNode pose(int x, int z) {
        ClassNode node = PatchTestKit.newClass(POSE);
        PatchTestKit.defaultConstructor(node);
        var position = node.visitMethod(Opcodes.ACC_PUBLIC, "position", "()Lorg/joml/Vector3d;",
            null, null);
        position.visitTypeInsn(Opcodes.NEW, "org/joml/Vector3d");
        position.visitInsn(Opcodes.DUP);
        position.visitLdcInsn((double) x);
        position.visitInsn(Opcodes.DCONST_0);
        position.visitLdcInsn((double) z);
        position.visitMethodInsn(Opcodes.INVOKESPECIAL, "org/joml/Vector3d", "<init>", "(DDD)V",
            false);
        position.visitInsn(Opcodes.ARETURN);
        return PatchTestKit.finish(node);
    }

    private static ClassNode subLevel() {
        ClassNode node = PatchTestKit.newClass(SUB_LEVEL);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getPlot", "()L" + PLOT + ";")
            .newObject(PLOT).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "boundingBox", "()L" + WORLD_BOX + ";")
            .newObject("test/WorldBox").returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "logicalPose", "()L" + POSE + ";")
            .newObject(POSE).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "updateBoundingBox", "()V")
            .probe("updateBoundingBox").ret();
        return PatchTestKit.finish(node);
    }

    // With an overload that takes a class this side lacks, as Sable's takes a ClientLevel.
    private static ClassNode container() {
        ClassNode node = PatchTestKit.newClass(CONTAINER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getContainer",
                "(L" + SableStandIns.LEVEL + ";)L" + CONTAINER + ";")
            .newObject(CONTAINER).returnTop();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getContainer",
            "(Ltest/ClientOnly;)L" + CONTAINER + ";").ret();
        PatchTestKit.method(node, Opcodes.ACC_PUBLIC, "getAllSubLevels", "()Ljava/util/List;")
            .newObject(SUB_LEVEL)
            .invokestatic("java/util/Collections", "singletonList",
                "(Ljava/lang/Object;)Ljava/util/List;")
            .returnTop();
        return PatchTestKit.finish(node);
    }
}
