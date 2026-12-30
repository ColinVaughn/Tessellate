package org.texboobcat.tessellate.command;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.api.TessellateApi;
import org.texboobcat.tessellate.compat.patch.PatchLedger;
import org.texboobcat.tessellate.compat.patch.PatchRecord;
import org.texboobcat.tessellate.region.MainThreadTypes;
import org.texboobcat.tessellate.region.LevelScans;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.RegionTracker;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class CompatCommand {

    private CompatCommand() {
    }

    static LiteralArgumentBuilder<CommandSourceStack> compat() {
        return Commands.literal("compat").executes(ctx -> describe(ctx.getSource()));
    }

    static LiteralArgumentBuilder<CommandSourceStack> fallback() {
        return Commands.literal("fallback")
            .then(Commands.literal("reset").executes(ctx -> resetFallback(ctx.getSource())));
    }

    private static int describe(CommandSourceStack source) {
        List<String> lines = new ArrayList<>();
        lines.add("tessellate: parallel ticking " + state(TessellateApi.isParallelTickingActive(),
            RegionTracker.degradeReason()));
        lines.add("  natural spawning " + state(ParallelNaturalSpawner.parallelAllowed(),
            ParallelNaturalSpawner.degradeReason()));
        List<String> forced = Config.forceSerialMods == null ? List.of() : Config.forceSerialMods;
        lines.add("  compatibility.forceSerialMods: " + (forced.isEmpty() ? "none"
            : String.join(", ", forced)));
        lines.add("  entity ticks serialized: " + Config.serializeEntityTicks
            + ", dev mode: " + Config.devMode);
        List<MainThreadTypes.Entry> entries = new ArrayList<>(MainThreadTypes.describe());
        entries.sort(Comparator.comparing(MainThreadTypes.Entry::kind)
            .thenComparing(MainThreadTypes.Entry::id));
        lines.add("  main-thread types: " + (entries.isEmpty() ? "none" : entries.size()));
        for (MainThreadTypes.Entry entry : entries) {
            lines.add("    " + entry.kind() + " " + entry.id() + " <- "
                + entry.source().name().toLowerCase(java.util.Locale.ROOT)
                + (entry.detail().isEmpty() ? "" : " (" + entry.detail() + ")"));
        }
        List<PatchRecord> patches = PatchLedger.records();
        lines.add("  mod patches: " + (patches.isEmpty() ? "none" : patches.size()));
        for (PatchRecord patch : patches) {
            lines.add("    " + patch.id() + " [" + patch.modId() + " "
                + PatchLedger.modVersion(patch.modId()) + "]: " + patch.status().label()
                + (patch.detail().isEmpty() ? "" : " (" + patch.detail() + ")"));
        }
        source.sendSuccess(() -> Component.literal(String.join("\n", lines)), false);
        return entries.size();
    }

    private static String state(boolean active, String reason) {
        return active ? "active" : "off" + (reason == null ? "" : ": " + reason);
    }

    private static int resetFallback(CommandSourceStack source) {
        if (!Config.devMode) {
            source.sendFailure(Component.literal(
                "tessellate: fallback reset needs guard.devMode; restart the server instead"));
            return 0;
        }
        boolean regions = RegionTracker.resetDegradedSerial();
        boolean spawning = ParallelNaturalSpawner.resetDegradedSerial();
        boolean scans = LevelScans.resetFallback();
        boolean any = regions || spawning || scans;
        source.sendSuccess(() -> Component.literal("tessellate: "
            + (any ? "parallel ticking re-enabled (regions: " + regions
                + ", natural spawning: " + spawning + ", level scans: " + scans + ")"
                : "nothing to reset; no runtime fallback is active")), true);
        return any ? 1 : 0;
    }
}
