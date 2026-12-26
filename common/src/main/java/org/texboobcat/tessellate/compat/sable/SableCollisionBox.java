package org.texboobcat.tessellate.compat.sable;

import com.google.common.collect.MapMaker;
import net.minecraft.core.BlockPos;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.texboobcat.tessellate.compat.patch.MemberRef;
import org.texboobcat.tessellate.compat.patch.PatchContext;
import org.texboobcat.tessellate.compat.patch.PatchOp;
import org.texboobcat.tessellate.compat.patch.Sym;
import org.texboobcat.tessellate.region.Region;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Limits the box of blocks that {@code SubLevelEntityCollision.collide} checks to the blocks of the
 * sub-level. The box reaches from where the entity was on the sub-level to where it is now. After
 * the sub-level has jumped, that is up to 125 million blocks, checked up to 60 times per entity.
 */
final class SableCollisionBox {

    private static final String SUB_LEVEL = SablePatches.SUB_LEVEL.replace('.', '/');
    /** Boxes up to this many blocks, as of any usual movement, stay as they are. */
    static final long SMALL = 1024L;

    private SableCollisionBox() {
    }

    /**
     * Redirects {@code collide}'s one call to {@code blocks} to {@code hook}, which also takes the
     * sub-level: the local variable that {@code logicalPose} was last called on.
     */
    static PatchOp limit(Sym blocks, Sym hook) {
        return PatchOp.custom("limit the box to the sub-level's blocks", (node, context) -> {
            int calls = 0;
            for (MethodNode method : node.methods) {
                if (!method.name.equals("collide")) {
                    continue;
                }
                for (AbstractInsnNode insn : method.instructions) {
                    if (context.resolve(blocks).matches(insn)) {
                        calls++;
                        stage(method, insn, context.resolve(hook), context);
                    }
                }
            }
            if (calls != 1) {
                context.fail("expected 1 box of blocks in collide, found " + calls);
            }
        });
    }

    private static void stage(MethodNode method, AbstractInsnNode call, MemberRef hook,
                              PatchContext context) {
        VarInsnNode subLevel = subLevelBefore(call);
        if (subLevel == null) {
            context.fail("no sub-level found before the box of blocks");
            return;
        }
        if (!context.claim(call)) {
            context.fail("the box of blocks is already redirected");
            return;
        }
        context.stage(() -> {
            method.instructions.insertBefore(call, new VarInsnNode(Opcodes.ALOAD, subLevel.var));
            method.instructions.set(call, hook.toInsn());
            method.maxStack++;
        });
        context.note("the box of blocks ends where the sub-level's blocks do");
    }

    private static VarInsnNode subLevelBefore(AbstractInsnNode call) {
        for (AbstractInsnNode insn = call; insn != null; insn = insn.getPrevious()) {
            if (insn instanceof MethodInsnNode pose && pose.owner.equals(SUB_LEVEL)
                && pose.name.equals("logicalPose")) {
                return insn.getPrevious() instanceof VarInsnNode load
                    && load.getOpcode() == Opcodes.ALOAD ? load : null;
            }
        }
        return null;
    }

    static boolean isSmall(BlockPos min, BlockPos max) {
        return (max.getX() - min.getX() + 1L) * (max.getY() - min.getY() + 1L)
            * (max.getZ() - min.getZ() + 1L) <= SMALL;
    }

    // An entity that a sub-level has jumped away from still ticks in the region where it is, while
    // the sub-level's own region may change the bounds, which are not complete meanwhile. So other
    // regions use these. By identity.
    private static final Map<Object, Bounds> RECORDED = new MapMaker().weakKeys().makeMap();

    /** Main thread, while the sub-level's region is idle: keeps its bounds for other regions. */
    static void record(Object subLevel, Bounds bounds) {
        if (bounds.isEmpty()) {
            RECORDED.remove(subLevel);
        } else if (!bounds.equals(RECORDED.get(subLevel))) {
            RECORDED.put(subLevel, bounds);
        }
    }

    /** Bounds that {@code limit}, if any, may use, or null if there are none. */
    @Nullable
    static Bounds boundsFor(@Nullable Region limit, Object subLevel,
                            Function<Object, Bounds> current) {
        return limit == null || limit.isLinkedTo(subLevel) ? current.apply(subLevel)
            : RECORDED.get(subLevel);
    }

    /** Where a sub-level has blocks, ends included. Inside out if it has none. */
    record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

        boolean isEmpty() {
            return this.minX > this.maxX || this.minY > this.maxY || this.minZ > this.maxZ;
        }

        /** The blocks from {@code min} to {@code max} that are in the bounds, in the usual order. */
        Iterable<BlockPos> within(BlockPos min, BlockPos max) {
            Bounds both = new Bounds(Math.max(min.getX(), this.minX),
                Math.max(min.getY(), this.minY), Math.max(min.getZ(), this.minZ),
                Math.min(max.getX(), this.maxX), Math.min(max.getY(), this.maxY),
                Math.min(max.getZ(), this.maxZ));
            return both.isEmpty() ? List.of() : BlockPos.betweenClosed(both.minX, both.minY,
                both.minZ, both.maxX, both.maxY, both.maxZ);
        }
    }
}
