package org.texboobcat.tessellate.compat.create;

import org.texboobcat.tessellate.compat.patch.ClassPatch;
import org.texboobcat.tessellate.compat.patch.CompatModule;

import java.util.List;

/** Read while Mixin runs, so it must not load {@link CreateHooks} or any class of Create's. */
public final class CreateModule implements CompatModule {

    @Override
    public String modId() {
        return CreatePatches.MOD_ID;
    }

    @Override
    public String name() {
        return "Create";
    }

    @Override
    public String versions() {
        return CreatePatches.VERSIONS;
    }

    @Override
    public List<ClassPatch> patches() {
        return CreatePatches.all();
    }

    @Override
    public String anchorMixin() {
        return "org.texboobcat.tessellate.compat.mixin.CreateAnchorMixin";
    }
}
