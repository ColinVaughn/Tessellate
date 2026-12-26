package org.texboobcat.tessellate.compat.patch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.texboobcat.tessellate.compat.patch.PatchTestKit.IsolatedLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What every {@link CompatModule} must satisfy. {@link CompatModuleContractTest} runs these for
 * each module in {@link CompatModules}; a module under development can call them directly, as
 * {@code ExampleModuleTest} does.
 */
public final class CompatModuleContract {

    public static final String CONFIG = "tessellate.compat.mixins.json";
    public static final String COMPAT_MIXIN = "Lorg/texboobcat/tessellate/compat/patch/CompatMixin;";
    public static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    public static final String PSEUDO = "Lorg/spongepowered/asm/mixin/Pseudo;";
    private static final String ID = "[a-z0-9_]+(\\.[a-z0-9_\\-]+)+";

    private CompatModuleContract() {
    }

    /**
     * Ids, version ranges and hooks agree with the module, and {@link PatchRegistry} accepts it
     * next to the shipped modules.
     */
    public static void assertWellFormed(CompatModule module) {
        String mod = module.modId();
        String prefix = mod + ".";
        assertTrue(mod.matches("[a-z0-9_]+"), "mod id " + mod);
        VersionRange range = assertDoesNotThrow(() -> VersionRange.parse(module.versions()),
            mod + " versions");
        assertFalse(range.isAny(), mod + ": list the releases you audited, not *");
        assertFalse(module.patches().isEmpty() && module.runtimeHooks().isEmpty(),
            mod + " has nothing to do");

        Set<String> ids = new HashSet<>();
        for (ClassPatch patch : module.patches()) {
            assertEquals(mod, patch.modId(), patch.id() + " mod");
            assertEquals(range.toString(), patch.versions().toString(), patch.id() + " versions");
            assertTrue(patch.id().startsWith(prefix), patch.id() + " starts with " + prefix);
            assertTrue(ids.add(patch.id()), "duplicate id " + patch.id());
            assertFalse(patch.description().isBlank(), patch.id() + " needs a description");
        }
        for (RuntimeHook hook : module.runtimeHooks()) {
            assertTrue(hook.id().matches(ID), "hook id " + hook.id());
            assertTrue(hook.id().startsWith(prefix), hook.id() + " starts with " + prefix);
            assertTrue(ids.add(hook.id()), hook.id() + " collides with a patch or hook id");
            assertFalse(hook.target().isBlank(), hook.id() + " target");
            assertFalse(hook.failure().isBlank(), hook.id() + " failure message");
        }
        for (String required : module.requiredForParallel()) {
            assertTrue(ids.contains(required), mod + " requires " + required
                + " for parallel ticking, which is not one of its patches or hooks");
        }

        String anchor = module.anchorMixin();
        assertTrue(anchor.matches("[\\w$]+(\\.[\\w$]+)+"), "anchor must be a binary name: " + anchor);
        assertEquals(prefix + anchor.substring(anchor.lastIndexOf('.') + 1), module.anchorId());

        List<CompatModule> modules = new ArrayList<>(CompatModules.all().stream()
            .filter(other -> !other.modId().equals(mod)).toList());
        modules.add(module);
        assertDoesNotThrow(() -> PatchRegistry.build(modules), "the registry rejects " + mod);
    }

    /**
     * The anchor mixin, read from its class file without loading it: {@code @CompatMixin} for the
     * module's mod and versions, {@code @Pseudo}, {@code remap = false}, targets named as strings
     * and exactly the patched classes, and nothing added to them.
     */
    public static void assertAnchorMatches(CompatModule module) throws IOException {
        ClassNode anchor = readClass(module.anchorMixin());
        String name = module.anchorMixin();

        AnnotationNode compat = annotation(anchor, COMPAT_MIXIN);
        assertNotNull(compat, name + " needs @CompatMixin");
        assertEquals(module.modId(), value(compat, "mod"), name + " @CompatMixin mod");
        assertEquals(module.versions(), value(compat, "versions"), name + " @CompatMixin versions");
        assertNotNull(annotation(anchor, PSEUDO),
            name + " must be @Pseudo, so a class missing from some release is not an error");
        AnnotationNode mixin = annotation(anchor, MIXIN);
        assertNotNull(mixin, name + " needs @Mixin");
        assertEquals(Boolean.FALSE, value(mixin, "remap"), name + " needs remap = false");
        assertNull(value(mixin, "value"), name + ": name targets as strings, not class literals");

        Set<String> listed = new TreeSet<>();
        Object targets = value(mixin, "targets");
        if (targets instanceof List<?> list) {
            list.forEach(target -> listed.add(String.valueOf(target)));
        }
        Set<String> patched = new TreeSet<>();
        module.patches().forEach(patch -> patched.add(patch.target()));
        assertEquals(patched, listed, name + " targets must be exactly the patched classes");
        assertTrue(anchor.methods.stream().allMatch(method -> method.name.equals("<init>")),
            name + " must add nothing to the classes it anchors");
        assertTrue(anchor.fields.isEmpty(), name + " must add nothing to the classes it anchors");
    }

    /**
     * The module is shipped: registered in {@link CompatModules} and its anchor listed in
     * {@value #CONFIG}. Forgetting both leaves {@link CompatModuleContractTest} with nothing to
     * check, so a new module's own test should call this.
     */
    public static void assertShipped(CompatModule module) throws IOException {
        assertTrue(CompatModules.all().stream()
                .anyMatch(shipped -> shipped.getClass().equals(module.getClass())),
            module.getClass().getSimpleName() + " must be listed in CompatModules.all()");
        assertInMixinConfig(module);
    }

