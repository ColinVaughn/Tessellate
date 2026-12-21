package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Applies every {@link ClassPatch} to the published class files of each release in
 * {@code compat-audit.txt} and verifies the result. Fabric releases use the symbol tables from
 * Tessellate's Fabric jar, so intermediary names are checked too.
 *
 * Run with {@code ./gradlew compatAudit}; the regular test task skips it.
 */
@Tag("compat-audit")
class CompatAuditTest {

    // Keys of one [[mods]] table, in any order, quoted either way, with or without a comment.
    private static final Pattern TOML_MOD_ID = Pattern.compile(
        "(?m)^\\s*modId\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern TOML_VERSION = Pattern.compile(
        "(?m)^\\s*version\\s*=\\s*[\"']([^\"']+)[\"']");

    private final BiFunction<String, String, Boolean> hierarchy = RedirectCalls.hierarchy;

    @AfterEach
    void restoreSymbols() {
        SymbolTable.useSource(null);
        RedirectCalls.hierarchy = this.hierarchy;
    }

    @Test
    void everyPatchAppliesToEveryAuditedRelease() throws IOException {
        String manifest = System.getProperty("tessellate.compatAudit.manifest");
        assumeTrue(manifest != null && !manifest.isBlank(), "run ./gradlew compatAudit");
        Map<String, byte[]> fabricTessellate = readJar(
            Path.of(System.getProperty("tessellate.compatAudit.fabricJar")));
        // Class files outside the mod's jar: the JDK's, and Minecraft's with Mojang names, which
        // Fabric releases see through the intermediary names they were built with.
        Function<String, ClassHierarchy.Header> mojang =
            ClassHierarchy.resources(CompatAuditTest.class.getClassLoader());
        Function<String, ClassHierarchy.Header> intermediary = TinyMapping.read(
            Path.of(System.getProperty("tessellate.compatAudit.mappings"))).runtimeNames(mojang);

        List<String> failures = new ArrayList<>();
        List<String> rows = new ArrayList<>();
        List<String> unknown = new ArrayList<>();
        int checked = 0;
        for (String line : Files.readAllLines(Path.of(manifest))) {
            if (line.isBlank()) {
                continue;
            }
            String[] fields = line.split("\t", -1);
            String loader = fields[0];
            String release = fields[1] + " " + fields[2] + " " + loader;
            List<String> expectFail = fields.length > 4
                ? PatchSwitches.parseList(fields[4]) : List.of();
            Map<String, byte[]> classes = new HashMap<>();
            Map<String, String> mods = new HashMap<>();
            readModJar(Files.readAllBytes(Path.of(fields[3])), classes, mods);
            boolean fabric = "fabric".equals(loader);
            SymbolTable.useSource(fabric ? name -> require(fabricTessellate, name + ".class") : null);
            // In game, redirects check widened receivers against Mixin's hierarchy; here, the
            // release's own classes and the ones it runs with.
            ClassHierarchy hierarchy = new ClassHierarchy(
                ClassHierarchy.classes(classes, fabric ? intermediary : mojang));
            RedirectCalls.hierarchy = hierarchy::isSubtype;

            Map<ClassPatch, String> outcomes = audit(PatchRegistry.all(), mods, classes, hierarchy);
            if (!hierarchy.unknown().isEmpty()) {
                unknown.add(release + ": " + hierarchy.unknown().size() + " "
                    + String.join(", ", hierarchy.unknown()));
            }
            if (outcomes.isEmpty()) {
                // Otherwise unreadable metadata would silently skip the release.
                failures.add(release + ": no patched mod found in the jar's metadata " + mods);
            }
            String audited = auditedMod(fields[1], outcomes.keySet());
            for (Map.Entry<ClassPatch, String> entry : outcomes.entrySet()) {
                ClassPatch patch = entry.getKey();
                String version = mods.get(patch.modId());
                if (patch.modId().equals(audited) && !version.equals(fields[2])) {
                    failures.add(release + ": the jar says " + patch.modId() + " " + version
                        + "; fix the version in compat-audit.txt or the release id");
                }
                checked++;
                String outcome = entry.getValue();
                boolean applied = "applied".equals(outcome);
                boolean expected = expectFail.contains(patch.id());
                boolean inRange = patch.versions().contains(version);
                rows.add(String.format("%-28s %-48s %s%s%s", release, patch.id(), outcome,
                    expected ? "  (expected)" : "",
                    inRange ? "" : "  (outside " + patch.versions() + ")"));
                if (expected && applied) {
                    failures.add(release + ": " + patch.id()
                        + ": applies now; remove it from expect-fail in compat-audit.txt");
                } else if (inRange && !applied && !expected) {
                    failures.add(release + ": " + patch.id() + ": " + outcome);
                }
            }
        }
        System.out.println("compat audit:\n  " + String.join("\n  ", rows));
        // Dependencies the audit has no class files for, such as the loader's own API. Type checks
        // involving them are assumed to pass; a patch that needs them to fit fails instead.
        System.out.println("types outside the jar and the class path, assumed to fit:\n  "
            + (unknown.isEmpty() ? "none" : String.join("\n  ", unknown)));
        assertTrue(checked > 0, "no audited release contained a patched mod");
        assertTrue(failures.isEmpty(), "compat patches that no longer fit:\n  "
            + String.join("\n  ", failures));
    }

