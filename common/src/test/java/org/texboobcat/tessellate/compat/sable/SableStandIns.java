package org.texboobcat.tessellate.compat.sable;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;
import org.texboobcat.tessellate.compat.patch.PatchTestKit;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.Code;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.objectweb.asm.Opcodes.ACC_FINAL;
import static org.objectweb.asm.Opcodes.ACC_PRIVATE;
import static org.objectweb.asm.Opcodes.ACC_PUBLIC;
import static org.objectweb.asm.Opcodes.ACC_STATIC;
import static org.objectweb.asm.Opcodes.ACC_SYNTHETIC;

/**
 * Synthetic stand-ins for the Sable classes {@link SablePatches} targets. Each has the members,
 * descriptors and calls the patches look for in Sable 2.0.6 (read with {@code javap -p -c}), with
 * simplified bodies that report to {@link PatchTestKit.Probe}. No Sable code is copied.
 */
final class SableStandIns {

    static final String LEVEL = "net/minecraft/world/level/Level";
    static final String SERVER_LEVEL = "net/minecraft/server/level/ServerLevel";
    static final String LEVEL_CHUNK = "net/minecraft/world/level/chunk/LevelChunk";
    static final String SECTION_POS = "net/minecraft/core/SectionPos";
    static final String SECTION = "net/minecraft/world/level/chunk/LevelChunkSection";
    static final String BLOCK_STATE = "net/minecraft/world/level/block/state/BlockState";
    static final String BLOCK_POS = "net/minecraft/core/BlockPos";
    static final String BLOCK_GETTER = "net/minecraft/world/level/BlockGetter";
    static final String CHUNK_POS = "net/minecraft/world/level/ChunkPos";
    static final String HOOKS = "org/texboobcat/tessellate/compat/sable/SableHooks";

    static final String ACCELERATOR = "dev/ryanhcode/sable/util/LevelAccelerator";
    static final String PHYSICS_SYSTEM =
        "dev/ryanhcode/sable/sublevel/system/SubLevelPhysicsSystem";
    static final String RAPIER = "dev/ryanhcode/sable/physics/impl/rapier/RapierPhysicsPipeline";
    static final String VOXEL = "dev/ryanhcode/sable/physics/chunk/VoxelNeighborhoodState";
    static final String COMMON_EVENTS = "dev/ryanhcode/sable/SableCommonEvents";

    static final String PHYSICS_OBJECT = SablePatches.PHYSICS_OBJECT.replace('.', '/');
    static final String OBJECT_SET = "it/unimi/dsi/fastutil/objects/ReferenceOpenHashSet";
    static final String OBSERVER = "dev/ryanhcode/sable/api/sublevel/SubLevelObserver";
    static final String CONTAINER = "dev/ryanhcode/sable/api/sublevel/SubLevelContainer";
    static final String SERVER_CONTAINER =
        "dev/ryanhcode/sable/api/sublevel/ServerSubLevelContainer";
    static final String PLOT_HOLDER = "dev/ryanhcode/sable/sublevel/plot/PlotChunkHolder";
    static final String PIPELINE = "dev/ryanhcode/sable/api/physics/PhysicsPipeline";
    static final String SOLID_MEMO = VOXEL + "$1";
    static final String FULL_BLOCK_MEMO = VOXEL + "$2";
    static final String TICKETS =
        "dev/ryanhcode/sable/sublevel/system/ticket/PhysicsChunkTicketManager";
    static final String FILTER_ITERATOR =
        "dev/ryanhcode/sable/util/iterator/ListBackedFilterIterator";
    static final String KINEMATIC = "dev/ryanhcode/sable/api/sublevel/KinematicContraption";
    static final String BODY = "dev/ryanhcode/sable/api/physics/PhysicsPipelineBody";
    static final String LEVEL_PLOT = "dev/ryanhcode/sable/sublevel/plot/LevelPlot";
    static final String ASSEMBLY = "dev/ryanhcode/sable/api/SubLevelAssemblyHelper";
    static final String TRANSFORM = ASSEMBLY + "$AssemblyTransform";
    static final String SUB_LEVEL = "dev/ryanhcode/sable/sublevel/SubLevel";
    static final String SERVER_SUB_LEVEL = "dev/ryanhcode/sable/sublevel/ServerSubLevel";
    static final String SERIALIZER =
        "dev/ryanhcode/sable/sublevel/storage/serialization/SubLevelSerializer";
    static final String BODY_HANDLE = "dev/ryanhcode/sable/api/physics/handle/RigidBodyHandle";
    static final String HEAT_MAP =
        "dev/ryanhcode/sable/sublevel/plot/heat/SubLevelHeatMapManager";
    static final String MASS_TRACKER = "dev/ryanhcode/sable/api/physics/mass/MassTracker";
    static final String CENTER_OF_MASS_MEMO = MASS_TRACKER + "$1";
    static final String VECTOR = "Lorg/joml/Vector3dc;";
    static final String QUATERNION = "Lorg/joml/Quaterniondc;";
    static final String SHAPE = "net/minecraft/world/phys/shapes/VoxelShape";
    static final String OPEN_MAP = "it/unimi/dsi/fastutil/objects/Object2ObjectOpenHashMap";
    static final String LONG_MAP = "it/unimi/dsi/fastutil/longs/Long2ObjectOpenHashMap";
    static final String REFERENCE_LIST = "it/unimi/dsi/fastutil/objects/ReferenceArrayList";
    static final String OBJECT_LIST = "it/unimi/dsi/fastutil/objects/ObjectArrayList";
    static final String HASH_MAP = "java/util/HashMap";

