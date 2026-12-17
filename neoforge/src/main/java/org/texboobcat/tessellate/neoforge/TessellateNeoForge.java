package org.texboobcat.tessellate.neoforge;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import org.texboobcat.tessellate.Tessellate;

@Mod(Tessellate.MODID)
public final class TessellateNeoForge {

    public TessellateNeoForge(IEventBus modEventBus, ModContainer modContainer) {
        modEventBus.addListener(TessellateNeoForgeConfig::onLoad);
        // Ahead of Architectury's HIGH-priority forwarding, so common start-up hooks (the
        // compatibility-rules prefetch) see the reloaded values.
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (ServerAboutToStartEvent event) ->
            TessellateNeoForgeConfig.applyPendingReload());
        modContainer.registerConfig(ModConfig.Type.COMMON, TessellateNeoForgeConfig.SPEC);
        Tessellate.init();
        if (FMLEnvironment.dist == Dist.CLIENT) {
            TessellateNeoForgeClient.init();
        }
    }
}
