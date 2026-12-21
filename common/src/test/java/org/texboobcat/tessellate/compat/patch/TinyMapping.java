package org.texboobcat.tessellate.compat.patch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Minecraft's class names in intermediary, the names a Fabric install runs with, and in Mojang's
 * names, which the class path the audit runs on uses. Lets the audit answer hierarchy questions
 * about a Fabric release from the Minecraft classes it has.
 *
 * @param toNamed intermediary to Mojang name, for every Minecraft class
 */
record TinyMapping(Map<String, String> toNamed) {

    private static final String RUNTIME = "intermediary";
    private static final String NAMED = "named";

    TinyMapping {
        toNamed = Map.copyOf(toNamed);
    }

    /** Reads the class names of a tiny v2 file with intermediary and named namespaces. */
    static TinyMapping read(Path tiny) throws IOException {
        try (var lines = Files.lines(tiny)) {
            return parse(lines.toList());
        }
    }

    static TinyMapping parse(List<String> lines) {
        List<String> header = List.of(lines.get(0).split("\t"));
        // Columns after "tiny 2 0" are namespaces; class lines are "c" then one name per namespace.
        int runtime = header.indexOf(RUNTIME) - 2;
        int named = header.indexOf(NAMED) - 2;
        if (!"tiny".equals(header.get(0)) || runtime < 1 || named < 1) {
            throw new IllegalArgumentException("not a tiny v2 file with " + RUNTIME + " and "
                + NAMED + " names: " + lines.get(0));
        }
        Map<String, String> toNamed = new HashMap<>();
        for (String line : lines.subList(1, lines.size())) {
            if (line.startsWith("c\t")) {
                String[] columns = line.split("\t", -1);
                toNamed.put(columns[runtime], columns[named]);
            }
        }
        return new TinyMapping(toNamed);
    }

    /**
     * Headers by runtime name, read from classes with Mojang names. A Mojang name that differs
     * from the class's runtime name has no class file here, as it has none in a Fabric install.
     */
    Function<String, ClassHierarchy.Header> runtimeNames(
        Function<String, ClassHierarchy.Header> named) {
        Map<String, String> toRuntime = new HashMap<>();
        this.toNamed.forEach((runtime, mojang) -> toRuntime.put(mojang, runtime));
        return name -> {
            String mojang = this.toNamed.get(name);
            if (mojang == null && !name.equals(toRuntime.getOrDefault(name, name))) {
                return null;
            }
            ClassHierarchy.Header header = named.apply(mojang != null ? mojang : name);
            return header == null ? null
                : header.rename(type -> toRuntime.getOrDefault(type, type));
        };
    }
}