    static final String BLOCK_CHANGE = "(L" + SECTION_POS + ";L" + SECTION + ";IIIL" + BLOCK_STATE
        + ";L" + BLOCK_STATE + ";)V";
    static final String LEVEL_GET_CHUNK = "(II)L" + LEVEL_CHUNK + ";";
    static final String GET_BLOCK_STATE = "(L" + BLOCK_POS + ";)L" + BLOCK_STATE + ";";
    static final String VOXEL_TEST = "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";L" + BLOCK_STATE
        + ";)Z";

    // Method keys (name + descriptor) of the members the patches change.
    static final String GRAB_CHUNK_FAST = "grabChunkFast(IIJ)L" + LEVEL_CHUNK + ";";
    static final String GET_CHUNK_II = "getChunk" + LEVEL_GET_CHUNK;
    static final String CLEAR_CACHE = "clearCache()V";
    static final String HANDLE_BLOCK_CHANGE = "handleBlockChange" + BLOCK_CHANGE;
    static final String TICK_PIPELINE = "tickPipelinePhysics(L" + SERVER_CONTAINER + ";)V";
    static final String SECTION_ADDITION = "handleChunkSectionAddition(L" + SECTION + ";IIIZ)V";
    static final String SECTION_REMOVAL = "handleChunkSectionRemoval(III)V";
    static final String EVENTS_HANDLE = "handleBlockChange(L" + SERVER_LEVEL + ";L" + LEVEL_CHUNK
        + ";IIIL" + BLOCK_STATE + ";L" + BLOCK_STATE + ";)V";
    static final String IS_SOLID = "isSolid" + VOXEL_TEST;
    static final String IS_FULL_BLOCK = "isFullBlock" + VOXEL_TEST;
    static final String MEMO_APPLY = "apply(L" + BLOCK_GETTER + ";L" + BLOCK_STATE
        + ";)Ljava/lang/Boolean;";
    static final String ADD_CONTRAPTION = "add(L" + KINEMATIC + ";)V";
    static final String REMOVE_CONTRAPTION = "remove(L" + KINEMATIC + ";)V";
    static final String APPLY_IMPULSE = "applyImpulse(L" + BODY + ";" + VECTOR + VECTOR + ")V";
    static final String LINEAR_AND_ANGULAR_IMPULSE = "applyLinearAndAngularImpulse(L" + BODY + ";"
        + VECTOR + VECTOR + "Z)V";
    static final String ADD_VELOCITY = "addLinearAndAngularVelocity(L" + BODY + ";" + VECTOR
        + VECTOR + ")V";
    static final String TELEPORT = "teleport(L" + BODY + ";" + VECTOR + QUATERNION + ")V";
    static final String WAKE_UP = "wakeUp(L" + BODY + ";)V";
    static final String LINEAR_VELOCITY = "getLinearVelocity(I)[D";
    static final String RAPIER_NATIVES = "dev/ryanhcode/sable/physics/impl/rapier/Rapier3D";
    static final String VELOCITY = "(L" + BODY + ";Lorg/joml/Vector3d;)Lorg/joml/Vector3d;";
    static final String CONTAINER_TICK = "tick()V";
    static final String MOVE_BLOCKS = "moveBlocks(L" + SERVER_LEVEL + ";L" + TRANSFORM
        + ";Ljava/lang/Iterable;)V";
    static final String EXPAND = "expandIfNecessary(L" + BLOCK_POS + ";)V";
    static final String UPDATE_MASS = "updateMassDataFromBlockChange(L" + SUB_LEVEL + ";L"
        + BLOCK_POS + ";L" + BLOCK_STATE + ";L" + BLOCK_STATE + ";Z)V";
    static final String ADD_INERTIA = "addBlockInertia(D)V";
    static final String CENTER_OF_MASS_APPLY = "apply(L" + BLOCK_GETTER + ";L" + BLOCK_STATE
        + ";)Ljava/lang/Object;";
    static final String INIT = "<init>()V";
    static final String QUERY_LAMBDA = "lambda$queryIntersecting$4(Ljava/util/function/Predicate;)"
        + "Ljava/util/Iterator;";

    private SableStandIns() {
    }

    /** Every patched stand-in, by binary name, as {@link SablePatches} names its targets. */
    static Map<String, ClassNode> targets() {
        Map<String, ClassNode> targets = new LinkedHashMap<>();
        targets.put(SablePatches.LEVEL_ACCELERATOR, accelerator());
        targets.put(SablePatches.PHYSICS_SYSTEM, physicsSystem());
        targets.put(SablePatches.COMMON_EVENTS, commonEvents());
        targets.put(SablePatches.RAPIER_PIPELINE, rapierPipeline());
        targets.put(SablePatches.RAPIER_NATIVES, rapierNatives("I"));
        targets.put(SablePatches.VOXEL_NEIGHBORHOOD, voxelNeighborhood());
        targets.put(SablePatches.VOXEL_SOLID_MEMO, solidMemo());
        targets.put(SablePatches.VOXEL_FULL_BLOCK_MEMO, fullBlockMemo());
        targets.put(SablePatches.TICKET_MANAGER, ticketManager());
        targets.put(SablePatches.SUB_LEVEL_CONTAINER, container());
        targets.put(SablePatches.SERVER_CONTAINER, serverContainer());
        targets.put(SablePatches.LEVEL_PLOT, levelPlot());
        targets.put(SablePatches.ASSEMBLY_HELPER, assemblyHelper());
        targets.put(SablePatches.SERVER_SUB_LEVEL, serverSubLevel());
        targets.put(SablePatches.SUB_LEVEL_SERIALIZER, serializer());
        targets.put(SablePatches.MASS_TRACKER, massTracker());
        targets.put(SablePatches.CENTER_OF_MASS_MEMO, centerOfMassMemo());
        targets.put(SablePatches.FLOATING_BLOCKS, floatingBlocks());
        targets.put(SablePatches.ENTITY_COLLISION, entityCollision());
        return targets;
    }

