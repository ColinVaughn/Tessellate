package org.texboobcat.tessellate.compat.patch.fabric;

import net.fabricmc.loader.api.FabricLoader;

import java.util.Optional;

public final class ModEnvironmentImpl {

    private ModEnvironmentImpl() {
    }

    public static Optional<String> modVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
            .map(container -> container.getMetadata().getVersion().getFriendlyString());
    }
}
