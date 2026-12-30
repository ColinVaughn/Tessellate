package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link CompatAuditTest}'s reading of jar metadata and version check, in the regular tests. */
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
        assertEquals(Set.of("create"),
            CompatAuditTest.auditedMods("create-fabric", List.of("create")));
        assertEquals(Set.of("sable"), CompatAuditTest.auditedMods("sable",
            PatchRegistry.all().stream().map(ClassPatch::modId).toList()));
        // Two patched mods in one jar: the project names the one the line is about.
        assertEquals(Set.of("create"), CompatAuditTest.auditedMods("create",
            List.of("create", "flywheel")));
        // A bundle such as Create Aeronautics: its mods share the bundle's version.
        assertEquals(Set.of("simulated", "aeronautics"), CompatAuditTest.auditedMods(
            "create-aeronautics", List.of("simulated", "aeronautics", "simulated")));
    }

    @Test
    void aJarVersionPlaceholderIsReadFromTheManifest() throws IOException {
        // As Jade's NeoForge jar: version="${file.jarVersion}", resolved by the loader from the
        // manifest. A nested jar's mods come after the outer jar's, with its own manifest.
        byte[] nested = jar(Map.of(
            "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\nImplementation-Version: 2.0.0\n",
            "META-INF/neoforge.mods.toml",
            "[[mods]]\nmodId=\"inner\"\nversion=\"${file.jarVersion}\"\n"));
        Map<String, byte[]> entries = new HashMap<>();
        entries.put("META-INF/MANIFEST.MF",
            "Manifest-Version: 1.0\nImplementation-Version: 15.11.0+neoforge\n"
                .getBytes(StandardCharsets.UTF_8));
        entries.put("META-INF/neoforge.mods.toml",
            "[[mods]]\nmodId=\"jade\"\nversion=\"${file.jarVersion}\"\n"
                .getBytes(StandardCharsets.UTF_8));
        entries.put("META-INF/jarjar/inner.jar", nested);
        entries.put("jade.mixins.json", """
            {"package": "snownee.jade.mixin", "priority": 500, "mixins": ["A", "sub.B"],
             "client": ["C"]}""".getBytes(StandardCharsets.UTF_8));
        entries.put("assets/jade/lang/en_us.json", "{\"package\": \"x\", \"mixins\": [\"D\"]}"
            .getBytes(StandardCharsets.UTF_8));
        Map<String, String> mods = new HashMap<>();
        Map<String, Integer> priorities = new HashMap<>();

        CompatAuditTest.readModJar(zip(entries), new HashMap<>(), mods, priorities);

        assertEquals(Map.of("jade", "15.11.0+neoforge", "inner", "2.0.0"), mods);
        assertEquals(Map.of("snownee/jade/mixin/A", 500, "snownee/jade/mixin/sub/B", 500,
            "snownee/jade/mixin/C", 500), priorities);
    }

    private static byte[] jar(Map<String, String> entries) throws IOException {
        Map<String, byte[]> bytes = new HashMap<>();
        entries.forEach((name, text) -> bytes.put(name, text.getBytes(StandardCharsets.UTF_8)));
        return zip(bytes);
    }

    private static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
