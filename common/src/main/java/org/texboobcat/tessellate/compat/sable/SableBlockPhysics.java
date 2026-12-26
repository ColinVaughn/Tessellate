package org.texboobcat.tessellate.compat.sable;

import com.google.common.collect.MapMaker;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;

import javax.annotation.Nullable;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What Sable tells its physics engine about a block state: all that its colliders and the voxel
 * states of a block and its neighbours are made from.
 */
public final class SableBlockPhysics {

    /** A static method of Sable that is called here. It takes a block state, or nothing. */
    public record Member(String owner, String name, boolean takesState, String returns) {
    }

    private static final String API = "dev.ryanhcode.sable.api.";
    private static final String PROPERTIES =
        "dev.ryanhcode.sable.physics.config.block_properties.PhysicsBlockPropertyHelper";
    private static final String CONTEXT = API + "physics.collider.SableCollisionContext";
    private static final Member GET_CONTEXT = new Member(CONTEXT, "get", false, CONTEXT);
    private static final Member IS_LIQUID =
        new Member(SablePatches.VOXEL_NEIGHBORHOOD, "isLiquid", true, "boolean");
    private static final Member FRICTION = new Member(PROPERTIES, "getFriction", true, "double");
    private static final Member VOLUME = new Member(PROPERTIES, "getVolume", true, "double");
    private static final Member RESTITUTION =
        new Member(PROPERTIES, "getRestitution", true, "double");
    private static final Member CALLBACK =
        new Member(API + "block.BlockWithSubLevelCollisionCallback", "sable$getCallback", true,
            API + "physics.callback.BlockSubLevelCollisionCallback");

    /** For the compat audit. */
    public static final List<Member> MEMBERS =
        List.of(GET_CONTEXT, IS_LIQUID, FRICTION, VOLUME, RESTITUTION, CALLBACK);
    /** Blocks of this interface have a shape of their own for physics. For the compat audit. */
    public static final String OWN_SHAPE = API + "block.BlockSubLevelCollisionShape";

    // "shape" is what a collider is made from, "plainShape" what tells solid and full blocks.
    private record Look(boolean liquid, List<AABB> shape, List<AABB> plainShape, double friction,
                        double volume, double restitution, @Nullable Object callback) {

        // Equal to no other state's.
        static Look unknown() {
            return new Look(false, List.of(), List.of(), 0, 0, 0, new Object());
        }
    }

    // What Sable shows a block that it asks for its shape: nothing but the block.
    private record OnlyBlock(BlockState state) implements BlockGetter {

        @Nullable
        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public BlockState getBlockState(BlockPos pos) {
            return pos.equals(BlockPos.ZERO) ? this.state : Blocks.AIR.defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinBuildHeight() {
            return -64;
        }
    }

    // Loaded with the first block change, when Sable is.
    private static final class Holder {
        // Null if this Sable lacks something, and then no two states look the same.
        @Nullable
        private static final SableBlockPhysics INSTANCE = create();
    }

    // By pipeline, as each has its own colliders in Sable. Data packs set the properties, so a state
    // is looked at when a change to it reaches Sable, which makes the collider then if it has none.
    private final Map<Object, Map<BlockState, Look>> looks =
        new MapMaker().weakKeys().makeMap();
    private final Class<?> ownShape;
    private final CollisionContext context;
    private final MethodHandle isLiquid;
    private final MethodHandle friction;
    private final MethodHandle volume;
    private final MethodHandle restitution;
    private final MethodHandle callback;

    private SableBlockPhysics() throws Throwable {
        this.ownShape = type(OWN_SHAPE);
        this.context = (CollisionContext) find(GET_CONTEXT).invoke();
        this.isLiquid = find(IS_LIQUID);
        this.friction = find(FRICTION);
        this.volume = find(VOLUME);
        this.restitution = find(RESTITUTION);
        this.callback = find(CALLBACK)
            .asType(MethodType.methodType(Object.class, BlockState.class));
    }

    private static Class<?> type(String name) throws ClassNotFoundException {
        return switch (name) {
            case "boolean" -> boolean.class;
            case "double" -> double.class;
            default -> Class.forName(name, false, SableBlockPhysics.class.getClassLoader());
        };
    }

    private static MethodHandle find(Member member) throws ReflectiveOperationException {
        Class<?> returned = type(member.returns());
        return MethodHandles.publicLookup().findStatic(type(member.owner()), member.name(),
            member.takesState() ? MethodType.methodType(returned, BlockState.class)
                : MethodType.methodType(returned));
    }

    @Nullable
    private static SableBlockPhysics create() {
        try {
            return new SableBlockPhysics();
        } catch (Throwable e) {
            LogUtils.getLogger().warn("tessellate: cannot read Sable's block properties, so every "
                + "block change reaches its physics engine", e);
            return null;
        }
    }

    /** Whether the engine already has what the change of a block would tell it. */
    static boolean looksTheSame(Object pipeline, BlockState before, BlockState after) {
        // If they are one state, nothing has changed, and the caller wants it looked at again.
        if (before == after || before.getBlock() != after.getBlock()
            || before.getBlock().hasDynamicShape()) {
            return false;
        }
        SableBlockPhysics physics = Holder.INSTANCE;
        if (physics == null || physics.ownShape.isInstance(before.getBlock())) {
            return false;
        }
        Map<BlockState, Look> looks = physics.looks.get(pipeline);
        if (looks == null) {
            looks = physics.looks.computeIfAbsent(pipeline, key -> new ConcurrentHashMap<>());
        }
        Look look = looks.get(after);
        if (look == null) {
            looks.put(after, physics.lookAt(after));
            return false;
        }
        return look.equals(looks.get(before));
    }

    private Look lookAt(BlockState state) {
        BlockGetter world = new OnlyBlock(state);
        try {
            return new Look((boolean) this.isLiquid.invokeExact(state),
                state.getCollisionShape(world, BlockPos.ZERO, this.context)
                    .toAabbs(),
                state.getCollisionShape(world, BlockPos.ZERO).toAabbs(),
                (double) this.friction.invokeExact(state), (double) this.volume.invokeExact(state),
                (double) this.restitution.invokeExact(state),
                (Object) this.callback.invokeExact(state));
        } catch (Throwable e) {
            // Such as a mod's block that needs more than an empty world. Sable then works it out.
            return Look.unknown();
        }
    }
}
