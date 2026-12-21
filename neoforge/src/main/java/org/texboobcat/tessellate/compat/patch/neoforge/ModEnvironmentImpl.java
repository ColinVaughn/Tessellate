package org.texboobcat.tessellate.compat.patch.neoforge;

import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.fml.loading.moddiscovery.ModInfo;

import java.util.Optional;

public final class ModEnvironmentImpl {

    private ModEnvironmentImpl() {
    }

    // LoadingModList is complete before mixin configs load; ModList is not.
    public static Optional<String> modVersion(String modId) {
        LoadingModList mods = LoadingModList.get();
        if (mods == null) {
            return Optional.empty();
        }
        for (ModInfo mod : mods.getMods()) {
            if (mod.getModId().equals(modId)) {
                return Optional.of(mod.getVersion().toString());
            }
        }
        return Optional.empty();
    }
}
