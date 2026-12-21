package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link CompatAuditTest}'s mods.toml parsing and version check, in the regular test task. */
class ModsTomlTest {

    @Test
    void readsTheNeoForgeTemplateLayout() {
        // As in the NeoForge MDK: displayName between the keys, comments, single quotes.
        String toml = """
            modLoader="javafml" #mandatory
            loaderVersion="[4,)"
            [[mods]] #mandatory
            modId='sable' #mandatory
            displayName="Sable"
            version="2.0.6" #mandatory
            [[dependencies.sable]]
                modId="neoforge"
                versionRange="[21.1.0,)"
            [[mods]]
            version = "1.0.0"
            modId = "sable_rapier"
            """;
        Map<String, String> mods = new HashMap<>();

        CompatAuditTest.readModsToml(toml, mods);

        assertEquals(Map.of("sable", "2.0.6", "sable_rapier", "1.0.0"), mods);
    }

    @Test
    void theReleasesVersionIsCheckedForItsModWhateverTheProjectIsCalled() {
        // A Modrinth project slug need not be the mod id, as with create-fabric and create.
        ClassPatch create = patch("create");
        assertEquals("create", CompatAuditTest.auditedMod("create-fabric", List.of(create)));
        assertEquals("sable", CompatAuditTest.auditedMod("sable",
            PatchRegistry.all()));
        // Two patched mods in one jar: the project names the one the line is about.
        assertEquals("create", CompatAuditTest.auditedMod("create",
            List.of(create, patch("flywheel"))));
    }

    private static ClassPatch patch(String mod) {
        return ClassPatch.builder(mod + ".test.audit")
            .mod(mod, "[1.0,2.0]")
            .target(mod + ".Target")
            .describe("test")
            .op(PatchOp.synchronize(MethodQuery.named("x"), Expect.exactly(1)))
            .build();
    }
}