    /** Classes the stand-ins refer to, so they can be defined and verified. */
    static List<ClassNode> support() {
        return List.of(
            PatchTestKit.finish(PatchTestKit.newInterface(OBSERVER)),
            PatchTestKit.finish(PatchTestKit.newInterface(PHYSICS_OBJECT)),
            PatchTestKit.finish(PatchTestKit.newInterface(PIPELINE)),
            PatchTestKit.finish(PatchTestKit.newInterface(KINEMATIC)),
            body(),
            PatchTestKit.finish(PatchTestKit.newInterface(TRANSFORM)),
            PatchTestKit.finish(PatchTestKit.newInterface(SUB_LEVEL)),
            PatchTestKit.finish(PatchTestKit.newClass(HEAT_MAP)),
            PatchTestKit.finish(PatchTestKit.newClass(BODY_HANDLE)),
            filterIterator(), plotHolder());
    }

    private static ClassNode body() {
        ClassNode node = PatchTestKit.newInterface(BODY);
        node.methods.add(new org.objectweb.asm.tree.MethodNode(ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
            "isRemoved", "()Z", null, null));
        return PatchTestKit.finish(node);
    }

    /**
     * A loader with every stand-in and support class; {@code replacements} (for example the
     * patched form of one target) take the place of the stand-in with the same name.
     */
    static PatchTestKit.StandInLoader loader(ClassNode... replacements) {
        PatchTestKit.StandInLoader loader = PatchTestKit.loader();
        support().forEach(loader::add);
        targets().values().forEach(loader::add);
        for (ClassNode node : replacements) {
            loader.add(node);
        }
        return loader;
    }

    /**
     * {@code LevelAccelerator}: {@code getChunk(int, int)} and {@code clearCache()} touch the
     * one-chunk cache; {@code grabChunkFast} makes the two {@code Level.getChunk} calls (its
     * {@code isClientSide} branch is a branch on the key here, so nothing reads a null level).
     */
    static ClassNode accelerator() {
        ClassNode node = PatchTestKit.newClass(ACCELERATOR, BLOCK_GETTER);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "level", "L" + LEVEL + ";");
        PatchTestKit.field(node, ACC_PRIVATE, "cachedChunkPos", "J");
        PatchTestKit.field(node, ACC_PRIVATE, "cachedChunkObj", "L" + LEVEL_CHUNK + ";");

