package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code -Dtessellate.patches.disable}: which patches each value turns off. The switch is read
 * once when {@link PatchSwitches} loads, so each value is tried on a fresh copy of the class.
 */
class PatchSwitchesTest {

    private static final String WORKER_CHUNK_READS = "sable.level-accelerator.worker-chunk-reads";
    private static final String SYNCHRONIZED_CACHE = "sable.level-accelerator.synchronized-cache";
    private static final String SERIALIZE = "sable.physics-system.serialize-block-changes";
    private static final String BATCH = "sable.common-events.batch-physics-updates";
    private static final String NEIGHBOR_READS = "sable.rapier-pipeline.worker-neighbor-reads";
    private static final String MEMO = "sable.voxel-neighborhood.synchronized-memo";
    private static final String RESOLVER = "sable.plot-chunks.worker-resolver";
    // CompatPatchPlugin checks compat mixins as "<mod>.<simple class name>".
    private static final String ANCHOR = "sable.SableAnchorMixin";

    private static final List<String> EVERY_ID = List.of(WORKER_CHUNK_READS, SYNCHRONIZED_CACHE,
        SERIALIZE, BATCH, NEIGHBOR_READS, MEMO, RESOLVER, ANCHOR, "othermod.area.change");
    private static final List<String> ALL_SABLE = EVERY_ID.subList(0, 8);

    static Stream<Arguments> switches() {
        return Stream.of(
            Arguments.of("", List.of()),
            Arguments.of("   ", List.of()),
            Arguments.of("*", EVERY_ID),
            Arguments.of("sable.*", ALL_SABLE),
            Arguments.of(" sable.* ", ALL_SABLE),
            Arguments.of(SYNCHRONIZED_CACHE, List.of(SYNCHRONIZED_CACHE)),
            Arguments.of("sable.level-accelerator.*", List.of(WORKER_CHUNK_READS,
                SYNCHRONIZED_CACHE)),
            Arguments.of(MEMO + ", " + RESOLVER + ",", List.of(MEMO, RESOLVER)),
            Arguments.of(BATCH + ",," + SERIALIZE, List.of(SERIALIZE, BATCH)),
            Arguments.of(RESOLVER, List.of(RESOLVER)),
            Arguments.of(ANCHOR, List.of(ANCHOR)),
            // Prefixes stop at a dot; there is no partial-name or case-insensitive match.
            Arguments.of("sable", List.of()),
            Arguments.of("sable*", List.of()),
            Arguments.of("sable.level.*", List.of()),
            Arguments.of("sable.level-accelerator", List.of()),
            Arguments.of(SYNCHRONIZED_CACHE + ".*", List.of()),
            Arguments.of("SABLE.*", List.of()),
            Arguments.of("othermod.*", List.of("othermod.area.change")));
    }

    @ParameterizedTest(name = "\"{0}\"")
    @MethodSource("switches")
    void theDisableSwitchTurnsOffExactlyWhatItNames(String value, List<String> disabled)
        throws Throwable {
        assertEquals(disabled, disabledUnder(value));
    }

    @Test
    void withoutThePropertyNothingIsDisabled() throws Throwable {
        assertEquals(List.of(), disabledUnder(null));
    }

    @Test
    void theSwitchIsReadOnceWhenTheClassLoads() throws Throwable {
        PatchTestKit.withDisableSwitch("*", loader -> {
            Class<?> switches = loader.load(PatchSwitches.class.getName());
            assertEquals(true, PatchTestKit.invokeStatic(switches, "isDisabled", MEMO));

            System.clearProperty(PatchSwitches.DISABLE_PROPERTY);

            assertEquals(true, PatchTestKit.invokeStatic(switches, "isDisabled", MEMO),
                "mixins apply before config is read, so later changes have no effect");
            return null;
        });
    }

    @Test
    void parsingAndMatching() {
        assertEquals(List.of("a.b", "c.*", "*"), PatchSwitches.parseList(" a.b ,, c.* ,*, "));
        assertEquals(List.of(), PatchSwitches.parseList(""));
        assertTrue(PatchSwitches.matches(List.of("sable.*"), WORKER_CHUNK_READS));
        assertTrue(PatchSwitches.matches(List.of("x", WORKER_CHUNK_READS), WORKER_CHUNK_READS));
        assertFalse(PatchSwitches.matches(List.of(), WORKER_CHUNK_READS));
        assertFalse(PatchSwitches.matches(List.of("sable.level.*"), WORKER_CHUNK_READS));
    }

    @Test
    void propertyNamesKeepTheirValues() {
        assertEquals("tessellate.patches.disable", PatchSwitches.DISABLE_PROPERTY);
        assertEquals("tessellate.patches.dump", PatchSwitches.DUMP_PROPERTY);
    }

    @Test
    void theDumpSwitchIsReadEachTime() {
        String previous = System.getProperty(PatchSwitches.DUMP_PROPERTY);
        try {
            System.setProperty(PatchSwitches.DUMP_PROPERTY, "true");
            assertTrue(PatchSwitches.dumpPatchedClasses());
            System.setProperty(PatchSwitches.DUMP_PROPERTY, "yes");
            assertFalse(PatchSwitches.dumpPatchedClasses());
            System.clearProperty(PatchSwitches.DUMP_PROPERTY);
            assertFalse(PatchSwitches.dumpPatchedClasses());
        } finally {
            PatchTestKit.setOrClearProperty(PatchSwitches.DUMP_PROPERTY, previous);
        }
    }

    // Which of EVERY_ID a fresh PatchSwitches disables with the property set to value.
    private static List<String> disabledUnder(String value) throws Throwable {
        return PatchTestKit.withDisableSwitch(value, loader -> {
            Class<?> switches = loader.load(PatchSwitches.class.getName());
            List<String> disabled = new ArrayList<>();
            for (String id : EVERY_ID) {
                if ((Boolean) PatchTestKit.invokeStatic(switches, "isDisabled", id)) {
                    disabled.add(id);
                }
            }
            return disabled;
        });
    }
}
