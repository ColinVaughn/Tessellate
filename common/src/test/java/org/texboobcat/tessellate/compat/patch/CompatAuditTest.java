package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.texboobcat.tessellate.compat.sable.SableBlockPhysics;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Applies every {@link ClassPatch} to the published class files of each release in
 * {@code compat-audit.txt} and verifies the result, and checks every compat mixin against them
 * with {@link MixinAudit}. Fabric releases use the symbol tables and mixins from Tessellate's
 * Fabric jar, so intermediary names are checked too.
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
    // NeoForge reads this placeholder from the jar manifest's Implementation-Version.
    private static final String JAR_VERSION = "${file.jarVersion}";
    private static final String KINETIC_NETWORK =
        "com/simibubi/create/content/kinetics/KineticNetwork";
    private static final String ROW = "%-44s %-48s %s%s%s";

    /** A compat mixin as compiled, and as Tessellate's Fabric jar ships it. */
    private record AuditedMixin(String id, CompatPatchPlugin.Marker marker, ClassNode named,
                                ClassNode fabric) {
    }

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
        List<AuditedMixin> mixins = compatMixins(fabricTessellate);
        ClassLoader classPath = CompatAuditTest.class.getClassLoader();
        // A mixin on a Minecraft class is checked against Minecraft's own class files, by Mojang
        // name; only Minecraft's, so a mod class on the class path never stands in for a release's.
        Function<String, byte[]> minecraft = name -> name.startsWith("net/minecraft/")
            ? resource(classPath, name + ".class") : null;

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
            Map<String, Integer> mixinPriorities = new HashMap<>();
            readModJar(Files.readAllBytes(Path.of(fields[3])), classes, mods, mixinPriorities);
            boolean fabric = "fabric".equals(loader);
            SymbolTable.useSource(fabric ? name -> require(fabricTessellate, name + ".class") : null);
            // In game, redirects check widened receivers against Mixin's hierarchy; here, the
            // release's own classes and the ones it runs with.
            ClassHierarchy hierarchy = new ClassHierarchy(
                ClassHierarchy.classes(classes, fabric ? intermediary : mojang));
            RedirectCalls.hierarchy = hierarchy::isSubtype;

            Map<ClassPatch, String> outcomes = audit(PatchRegistry.all(), mods, classes, hierarchy);
            byte[] network = classes.get(KINETIC_NETWORK);
            if (network != null) {
                Map<String, byte[]> withAeronautics = new HashMap<>(classes);
                withAeronautics.put(KINETIC_NETWORK, redirectLookups(network));
                audit(PatchRegistry.all().stream().filter(patch ->
                    patch.target().replace('.', '/').equals(KINETIC_NETWORK)).toList(), mods,
                    withAeronautics, hierarchy).forEach((patch, outcome) -> {
                        if (patch.versions().contains(mods.get(patch.modId()))
                            && !"applied".equals(outcome)) {
                            failures.add(release + " with Create Aeronautics: " + patch.id() + ": "
                                + outcome);
                        }
                    });
            }
            MixinAudit.Release jar = new MixinAudit.Release(classes, mixinPriorities);
            Map<AuditedMixin, List<String>> mixinOutcomes = new LinkedHashMap<>();
            for (AuditedMixin mixin : mixins) {
                if (mods.containsKey(mixin.marker().modId())) {
                    mixinOutcomes.put(mixin, MixinAudit.problems(mixin.named(),
                        fabric ? mixin.fabric() : mixin.named(), jar, minecraft,
                        (sub, sup) -> Boolean.TRUE.equals(hierarchy.isSubtype(sub, sup))));
                }
            }
            if (!hierarchy.unknown().isEmpty()) {
                unknown.add(release + ": " + hierarchy.unknown().size() + " "
                    + String.join(", ", hierarchy.unknown()));
            }
            Set<String> patched = new LinkedHashSet<>();
            outcomes.keySet().forEach(patch -> patched.add(patch.modId()));
            mixinOutcomes.keySet().forEach(mixin -> patched.add(mixin.marker().modId()));
            if (patched.isEmpty()) {
                // Otherwise unreadable metadata would silently skip the release.
                failures.add(release + ": no patched mod found in the jar's metadata " + mods);
                continue;
            }
            Set<String> auditedMods = auditedMods(fields[1], patched);
            for (String audited : auditedMods) {
                if (!fields[2].equals(mods.get(audited))) {
                    failures.add(release + ": the jar says " + audited + " " + mods.get(audited)
                        + "; fix the version in compat-audit.txt or the release id");
                }
            }
            for (Map.Entry<ClassPatch, String> entry : outcomes.entrySet()) {
                ClassPatch patch = entry.getKey();
                String version = mods.get(patch.modId());
                checked++;
                String outcome = entry.getValue();
                boolean applied = "applied".equals(outcome);
                boolean expected = expectFail.contains(patch.id());
                boolean inRange = patch.versions().contains(version);
                rows.add(String.format(ROW, release, patch.id(), outcome,
                    expected ? "  (expected)" : "",
                    inRange ? "" : "  (outside " + patch.versions() + ")"));
                if (expected && applied) {
                    failures.add(release + ": " + patch.id()
                        + ": applies now; remove it from expect-fail in compat-audit.txt");
                } else if (inRange && !applied && !expected) {
                    failures.add(release + ": " + patch.id() + ": " + outcome);
                }
            }
            if (auditedMods.contains("sable")) {
                missingSableMembers(classes).forEach(
                    missing -> failures.add(release + ": SableBlockPhysics: " + missing));
            }
            for (Map.Entry<AuditedMixin, List<String>> entry : mixinOutcomes.entrySet()) {
                AuditedMixin mixin = entry.getKey();
                List<String> problems = entry.getValue();
                checked++;
                boolean fits = problems.isEmpty();
                boolean expected = expectFail.contains(mixin.id());
                boolean inRange = mixin.marker().covers(mods.get(mixin.marker().modId()));
                rows.add(String.format(ROW, release, mixin.id(),
                    fits ? "fits" : String.join("; ", problems), expected ? "  (expected)" : "",
                    inRange ? "" : "  (outside " + mixin.marker().describe() + ")"));
                if (expected && fits) {
                    failures.add(release + ": " + mixin.id()
                        + ": fits now; remove it from expect-fail in compat-audit.txt");
                } else if (inRange && !fits && !expected) {
                    problems.forEach(problem -> failures.add(release + ": " + mixin.id() + ": "
                        + problem));
                }
            }
        }
        System.out.println("compat audit:\n  " + String.join("\n  ", rows));
        // Dependencies the audit has no class files for, such as the loader's own API. Type checks
        // involving them are assumed to pass; a patch that needs them to fit fails instead.
        System.out.println("types outside the jar and the class path, assumed to fit:\n  "
            + (unknown.isEmpty() ? "none" : String.join("\n  ", unknown)));
        assertTrue(checked > 0, "no audited release contained a patched mod");
        assertTrue(failures.isEmpty(), "compat patches and mixins that no longer fit:\n  "
            + String.join("\n  ", failures));
    }

    // Mimics the class after Create Aeronautics' redirects: calls to a merged handler that takes
    // the receiver as an argument.
    private static byte[] redirectLookups(byte[] network) {
        ClassNode node = readClass(network);
        List<MethodNode> handlers = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (!method.name.equals("calculateCapacity") && !method.name.equals("calculateStress")) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode call) || call.getNext() == null
                    || call.getNext().getOpcode() != Opcodes.ALOAD
                    || call.getNext().getNext().getOpcode() != Opcodes.IF_ACMPEQ) {
                    continue;
                }
                String desc = "(L" + call.owner + ";" + call.desc.substring(1);
                String name = "redirect$zza000$simulated$" + method.name;
                MethodNode handler = new MethodNode(Opcodes.ACC_PUBLIC, name, desc, null, null);
                handler.visitVarInsn(Opcodes.ALOAD, 1);
                handler.visitVarInsn(Opcodes.ALOAD, 2);
                handler.visitMethodInsn(call.getOpcode(), call.owner, call.name, call.desc, call.itf);
                handler.visitInsn(Opcodes.ARETURN);
                handler.visitMaxs(2, 3);
                handlers.add(handler);
                int pos = method.maxLocals++;
                int level = method.maxLocals++;
                InsnList before = new InsnList();
                before.add(new VarInsnNode(Opcodes.ASTORE, pos));
                before.add(new VarInsnNode(Opcodes.ASTORE, level));
                before.add(new VarInsnNode(Opcodes.ALOAD, 0));
                before.add(new VarInsnNode(Opcodes.ALOAD, level));
                before.add(new VarInsnNode(Opcodes.ALOAD, pos));
                method.maxStack++;
                method.instructions.insertBefore(call, before);
                method.instructions.set(call, new MethodInsnNode(Opcodes.INVOKEVIRTUAL, node.name,
                    name, desc, false));
            }
        }
        assertEquals(2, handlers.size(), "lookups in " + node.name);
        node.methods.addAll(handlers);
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }

    // What Tessellate looks up by name at runtime and does without if it is missing.
    private static List<String> missingSableMembers(Map<String, byte[]> classes) {
        List<String> missing = new ArrayList<>();
        if (!classes.containsKey(SableBlockPhysics.OWN_SHAPE.replace('.', '/'))) {
            missing.add("no " + SableBlockPhysics.OWN_SHAPE);
        }
        for (SableBlockPhysics.Member member : SableBlockPhysics.MEMBERS) {
            byte[] owner = classes.get(member.owner().replace('.', '/'));
            ClassNode node = new ClassNode();
            if (owner != null) {
                new ClassReader(owner).accept(node, ClassReader.SKIP_CODE);
            }
            boolean found = node.methods.stream().anyMatch(method -> method.name.equals(member.name())
                && (method.access & (Opcodes.ACC_STATIC | Opcodes.ACC_PUBLIC))
                    == (Opcodes.ACC_STATIC | Opcodes.ACC_PUBLIC)
                && Type.getArgumentCount(method.desc) == (member.takesState() ? 1 : 0)
                && Type.getReturnType(method.desc).getClassName().equals(member.returns()));
            if (!found) {
                missing.add("no " + member);
            }
        }
        return missing;
    }

    // The mods a release line is about: the jar's one patched mod, whatever its Modrinth project is
    // called (a project slug need not be the mod id); with several, the one named like the project.
    // A bundle is named like none of its mods, and then each patched one has to be at the version.
    static Set<String> auditedMods(String project, Collection<String> patchedMods) {
        Set<String> ids = new LinkedHashSet<>(patchedMods);
        return ids.size() == 1 || !ids.contains(project) ? ids : Set.of(project);
    }

    // Every mixin in the compat config, as compiled and as the Fabric jar ships it.
    private static List<AuditedMixin> compatMixins(Map<String, byte[]> fabricJar)
        throws IOException {
        JsonObject config = CompatModuleContract.readConfig();
        String pkg = config.get("package").getAsString();
        List<AuditedMixin> mixins = new ArrayList<>();
        for (String list : List.of("mixins", "client", "server")) {
            for (String name : CompatModuleContract.names(config, list)) {
                String internal = (pkg + "." + name).replace('.', '/');
                ClassNode named = readClass(resource(CompatAuditTest.class.getClassLoader(),
                    internal + ".class"));
                ClassNode fabric = readClass(require(fabricJar, internal + ".class"));
                CompatPatchPlugin.Marker marker = CompatPatchPlugin.Marker.of(named).orElse(null);
                assertFalse(marker == null, pkg + "." + name + " is not marked @CompatMixin");
                mixins.add(new AuditedMixin(marker.id(pkg + "." + name), marker, named, fabric));
            }
        }
        return mixins;
    }

    private static ClassNode readClass(byte[] bytes) {
        assertFalse(bytes == null, "class file missing");
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] resource(ClassLoader loader, String name) {
        try (InputStream in = loader.getResourceAsStream(name)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
            LateWraps wraps = LateWraps.pick(node);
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
            String invalid = verifyWrapped(node, hierarchy, wraps);
            if (invalid != null) {
                applied.forEach(patch -> outcomes.put(patch, invalid));
            }
        });
        return outcomes;
    }

    private static String verifyWrapped(ClassNode node, ClassHierarchy hierarchy,
                                        LateWraps wraps) {
        String invalid = verify(node, hierarchy);
        if (invalid == null) {
            invalid = wraps.problem();
        }
        if (invalid != null) {
            return invalid;
        }
        wraps.apply();
        invalid = verify(node, hierarchy);
        return invalid == null ? null : "with every instruction wrapped, " + invalid;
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
    // nested sable_rapier jar. A jar's own mods come before those of the jars it nests.
    static void readModJar(byte[] jar, Map<String, byte[]> classes, Map<String, String> mods,
                           Map<String, Integer> mixinPriorities) throws IOException {
        Map<String, String> own = new LinkedHashMap<>();
        Map<String, String> nested = new LinkedHashMap<>();
        String jarVersion = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                byte[] bytes = zip.readAllBytes();
                if (name.endsWith(".class")) {
                    classes.putIfAbsent(name.substring(0, name.length() - 6), bytes);
                } else if (name.endsWith(".jar") && (name.startsWith("META-INF/jars/")
                    || name.startsWith("META-INF/jarjar/"))) {
                    readModJar(bytes, classes, nested, mixinPriorities);
                } else if ("fabric.mod.json".equals(name)) {
                    // NeoForge ports can still ship an empty one.
                    if (JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8))
                            instanceof JsonObject json && json.has("id") && json.has("version")) {
                        own.putIfAbsent(json.get("id").getAsString(),
                            json.get("version").getAsString());
                    }
                } else if ("META-INF/neoforge.mods.toml".equals(name)) {
                    readModsToml(new String(bytes, StandardCharsets.UTF_8), own);
                } else if ("META-INF/MANIFEST.MF".equals(name)) {
                    jarVersion = new Manifest(new ByteArrayInputStream(bytes)).getMainAttributes()
                        .getValue("Implementation-Version");
                } else if (name.endsWith(".json") && name.indexOf('/') < 0) {
                    // Mixin configs sit at the root of the jar.
                    mixinConfig(bytes).ifPresent(config ->
                        MixinAudit.configPriorities(config).forEach(mixinPriorities::putIfAbsent));
                }
            }
        }
        String version = jarVersion;
        own.replaceAll((id, value) -> JAR_VERSION.equals(value) && version != null
            ? version : value);
        own.forEach(mods::putIfAbsent);
        nested.forEach(mods::putIfAbsent);
    }

    private static Optional<JsonObject> mixinConfig(byte[] bytes) {
        try {
            JsonElement json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            return json.isJsonObject() && json.getAsJsonObject().has("package")
                ? Optional.of(json.getAsJsonObject()) : Optional.empty();
        } catch (JsonParseException e) {
            return Optional.empty();
        }
    }
}