        PatchTestKit.method(node, ACC_PUBLIC, "<init>", "(L" + LEVEL + ";)V")
            .superInit()
            .aload(0).op(Opcodes.LCONST_0).putfield(ACCELERATOR, "cachedChunkPos", "J")
            .aload(0).aload(1).putfield(ACCELERATOR, "level", "L" + LEVEL + ";")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "clearCache", "()V")
            .probe("clearCache")
            .aload(0).op(Opcodes.ACONST_NULL)
            .putfield(ACCELERATOR, "cachedChunkObj", "L" + LEVEL_CHUNK + ";")
            .aload(0).op(Opcodes.LCONST_0).putfield(ACCELERATOR, "cachedChunkPos", "J")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getBlockState", GET_BLOCK_STATE)
            .aload(0).aload(0).aload(1).invokevirtual(ACCELERATOR, "getChunk",
                "(L" + BLOCK_POS + ";)L" + LEVEL_CHUNK + ";")
            .aload(1).invokevirtual(ACCELERATOR, "getBlockState",
                "(L" + LEVEL_CHUNK + ";L" + BLOCK_POS + ";)L" + BLOCK_STATE + ";")
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "getBlockState",
            "(L" + LEVEL_CHUNK + ";L" + BLOCK_POS + ";)L" + BLOCK_STATE + ";").ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getChunk", "(L" + BLOCK_POS + ";)L" + LEVEL_CHUNK
                + ";")
            .aload(0)
            .aload(1).invokevirtual(BLOCK_POS, "getX", "()I").iconst(4).op(Opcodes.ISHR)
            .aload(1).invokevirtual(BLOCK_POS, "getZ", "()I").iconst(4).op(Opcodes.ISHR)
            .invokevirtual(ACCELERATOR, "getChunk", LEVEL_GET_CHUNK)
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "getChunk", LEVEL_GET_CHUNK)
            .probe("getChunk")
            .iload(1).iload(2).invokestatic(CHUNK_POS, "asLong", "(II)J").lstore(3)
            .aload(0).iload(1).iload(2).lload(3)
            .invokevirtual(ACCELERATOR, "grabChunkFast", "(IIJ)L" + LEVEL_CHUNK + ";")
            .astore(5)
            .aload(0).aload(5).putfield(ACCELERATOR, "cachedChunkObj", "L" + LEVEL_CHUNK + ";")
            .aload(0).lload(3).putfield(ACCELERATOR, "cachedChunkPos", "J")
            .aload(5).returnTop();
        LabelNode server = new LabelNode();
        PatchTestKit.method(node, ACC_PRIVATE, "grabChunkFast", "(IIJ)L" + LEVEL_CHUNK + ";")
            .lload(3).op(Opcodes.LCONST_0).op(Opcodes.LCMP).jump(Opcodes.IFNE, server)
            .aload(0).getfield(ACCELERATOR, "level", "L" + LEVEL + ";")
            .iload(1).iload(2).invokevirtual(LEVEL, "getChunk", LEVEL_GET_CHUNK)
            .returnTop()
            .label(server)
            .aload(0).getfield(ACCELERATOR, "level", "L" + LEVEL + ";")
            .iload(1).iload(2).invokevirtual(LEVEL, "getChunk", LEVEL_GET_CHUNK)
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "getHeight", "()I")
            .aload(0).getfield(ACCELERATOR, "level", "L" + LEVEL + ";")
            .invokevirtual(LEVEL, "getHeight", "()I")
            .returnTop();
        PatchTestKit.method(node, ACC_PRIVATE | ACC_SYNTHETIC, "lambda$getChunk$0",
                "(IIJJ)L" + LEVEL_CHUNK + ";")
            .aload(0).iload(1).iload(2).lload(3)
            .invokevirtual(ACCELERATOR, "grabChunkFast", "(IIJ)L" + LEVEL_CHUNK + ";")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    /**
     * {@code SubLevelPhysicsSystem}: the public block-change entry point and the private physics
     * step, which {@code tick} calls after updating physics chunk tickets (probed as
     * {@code ticketUpdate}). The ticket update can load chunks, so it must run outside the
     * system's lock; the chunks it adds to the native scene are locked in the pipeline.
     */
    static ClassNode physicsSystem() {
        ClassNode node = PatchTestKit.newClass(PHYSICS_SYSTEM, OBSERVER);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "level", "L" + SERVER_LEVEL + ";");
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "arbitraryObjects",
            "Ljava/util/Collection;");
        PatchTestKit.method(node, ACC_PUBLIC, "<init>", "(L" + SERVER_LEVEL + ";)V")
            .superInit()
            .aload(0).aload(1).putfield(PHYSICS_SYSTEM, "level", "L" + SERVER_LEVEL + ";")
            .aload(0).typeInsn(Opcodes.NEW, OBJECT_SET).op(Opcodes.DUP)
            .invokespecial(OBJECT_SET, "<init>", "()V")
            .putfield(PHYSICS_SYSTEM, "arbitraryObjects", "Ljava/util/Collection;")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "tick", "(L" + CONTAINER + ";)V")
            .probe("ticketUpdate")
            .aload(0).aload(1).typeInsn(Opcodes.CHECKCAST, SERVER_CONTAINER)
            .invokevirtual(PHYSICS_SYSTEM, "tickPipelinePhysics", "(L" + SERVER_CONTAINER + ";)V")
            .ret();
        PatchTestKit.method(node, ACC_PRIVATE, "tickPipelinePhysics",
                "(L" + SERVER_CONTAINER + ";)V")
            .probe("tickPipelinePhysics")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "handleBlockChange", BLOCK_CHANGE)
            .probe("handleBlockChange", 3, 4, 5)
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "updateMassDataFromBlockChange",
                UPDATE_MASS.substring("updateMassDataFromBlockChange".length()))
            .probe("updateMass")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "wakeUpObjectsAt", "(III)V")
            .probe("wakeUpObjectsAt")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "addObject", "(L" + PHYSICS_OBJECT + ";)V")
            .probe("addObject")
            .ret();
        // Something to tell scenes apart by.
        PatchTestKit.method(node, ACC_PUBLIC, "getPipeline", "()L" + PIPELINE + ";")
            .aload(0)
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "removeObject", "(L" + PHYSICS_OBJECT + ";)V")
            .probe("removeObject")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getLevel", "()L" + SERVER_LEVEL + ";")
            .aload(0).getfield(PHYSICS_SYSTEM, "level", "L" + SERVER_LEVEL + ";")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    /**
     * {@code SableCommonEvents.handleBlockChange}: plot changes go to the plot's chunk holder
     * (also a {@code handleBlockChange}, which the patch must leave alone), everything else to
     * the level's physics system with section-local coordinates.
     */
    static ClassNode commonEvents() {
        ClassNode node = PatchTestKit.newClass(COMMON_EVENTS);
        PatchTestKit.defaultConstructor(node);
        LabelNode notPlot = new LabelNode();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "handleBlockChange",
                EVENTS_HANDLE.substring("handleBlockChange".length()))
            .aload(0)
            .invokestatic(CONTAINER, "getContainer",
                "(L" + SERVER_LEVEL + ";)L" + SERVER_CONTAINER + ";")
            .astore(7)
            .aload(7).op(Opcodes.ACONST_NULL)
            .invokevirtual(SERVER_CONTAINER, "getChunkHolder",
                "(L" + CHUNK_POS + ";)L" + PLOT_HOLDER + ";")
            .astore(8)
            .aload(8).jump(Opcodes.IFNULL, notPlot)
            .aload(8).iload(2).iconst(15).op(Opcodes.IAND).iload(3)
            .iload(4).iconst(15).op(Opcodes.IAND).aload(5).aload(6)
            .invokevirtual(PLOT_HOLDER, "handleBlockChange",
                "(IIIL" + BLOCK_STATE + ";L" + BLOCK_STATE + ";)V")
            .ret()
            .label(notPlot)
            .aload(7).invokevirtual(SERVER_CONTAINER, "physicsSystem", "()L" + PHYSICS_SYSTEM + ";")
            .op(Opcodes.ACONST_NULL).op(Opcodes.ACONST_NULL)
            .iload(2).iconst(15).op(Opcodes.IAND)
            .iload(3).iconst(15).op(Opcodes.IAND)
            .iload(4).iconst(15).op(Opcodes.IAND)
            .aload(5).aload(6)
            .invokevirtual(PHYSICS_SYSTEM, "handleBlockChange", BLOCK_CHANGE)
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "syncDataPacket",
            "(Ljava/lang/Object;)V").ret();
        return PatchTestKit.finish(node);
    }

    /**
     * {@code RapierPhysicsPipeline.handleBlockChange} reads the changed block's neighbour through
     * {@code ServerLevel.getBlockState}. {@code handleChunkSectionAddition} makes the same call
     * outside the patch's scope (a scoping check, not a copy of Sable's body). It and
     * {@code handleChunkSectionRemoval} add and remove chunks in the native scene.
     */
    static ClassNode rapierPipeline() {
        ClassNode node = PatchTestKit.newClass(RAPIER, PIPELINE);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "level", "L" + SERVER_LEVEL + ";");
        PatchTestKit.field(node, ACC_PUBLIC, "poseCache", "[D");
        PatchTestKit.method(node, ACC_PUBLIC, "<init>", "(L" + SERVER_LEVEL + ";)V")
            .superInit()
            .aload(0).aload(1).putfield(RAPIER, "level", "L" + SERVER_LEVEL + ";")
            .ret();
        // Sable passes the array to a native method, then copies it.
        PatchTestKit.method(node, ACC_PUBLIC, "getLinearVelocity", "(I)[D")
            .aload(0).getfield(RAPIER, "poseCache", "[D")
            .returnTop();
        for (String adder : List.of("addConstraint", "addRope", "addBox")) {
            PatchTestKit.method(node, ACC_PUBLIC, adder, "()V").probe(adder).ret();
        }
        for (String getter : List.of("getLinearVelocity", "getAngularVelocity")) {
            PatchTestKit.method(node, ACC_PUBLIC, getter, VELOCITY)
                .probe(getter)
                .aload(2)
                .returnTop();
        }
        PatchTestKit.method(node, ACC_PUBLIC, "handleChunkSectionAddition",
                "(L" + SECTION + ";IIIZ)V")
            .probe("handleChunkSectionAddition", 2, 3, 4)
            .aload(0).getfield(RAPIER, "level", "L" + SERVER_LEVEL + ";")
            .op(Opcodes.ACONST_NULL)
            .invokevirtual(SERVER_LEVEL, "getBlockState", GET_BLOCK_STATE)
            .op(Opcodes.POP)
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "handleChunkSectionRemoval", "(III)V")
            .probe("handleChunkSectionRemoval", 1, 2, 3)
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "add", "(L" + KINEMATIC + ";)V")
            .probe("addContraption")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "remove", "(L" + KINEMATIC + ";)V")
            .probe("removeContraption")
            .ret();
        for (String body : List.of(APPLY_IMPULSE, LINEAR_AND_ANGULAR_IMPULSE, ADD_VELOCITY,
                TELEPORT, WAKE_UP)) {
            String name = body.substring(0, body.indexOf('('));
            PatchTestKit.method(node, ACC_PUBLIC, name, body.substring(name.length()))
                .probe(name)
                .ret();
        }
        Code handle = PatchTestKit.method(node, ACC_PUBLIC, "handleBlockChange", BLOCK_CHANGE);
        handle.typeInsn(Opcodes.NEW, BLOCK_POS).op(Opcodes.DUP)
            .iload(3).iload(4).iload(5)
            .invokespecial(BLOCK_POS, "<init>", "(III)V")
            .astore(8)
            .aload(0).getfield(RAPIER, "level", "L" + SERVER_LEVEL + ";")
            .aload(8)
            .invokevirtual(SERVER_LEVEL, "getBlockState", GET_BLOCK_STATE)
            .astore(9)
            .probe("rapierHandleBlockChange")
            .ret();
        return PatchTestKit.finish(node);
    }

    /**
     * Some of {@code Rapier3D}. Its methods take the scene as {@code scene}: {@code I} before Sable
     * 2.0, {@code J} since.
     */
    static ClassNode rapierNatives(String scene) {
        ClassNode node = PatchTestKit.newClass(RAPIER_NATIVES);
        for (String method : List.of("step(" + scene + "D)V", "tick(" + scene + "D)V",
                "createSubLevel(" + scene + "I[D)V", "newVoxelCollider(DDDZ)I", "dispose()V")) {
            int desc = method.indexOf('(');
            node.methods.add(new org.objectweb.asm.tree.MethodNode(ACC_PUBLIC | ACC_STATIC
                | Opcodes.ACC_NATIVE, method.substring(0, desc), method.substring(desc), null,
                null));
        }
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "nextBodyID", "()I")
            .iconst(1).returnTop();
        return PatchTestKit.finish(node);
    }

    /** {@code VoxelNeighborhoodState}, an enum whose static tests read two global memo maps. */
    static ClassNode voxelNeighborhood() {
        ClassNode node = PatchTestKit.newClass(Opcodes.ACC_PUBLIC | ACC_FINAL | Opcodes.ACC_SUPER
            | Opcodes.ACC_ENUM, VOXEL, "java/lang/Enum");
        PatchTestKit.method(node, ACC_PRIVATE, "<init>", "(Ljava/lang/String;II)V")
            .aload(0).aload(1).iload(2)
            .invokespecial("java/lang/Enum", "<init>", "(Ljava/lang/String;I)V")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "isSolid", VOXEL_TEST)
            .probe("isSolid").iconst(1).returnTop();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "isFullBlock", VOXEL_TEST)
            .probe("isFullBlock").iconst(1).returnTop();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "isLiquid", "(L" + BLOCK_STATE + ";)Z")
            .probe("isLiquid").ret();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "getState",
            "(L" + ACCELERATOR + ";L" + BLOCK_POS + ";L" + LEVEL_CHUNK + ";)L" + VOXEL + ";").ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getDebugColor", "()I").ret();
        PatchTestKit.method(node, ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "$values",
            "()[L" + VOXEL + ";").ret();
        return PatchTestKit.finish(node);
    }

    /**
     * The voxel memo's function for {@code isSolid}: asks the state for its collision shape at
     * {@code BlockPos.ZERO} through the getter it is given, the level's accelerator in Sable.
     */
    static ClassNode solidMemo() {
        ClassNode node = memo(SOLID_MEMO);
        PatchTestKit.method(node, ACC_PUBLIC, "apply", MEMO_APPLY.substring("apply".length()))
            .aload(2).aload(1).getstatic(BLOCK_POS, "ZERO", "L" + BLOCK_POS + ";")
            .invokevirtual(BLOCK_STATE, "getCollisionShape",
                "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)L" + SHAPE + ";")
            .op(Opcodes.POP)
            .iconst(1).invokestatic("java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;")
            .returnTop();
        return PatchTestKit.finish(bridge(node));
    }

    /** As {@link #solidMemo}, for {@code isFullBlock}: {@code isCollisionShapeFullBlock}. */
    static ClassNode fullBlockMemo() {
        ClassNode node = memo(FULL_BLOCK_MEMO);
        PatchTestKit.method(node, ACC_PUBLIC, "apply", MEMO_APPLY.substring("apply".length()))
            .aload(2).aload(1).getstatic(BLOCK_POS, "ZERO", "L" + BLOCK_POS + ";")
            .invokevirtual(BLOCK_STATE, "isCollisionShapeFullBlock",
                "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)Z")
            .invokestatic("java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;")
            .returnTop();
        return PatchTestKit.finish(bridge(node));
    }

    /**
     * {@link #solidMemo} as Sable built it before 2.0.4: {@code apply} hands the shape query to
     * {@code computeIfAbsent} as a lambda, so the call is in the lambda body.
     */
    static ClassNode solidMemoBefore204() {
        ClassNode node = memo(SOLID_MEMO);
        PatchTestKit.method(node, ACC_PUBLIC, "apply", MEMO_APPLY.substring("apply".length()))
            .aload(2).aload(1).iconst(0)
            .invokestatic(SOLID_MEMO, "lambda$apply$0",
                "(L" + BLOCK_STATE + ";L" + BLOCK_GETTER + ";I)Z")
            .invokestatic("java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;")
            .returnTop();
        PatchTestKit.method(node, ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "lambda$apply$0",
                "(L" + BLOCK_STATE + ";L" + BLOCK_GETTER + ";I)Z")
            .aload(0).aload(1).getstatic(BLOCK_POS, "ZERO", "L" + BLOCK_POS + ";")
            .invokevirtual(BLOCK_STATE, "getCollisionShape",
                "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)L" + SHAPE + ";")
            .op(Opcodes.POP)
            .iconst(1).returnTop();
        return PatchTestKit.finish(bridge(node));
    }

    private static ClassNode memo(String name) {
        ClassNode node = PatchTestKit.newClass(name, "java/util/function/BiFunction");
        PatchTestKit.defaultConstructor(node);
        return node;
    }

    // The bridge javac adds for BiFunction.apply; synthetic, so the patches' queries skip it.
    private static ClassNode bridge(ClassNode node) {
        PatchTestKit.method(node, ACC_PUBLIC | ACC_SYNTHETIC | Opcodes.ACC_BRIDGE, "apply",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")
            .aload(0)
            .aload(1).typeInsn(Opcodes.CHECKCAST, BLOCK_GETTER)
            .aload(2).typeInsn(Opcodes.CHECKCAST, BLOCK_STATE)
            .invokevirtual(node.name, "apply", MEMO_APPLY.substring("apply".length()))
            .returnTop();
        return node;
    }

    /**
     * {@code PhysicsChunkTicketManager}: its constructor builds the {@code Map}-typed map of
     * physics chunk tickets and a {@code Long2ObjectMap} the patch must leave alone;
     * {@code physicsChunks()} is a stand-in accessor for tests.
     */
    static ClassNode ticketManager() {
        ClassNode node = PatchTestKit.newClass(TICKETS);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "physicsChunks", "Ljava/util/Map;");
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "forcedInhabitedChunks",
            "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;");
        PatchTestKit.method(node, ACC_PUBLIC, "<init>", "()V")
            .superInit()
            .aload(0).newObject(OPEN_MAP)
            .putfield(TICKETS, "physicsChunks", "Ljava/util/Map;")
            .aload(0).newObject(LONG_MAP)
            .putfield(TICKETS, "forcedInhabitedChunks",
                "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "physicsChunks", "()Ljava/util/Map;")
            .aload(0).getfield(TICKETS, "physicsChunks", "Ljava/util/Map;")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    /**
     * {@code SubLevelContainer}: the constructor builds its two {@code List}-typed lists, and
     * {@code queryIntersecting}'s lambda body filters the sub-level list with Sable's iterator.
     * {@code getContainer(ServerLevel)} hands out a fresh {@code ServerSubLevelContainer}.
     */
    static ClassNode container() {
        return container(REFERENCE_LIST, OPEN_MAP);
    }

    /**
     * {@link #container()} building its lists as {@code listType} and its index by id as
     * {@code mapType}: ObjectArrayList and HashMap before 2.0.
     */
    static ClassNode container(String listType, String mapType) {
        ClassNode node = PatchTestKit.newClass(CONTAINER);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "allSubLevels", "Ljava/util/List;");
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "subLevelsByUUID", "Ljava/util/Map;");
        PatchTestKit.field(node, ACC_PRIVATE | ACC_FINAL, "observers", "Ljava/util/List;");
        PatchTestKit.method(node, ACC_PUBLIC, "<init>", "()V")
            .superInit()
            .aload(0).newObject(listType)
            .putfield(CONTAINER, "allSubLevels", "Ljava/util/List;")
            .aload(0).newObject(mapType)
            .putfield(CONTAINER, "subLevelsByUUID", "Ljava/util/Map;")
            .aload(0).newObject(listType)
            .putfield(CONTAINER, "observers", "Ljava/util/List;")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getSubLevel", "(Ljava/util/UUID;)Ljava/lang/Object;")
            .aload(0).getfield(CONTAINER, "subLevelsByUUID", "Ljava/util/Map;")
            .aload(1)
            .invokeinterface("java/util/Map", "get", "(Ljava/lang/Object;)Ljava/lang/Object;")
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "getAllSubLevels", "()Ljava/util/List;")
            .aload(0).getfield(CONTAINER, "allSubLevels", "Ljava/util/List;")
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC, "getLevel", "()L" + LEVEL + ";").ret();
        PatchTestKit.method(node, ACC_PRIVATE | ACC_SYNTHETIC, "lambda$queryIntersecting$4",
                "(Ljava/util/function/Predicate;)Ljava/util/Iterator;")
            .typeInsn(Opcodes.NEW, FILTER_ITERATOR).op(Opcodes.DUP)
            .aload(1)
            .aload(0).getfield(CONTAINER, "allSubLevels", "Ljava/util/List;")
            .invokespecial(FILTER_ITERATOR, "<init>",
                "(Ljava/util/function/Predicate;Ljava/util/List;)V")
            .returnTop();
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "getContainer",
                "(L" + SERVER_LEVEL + ";)L" + SERVER_CONTAINER + ";")
            .newObject(SERVER_CONTAINER).returnTop();
        return PatchTestKit.finish(node);
    }

    /** {@code LevelPlot}: a change at the edge of a chunk adds the chunk beside it. */
    static ClassNode levelPlot() {
        ClassNode node = PatchTestKit.newClass(LEVEL_PLOT);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC, "newEmptyChunk", "(L" + CHUNK_POS + ";)V")
            .probe("newEmptyChunk")
            .ret();
        PatchTestKit.method(node, ACC_PUBLIC, "expandIfNecessary",
                EXPAND.substring("expandIfNecessary".length()))
            .aload(0).op(Opcodes.ACONST_NULL)
            .invokevirtual(LEVEL_PLOT, "newEmptyChunk", "(L" + CHUNK_POS + ";)V")
            .ret();
        return PatchTestKit.finish(node);
    }

    /** {@code ServerSubLevel.tick}, which splits the sub-level through its heat map. */
    static ClassNode serverSubLevel() {
        ClassNode node = PatchTestKit.newClass(SERVER_SUB_LEVEL);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC, "tick", "()V")
            .op(Opcodes.ACONST_NULL)
            .invokevirtual(HEAT_MAP, "tick", "()V")
            .ret();
        return PatchTestKit.finish(node);
    }

    /** {@code SubLevelSerializer.serialize}, which saves both velocities of the body. */
    static ClassNode serializer() {
        String velocity = "(Lorg/joml/Vector3d;)Lorg/joml/Vector3d;";
        ClassNode node = PatchTestKit.newClass(SERIALIZER);
        PatchTestKit.method(node, ACC_PRIVATE | ACC_STATIC, "serialize", "()V")
            .op(Opcodes.ACONST_NULL)
            .op(Opcodes.ACONST_NULL)
            .invokevirtual(BODY_HANDLE, "getLinearVelocity", velocity)
            .op(Opcodes.POP)
            .op(Opcodes.ACONST_NULL)
            .op(Opcodes.ACONST_NULL)
            .invokevirtual(BODY_HANDLE, "getAngularVelocity", velocity)
            .op(Opcodes.POP)
            .ret();
        return PatchTestKit.finish(node);
    }

    /** {@code SubLevelAssemblyHelper.moveBlocks}, which writes chunks directly. */
    static ClassNode assemblyHelper() {
        ClassNode node = PatchTestKit.newClass(ASSEMBLY);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "moveBlocks",
                MOVE_BLOCKS.substring("moveBlocks".length()))
            .ret();
        return PatchTestKit.finish(node);
    }

    /** {@code MassTracker.addBlockInertia}, static, with one scratch matrix for every caller. */
    static ClassNode massTracker() {
        ClassNode node = PatchTestKit.newClass(MASS_TRACKER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PRIVATE | ACC_STATIC, "addBlockInertia", "(D)V").ret();
        return PatchTestKit.finish(node);
    }

    /** {@code SubLevelEntityCollision}, down to the sub-level's pose and the box of blocks. */
    static ClassNode entityCollision() {
        ClassNode node = PatchTestKit.newClass(SablePatches.ENTITY_COLLISION.replace('.', '/'));
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC | ACC_STATIC, "collide",
                "(L" + SUB_LEVEL + ";L" + BLOCK_POS + ";)V")
            .aload(0).invokevirtual(SUB_LEVEL, "logicalPose", "()Ljava/lang/Object;")
            .op(Opcodes.POP)
            .aload(1).aload(1)
            .invokestatic(BLOCK_POS, "betweenClosed",
                "(L" + BLOCK_POS + ";L" + BLOCK_POS + ";)Ljava/lang/Iterable;")
            .op(Opcodes.POP).ret();
        return PatchTestKit.finish(node);
    }

    /** {@code FloatingBlockData}, which has one scratch matrix and vector for every caller. */
    static ClassNode floatingBlocks() {
        String name = SablePatches.FLOATING_BLOCKS.replace('.', '/');
        ClassNode node = PatchTestKit.newClass(name);
        PatchTestKit.field(node, ACC_PRIVATE | ACC_STATIC, "matrix", "Lorg/joml/Matrix3d;");
        PatchTestKit.field(node, ACC_PRIVATE | ACC_STATIC, "vector", "Lorg/joml/Vector3d;");
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PRIVATE, "addData", "()V")
            .getstatic(name, "vector", "Lorg/joml/Vector3d;").op(Opcodes.POP)
            .getstatic(name, "matrix", "Lorg/joml/Matrix3d;").op(Opcodes.POP)
            .ret();
        return PatchTestKit.finish(node);
    }

    /** {@code MassTracker}'s memo, which asks for the shape in the lambda that fills it. */
    static ClassNode centerOfMassMemo() {
        ClassNode node = memo(CENTER_OF_MASS_MEMO);
        String lambda = "(L" + BLOCK_STATE + ";L" + BLOCK_GETTER + ";I)Ljava/lang/Object;";
        PatchTestKit.method(node, ACC_PUBLIC, "apply",
                CENTER_OF_MASS_APPLY.substring("apply".length()))
            .aload(2).aload(1).iconst(0)
            .invokestatic(CENTER_OF_MASS_MEMO, "lambda$apply$0", lambda)
            .returnTop();
        PatchTestKit.method(node, ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, "lambda$apply$0",
                lambda)
            .aload(0).aload(1).getstatic(BLOCK_POS, "ZERO", "L" + BLOCK_POS + ";")
            .invokevirtual(BLOCK_STATE, "isCollisionShapeFullBlock",
                "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)Z")
            .op(Opcodes.POP)
            .aload(0).aload(1).getstatic(BLOCK_POS, "ZERO", "L" + BLOCK_POS + ";")
            .invokevirtual(BLOCK_STATE, "getCollisionShape",
                "(L" + BLOCK_GETTER + ";L" + BLOCK_POS + ";)L" + SHAPE + ";")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    // Sable's ListBackedFilterIterator, which reads its list by index; empty here.
    private static ClassNode filterIterator() {
        ClassNode node = PatchTestKit.newClass(FILTER_ITERATOR, "java/util/Iterator");
        PatchTestKit.method(node, ACC_PUBLIC, "<init>",
                "(Ljava/util/function/Predicate;Ljava/util/List;)V")
            .superInit().ret();
        PatchTestKit.method(node, ACC_PUBLIC, "hasNext", "()Z").ret();
        PatchTestKit.method(node, ACC_PUBLIC, "next", "()Ljava/lang/Object;").ret();
        return PatchTestKit.finish(node);
    }

    // No plot holders; physicsSystem() returns the static field `system`, set by tests.
    private static ClassNode serverContainer() {
        ClassNode node = PatchTestKit.newClass(ACC_PUBLIC | Opcodes.ACC_SUPER, SERVER_CONTAINER,
            CONTAINER);
        PatchTestKit.field(node, ACC_PUBLIC | ACC_STATIC, "system", "L" + PHYSICS_SYSTEM + ";");
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC, "tick", "()V").probe("containerTick").ret();
        PatchTestKit.method(node, ACC_PUBLIC, "getChunkHolder",
            "(L" + CHUNK_POS + ";)L" + PLOT_HOLDER + ";").ret();
        PatchTestKit.method(node, ACC_PUBLIC, "physicsSystem", "()L" + PHYSICS_SYSTEM + ";")
            .getstatic(SERVER_CONTAINER, "system", "L" + PHYSICS_SYSTEM + ";")
            .returnTop();
        return PatchTestKit.finish(node);
    }

    private static ClassNode plotHolder() {
        ClassNode node = PatchTestKit.newClass(PLOT_HOLDER);
        PatchTestKit.defaultConstructor(node);
        PatchTestKit.method(node, ACC_PUBLIC, "handleBlockChange",
                "(IIIL" + BLOCK_STATE + ";L" + BLOCK_STATE + ";)V")
            .probe("plotHandleBlockChange")
            .ret();
        return PatchTestKit.finish(node);
    }
}
