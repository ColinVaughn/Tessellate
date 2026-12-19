package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** {@link PatchRegistry#build}: the checks that stop a malformed module at startup. */
class PatchRegistryTest {

    private static final String RANGE = "[1.0,2.0]";

    record Module(String modId, String versions, List<ClassPatch> patches,
                  List<RuntimeHook> runtimeHooks) implements CompatModule {
        Module(String modId, ClassPatch... patches) {
            this(modId, RANGE, List.of(patches), List.of());
        }

        @Override
        public String anchorMixin() {
            return "org.texboobcat.tessellate.compat.mixin.TestAnchorMixin";
        }
    }

    private static ClassPatch patch(String id, String modId, String versions) {
        return ClassPatch.builder(id).mod(modId, versions).target("com.example.Target")
            .op(PatchOp.synchronize(MethodQuery.named("run"), Expect.exactly(1))).build();
    }

    private static ClassPatch patch(String id) {
        return patch(id, id.substring(0, id.indexOf('.')), RANGE);
    }

    private static RuntimeHook hook(String id) {
        return new RuntimeHook(id, "com.example.Api", "Api not found", () -> "installed");
    }

    private static String rejection(CompatModule... modules) {
        return assertThrows(IllegalStateException.class,
            () -> PatchRegistry.build(List.of(modules))).getMessage();
    }

    @Test
    void wellFormedModulesListTheirPatchesInOrder() {
        ClassPatch a = patch("alpha.cache.lock");
        ClassPatch b = patch("alpha.cache.reads");
        ClassPatch c = patch("beta.events.batch");

        assertEquals(List.of(a, b, c), PatchRegistry.build(List.of(
            new Module("alpha", RANGE, List.of(a, b), List.of(hook("alpha.api.resolver"))),
            new Module("beta", c))));
        assertEquals(List.of(), PatchRegistry.build(List.of()));
    }

    @Test
    void twoModulesForOneModAreRejected() {
        assertEquals("duplicate compat module alpha", rejection(
            new Module("alpha", patch("alpha.a.b")), new Module("alpha", patch("alpha.c.d"))));
    }

    @Test
    void aPatchForAnotherModIsRejected() {
        assertEquals("patch beta.a.b is for mod beta but listed in compat module alpha",
            rejection(new Module("alpha", patch("beta.a.b"))));
    }

    @Test
    void aPatchOutsideTheModulesRangeIsRejected() {
        assertEquals("patch alpha.a.b is written for [1.0,2.1] but compat module alpha was "
                + "audited for [1.0,2.0]",
            rejection(new Module("alpha", patch("alpha.a.b", "alpha", "[1.0,2.1]"))));
        assertEquals("patch alpha.a.b is written for * but compat module alpha was audited for "
                + "[1.0,2.0]",
            rejection(new Module("alpha", patch("alpha.a.b", "alpha", "*"))));
    }

    @Test
    void aDuplicatePatchIdIsRejected() {
        assertEquals("duplicate compat patch id alpha.a.b",
            rejection(new Module("alpha", patch("alpha.a.b"), patch("alpha.a.b"))));
    }

    @Test
    void anIdWithoutItsModPrefixIsRejected() {
        assertEquals("compat id alphabet.a.b must start with alpha.",
            rejection(new Module("alpha", patch("alphabet.a.b", "alpha", RANGE))));
    }

    @Test
    void aRuntimeHookMayNotReuseAPatchIdOrAnotherModsPrefix() {
        assertEquals("duplicate compat patch id alpha.a.b", rejection(new Module("alpha", RANGE,
            List.of(patch("alpha.a.b")), List.of(hook("alpha.a.b")))));
        assertEquals("compat id beta.api.resolver must start with alpha.", rejection(
            new Module("alpha", RANGE, List.of(), List.of(hook("beta.api.resolver")))));
    }

    @Test
    void aBadModuleRangeIsRejected() {
        String message = rejection(new Module("alpha", "[1.0", List.of(), List.of()));
        assertEquals("compat module alpha has a bad version range: unclosed version range "
            + "'[1.0'", message);
    }
}