    /** The anchor is a common (not client-only) mixin of {@value #CONFIG}. */
    public static void assertInMixinConfig(CompatModule module) throws IOException {
        JsonObject config = readConfig();
        String pkg = config.get("package").getAsString() + ".";
        String anchor = module.anchorMixin();
        assertTrue(anchor.startsWith(pkg), anchor + " must be in " + pkg);
        String entry = anchor.substring(pkg.length());

        assertTrue(names(config, "mixins").contains(entry), CONFIG + " mixins must list " + entry);
        // Patches run on dedicated servers too.
        assertFalse(names(config, "client").contains(entry), entry + " must not be client-only");
        assertFalse(names(config, "server").contains(entry), entry + " must not be server-only");
    }

    /**
     * Loading the registry, the plugin and this module, and reading every module method Mixin-time
     * code calls, loads no Minecraft class, none of the mod's own, and no mixin class (Mixin
     * refuses to load one as an ordinary class, so an anchor must be named by string, never by
     * class literal): checked in a child-first copy of Tessellate's classes that refuses them.
     * Runtime hook installers are not run.
     */
    public static void assertLoadsInIsolation(CompatModule module) throws Throwable {
        Set<String> namespaces = namespaces(module);
        String mixins = readConfig().get("package").getAsString() + ".";
        String anchor = module.anchorMixin();
        Predicate<String> forbidden = name -> name.startsWith("net.minecraft.")
            || namespaces.stream().anyMatch(name::startsWith)
            || name.startsWith(mixins) || name.equals(anchor) || name.startsWith(anchor + "$");
        IsolatedLoader loader = IsolatedLoader.tessellate(forbidden);
        String message = module.modId() + " loads game, mod or mixin classes while Mixin runs; "
            + "forbidden: net.minecraft., " + namespaces + ", " + mixins + ", " + anchor;

        try {
            loadInIsolation(loader, module);
        } catch (Throwable e) {
            // A forbidden load surfaces as whatever linkage error it caused; report it as such.
            if (!loader.forbiddenLoads().isEmpty()) {
                throw new AssertionError(message + ": loaded " + loader.forbiddenLoads(), e);
            }
            throw e;
        }
        assertEquals(List.of(), loader.forbiddenLoads(), message);
    }

    private static void loadInIsolation(IsolatedLoader loader, CompatModule module)
        throws Throwable {
        Class<?> registry = loader.load(PatchRegistry.class.getName());
        assertNotSame(PatchRegistry.class, registry, "the registry must load in isolation");
        PatchTestKit.invokeStatic(registry, "all");
        loader.load(CompatPatchPlugin.class.getName()).getDeclaredConstructor().newInstance();
        var constructor = loader.load(module.getClass().getName()).getDeclaredConstructor();
        constructor.setAccessible(true);
        Object copy = constructor.newInstance();
        for (String method : List.of("modId", "name", "versions", "patches", "anchorMixin",
            "anchorId")) {
            call(copy, method);
        }
        for (Object hook : (List<?>) call(copy, "runtimeHooks")) {
            for (String accessor : List.of("id", "target", "failure", "installer")) {
                call(hook, accessor);
            }
        }
    }

    /**
     * The mod's own namespaces, judged from its patch and hook targets: their first two package
     * segments, such as {@code dev.ryanhcode.} for Sable.
     */
    public static Set<String> namespaces(CompatModule module) {
        Set<String> namespaces = new TreeSet<>();
        Stream.concat(module.patches().stream().map(ClassPatch::target),
                module.runtimeHooks().stream().map(RuntimeHook::target))
            .forEach(target -> {
                String[] parts = target.split("\\.");
                int depth = Math.min(2, parts.length - 1);
                namespaces.add(String.join(".", List.of(parts).subList(0, depth)) + ".");
            });
        namespaces.remove(".");
        return namespaces;
    }

    public static ClassNode readClass(String binaryName) throws IOException {
        try (InputStream in = resource(binaryName.replace('.', '/') + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(in.readAllBytes()).accept(node, ClassReader.SKIP_CODE);
            return node;
        }
    }

    public static JsonObject readConfig() throws IOException {
        try (InputStream in = resource(CONFIG)) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                .getAsJsonObject();
        }
    }

    /** The entries of one of the config's mixin lists; empty when it has none. */
    public static List<String> names(JsonObject config, String list) {
        List<String> names = new ArrayList<>();
        JsonArray array = config.has(list) ? config.getAsJsonArray(list) : new JsonArray();
        for (JsonElement element : array) {
            names.add(element.getAsString());
        }
        return names;
    }

    public static AnnotationNode annotation(ClassNode node, String desc) {
        List<AnnotationNode> all = new ArrayList<>();
        if (node.visibleAnnotations != null) {
            all.addAll(node.visibleAnnotations);
        }
        if (node.invisibleAnnotations != null) {
            all.addAll(node.invisibleAnnotations);
        }
        return all.stream().filter(annotation -> annotation.desc.equals(desc)).findFirst()
            .orElse(null);
    }

    public static Object value(AnnotationNode annotation, String key) {
        if (annotation == null || annotation.values == null) {
            return null;
        }
        for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
            if (key.equals(annotation.values.get(i))) {
                return annotation.values.get(i + 1);
            }
        }
        return null;
    }

    // Rethrows what the method threw, not the reflection wrapper, so a forbidden load names itself.
    private static Object call(Object target, String method) throws Throwable {
        var accessor = target.getClass().getMethod(method);
        accessor.setAccessible(true);
        try {
            return accessor.invoke(target);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static InputStream resource(String name) {
        InputStream in = CompatModuleContract.class.getClassLoader().getResourceAsStream(name);
        assertNotNull(in, "missing resource " + name);
        return in;
    }
}