    // The mod a release line is about: the jar's one patched mod, whatever its Modrinth project is
    // called (a project slug need not be the mod id); with several, the one named like the project.
    static String auditedMod(String project, java.util.Collection<ClassPatch> patches) {
        List<String> ids = patches.stream().map(ClassPatch::modId).distinct().toList();
        return ids.size() == 1 ? ids.get(0) : project;
    }

    // As in the game, all patches for one class are applied to the same node, then verified once.
    private static Map<ClassPatch, String> audit(List<ClassPatch> patches,
                                                 Map<String, String> mods,
                                                 Map<String, byte[]> classes,
                                                 ClassHierarchy hierarchy) {
        Map<String, List<ClassPatch>> byTarget = new LinkedHashMap<>();
        for (ClassPatch patch : patches) {
            if (mods.containsKey(patch.modId())) {
                byTarget.computeIfAbsent(patch.target(), target -> new ArrayList<>()).add(patch);
            }
        }
        Map<ClassPatch, String> outcomes = new LinkedHashMap<>();
        byTarget.forEach((target, targetPatches) -> {
            byte[] bytes = classes.get(target.replace('.', '/'));
            if (bytes == null) {
                targetPatches.forEach(patch -> outcomes.put(patch, "target class missing"));
                return;
            }
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            List<ClassPatch> applied = new ArrayList<>();
            for (ClassPatch patch : targetPatches) {
                PatchRecord record = patch.apply(node);
                if (record.status() == PatchRecord.Status.APPLIED) {
                    applied.add(patch);
                    outcomes.put(patch, "applied");
                } else {
                    outcomes.put(patch, "failed: " + record.detail());
                }
            }
            String invalid = verify(node, hierarchy);
            if (invalid != null) {
                applied.forEach(patch -> outcomes.put(patch, invalid));
            }
        });
        return outcomes;
    }

    // Null when the patched class type-checks as the JVM will check it, and serializes.
    private static String verify(ClassNode node, ClassHierarchy hierarchy) {
        for (MethodNode method : node.methods) {
            try {
                new Analyzer<>(new HierarchyVerifier(hierarchy, node)).analyze(node.name, method);
            } catch (AnalyzerException e) {
                return "invalid bytecode in " + method.name + method.desc + ": " + e.getMessage();
            }
        }
        try {
            // As patched, frames included, and as Mixin writes it after the plugin returns:
            // with frames and maxima computed, merging types through the class hierarchy.
            node.accept(new ClassWriter(0));
            node.accept(hierarchy.classWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES));
        } catch (RuntimeException e) {
            return "cannot be written: " + e;
        }
        return null;
    }

    private static byte[] require(Map<String, byte[]> jar, String entry) {
        byte[] bytes = jar.get(entry);
        assertFalse(bytes == null, "Fabric jar has no " + entry);
        return bytes;
    }

    private static Map<String, byte[]> readJar(Path path) throws IOException {
        Map<String, byte[]> entries = new HashMap<>();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
                try (InputStream in = zip.getInputStream(entry)) {
                    entries.put(entry.getName(), in.readAllBytes());
                }
            }
        }
        return entries;
    }

    // Splits on tables so a following [[dependencies]] versionRange is not read as the mod's.
    static void readModsToml(String toml, Map<String, String> mods) {
        String[] tables = toml.split("(?m)^\\s*\\[\\[");
        for (String table : tables) {
            if (!table.startsWith("mods]]")) {
                continue;
            }
            Matcher id = TOML_MOD_ID.matcher(table);
            Matcher version = TOML_VERSION.matcher(table);
            if (id.find() && version.find()) {
                mods.putIfAbsent(id.group(1), version.group(1));
            }
        }
    }

    // Recurses into jar-in-jar libraries: since Sable 2.0.0 the physics pipeline lives in the
    // nested sable_rapier jar.
    private static void readModJar(byte[] jar, Map<String, byte[]> classes,
                                   Map<String, String> mods) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                byte[] bytes = zip.readAllBytes();
                if (name.endsWith(".class")) {
                    classes.putIfAbsent(name.substring(0, name.length() - 6), bytes);
                } else if (name.endsWith(".jar") && (name.startsWith("META-INF/jars/")
                    || name.startsWith("META-INF/jarjar/"))) {
                    readModJar(bytes, classes, mods);
                } else if ("fabric.mod.json".equals(name)) {
                    JsonObject json = JsonParser.parseString(
                        new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                    mods.putIfAbsent(json.get("id").getAsString(),
                        json.get("version").getAsString());
                } else if ("META-INF/neoforge.mods.toml".equals(name)) {
                    readModsToml(new String(bytes, StandardCharsets.UTF_8), mods);
                }
            }
        }
    }
}
