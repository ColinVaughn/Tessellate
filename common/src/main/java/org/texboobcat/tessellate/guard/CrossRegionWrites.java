package org.texboobcat.tessellate.guard;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.texboobcat.tessellate.region.LevelRegionIndex;
import org.texboobcat.tessellate.region.Region;
import org.texboobcat.tessellate.region.RegionTracker;

// Developer-mode check for the race Tessellate cannot repair: a region worker writing a block in a
// chunk another region owns while that region may be ticking it. Chunks no region owns are left
// alone; mobs and explosions at the edge of the ticking area write there in vanilla too.
public final class CrossRegionWrites {

    private CrossRegionWrites() {
    }

    public static void check(ServerLevel level, BlockPos pos) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        LevelRegionIndex index = RegionTracker.index(level);
        if (binding == null || index == null) {
            return;
        }
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        Region owner = index.regionizer().regionForChunk(chunkX, chunkZ);
        boolean sameRegion = owner != null && binding.levelKey().equals(index.levelKey())
            && owner.id() == binding.region().id();
        if (owner == null || sameRegion) {
            return;
        }
        String site = callSite();
        RegionTracker.violations().record(binding.region().id(), index.levelKey(), chunkX, chunkZ,
            Ownership.Mode.WRITE, site);
        throw new RegionViolationException("region#" + binding.region().id() + " ("
            + binding.levelKey() + ") wrote a block at " + pos.toShortString() + " in "
            + index.levelKey() + ", which region#" + owner.id() + " owns, at " + site
            + ". Move the write to the owner with TessellateApi.executeOnRegion. (guard.devMode)");
    }

    // The first frame of the code that asked for the write, past Tessellate, Minecraft and the JDK.
    private static String callSite() {
        return StackWalker.getInstance().walk(frames -> frames
            .filter(frame -> !frame.getClassName().startsWith("org.texboobcat.tessellate."))
            .filter(frame -> !frame.getClassName().startsWith("net.minecraft.")
                && !frame.getClassName().startsWith("java."))
            .findFirst()
            .map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":"
                + frame.getLineNumber())
            .orElse("Minecraft (no mod frame on the stack)"));
    }
}
