package org.texboobcat.tessellate.compat.patch;

import java.util.Arrays;
import java.util.List;

/**
 * The {@code -Dtessellate.patches.disable} switch: a comma list of patch ids, mod prefixes such as
 * {@code sable.*}, or {@code *} for every patch. Read once, because mixins apply before any config
 * file is loaded.
 */
public final class PatchSwitches {

    public static final String DISABLE_PROPERTY = "tessellate.patches.disable";
    public static final String DUMP_PROPERTY = "tessellate.patches.dump";

    private static final List<String> DISABLED =
        parseList(System.getProperty(DISABLE_PROPERTY, ""));

    private PatchSwitches() {
    }

    public static boolean isDisabled(String patchId) {
        return matches(DISABLED, patchId);
    }

    public static boolean dumpPatchedClasses() {
        return Boolean.getBoolean(DUMP_PROPERTY);
    }

    static boolean matches(List<String> entries, String patchId) {
        for (String entry : entries) {
            if ("*".equals(entry) || entry.equals(patchId)) {
                return true;
            }
            if (entry.endsWith(".*") && patchId.startsWith(entry.substring(0, entry.length() - 1))) {
                return true;
            }
        }
        return false;
    }

    static List<String> parseList(String value) {
        return Arrays.stream(value.split(","))
            .map(String::trim)
            .filter(entry -> !entry.isEmpty())
            .toList();
    }
}
