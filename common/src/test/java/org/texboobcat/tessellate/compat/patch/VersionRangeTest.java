package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionRangeTest {

    @Test
    void halfOpenRangeIncludesLowerAndExcludesUpper() {
        VersionRange range = VersionRange.parse("[1.0.0,3.0.0)");
        assertTrue(range.contains("1.0.0"));
        assertTrue(range.contains("2.0.6"));
        assertTrue(range.contains("2.99"));
        assertFalse(range.contains("3.0.0"));
        assertFalse(range.contains("0.9.9"));
    }

    @Test
    void buildMetadataIsIgnoredAndTrailingZerosAreEqual() {
        assertEquals(0, VersionRange.compare("2.0.6+mc1.21.1", "2.0.6"));
        assertEquals(0, VersionRange.compare("2.0", "2.0.0"));
        assertTrue(VersionRange.parse("[2.0.6]").contains("2.0.6+mc1.21.1"));
    }

    @Test
    void preReleasesSortBeforeTheirRelease() {
        assertTrue(VersionRange.compare("2.0.0-beta.1", "2.0.0") < 0);
        assertTrue(VersionRange.compare("2.0.0-beta.2", "2.0.0-beta.10") < 0);
        assertTrue(VersionRange.compare("2.0.0-beta", "1.9.9") > 0);
        assertFalse(VersionRange.parse("[2.0.0,)").contains("2.0.0-rc.1"));
    }

    @Test
    void numbersCompareNumerically() {
        assertTrue(VersionRange.compare("1.10.0", "1.9.0") > 0);
        assertTrue(VersionRange.compare("21.1.248", "21.1.30") > 0);
    }

    @Test
    void unionsAndOpenBounds() {
        VersionRange range = VersionRange.parse("[1.0,1.3),[2.0,)");
        assertTrue(range.contains("1.2.2"));
        assertFalse(range.contains("1.5"));
        assertTrue(range.contains("7.0"));
        assertTrue(VersionRange.parse("(,2.0]").contains("2.0"));
        assertFalse(VersionRange.parse("(1.0,2.0)").contains("1.0"));
    }

    @Test
    void wildcardAndBareVersion() {
        assertTrue(VersionRange.parse("*").contains("anything"));
        assertTrue(VersionRange.parse("").isAny());
        assertTrue(VersionRange.parse("2.0.6").contains("2.0.6"));
        assertFalse(VersionRange.parse("2.0.6").contains("2.0.7"));
    }

    @Test
    void malformedRangesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("[1.0,2.0"));
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("(1.0)"));
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("[1.0,2.0,3.0]"));
        // Missing brackets would otherwise read as one exact version that nothing matches.
        assertThrows(IllegalArgumentException.class, () -> VersionRange.parse("1.0.0,3.0.0"));
    }

    @Test
    void aLetterSuffixedReleaseIsAfterTheReleaseItExtends() {
        // Otherwise an unaudited 2.0.7a would sort below 2.0.6 and be patched blind.
        VersionRange audited = VersionRange.parse("[1.0.4,2.0.6]");
        for (String unaudited : new String[] {"2.0.7a", "2.1b", "2.0.10rc1", "2.0.7_1", "2.0.6a"}) {
            assertFalse(audited.contains(unaudited), unaudited);
        }
        assertTrue(audited.contains("2.0.6"));
        assertTrue(audited.contains("2.0.6+mc1.21.1"));
        assertTrue(audited.contains("1.0.4"));
        assertTrue(VersionRange.compare("2.0.10rc1", "2.0.9") > 0);
        assertTrue(VersionRange.compare("2.0.7a", "2.0.7b") < 0);
    }

    @Test
    void preReleaseIdentifiersFollowSemver() {
        assertTrue(VersionRange.compare("1.0.0-10", "1.0.0-9") > 0);
        assertTrue(VersionRange.compare("1.0.0-beta.2", "1.0.0-beta.x") < 0);
        assertTrue(VersionRange.compare("1.0.0-alpha", "1.0.0-alpha.1") < 0);
        assertTrue(VersionRange.compare("1.0.0-alpha.beta", "1.0.0-beta") < 0);
        assertTrue(VersionRange.compare("1.0.0-rc.1", "1.0.0") < 0);
    }

    @Test
    void boundsMustBeVersions() {
        for (String spec : new String[] {"1.0]", ")1.0(", "[1.0 2.0]", "[1.0[2.0]", "[2.0,1.0]",
            "(1.0,1.0]"}) {
            assertThrows(IllegalArgumentException.class, () -> VersionRange.parse(spec), spec);
        }
        assertTrue(VersionRange.parse("[1.0,1.0]").contains("1.0"));
        assertTrue(VersionRange.parse("[1.0.0-beta.1,2.0+build.5)").contains("1.5"));
    }

    @Test
    void aMinecraftPrefixedVersionIsInNoRange() {
        // <mc version>-<mod version>: read as a pre-release of 1.21.1 it would sort inside
        // [1.0.4,2.0.6], and an unaudited 3.0.0 would be patched blind.
        VersionRange audited = VersionRange.parse("[1.0.4,2.0.6]");
        for (String prefixed : new String[] {"1.21.1-3.0.0", "1.21.1-2.0.6", "1.21-2.0",
            "1.21.1-3.0.0+build.7", "2.0.6-1.21.1"}) {
            assertFalse(audited.contains(prefixed), prefixed);
            assertFalse(VersionRange.parse("[1.0,)").contains(prefixed), prefixed);
        }
        // The trade-off: a semver pre-release whose identifiers are all numbers is refused too.
        assertFalse(VersionRange.parse("[1.0.0-0,2.0]").contains("1.0.0-0.3.7"));
        // A range of every version still means every version.
        assertTrue(VersionRange.any().contains("1.21.1-3.0.0"));
    }

    @Test
    void realPreReleasesAreStillInRange() {
        VersionRange audited = VersionRange.parse("[1.0.4,2.0.6]");
        for (String preRelease : new String[] {"2.0.0-beta.1", "2.0.0-rc.1", "1.0.5-1",
            "2.0.6-beta.1", "2.0.0-alpha", "2.0.0-beta.1+mc1.21.1", "1.1-pre2"}) {
            assertTrue(audited.contains(preRelease), preRelease);
        }
        assertEquals(0, VersionRange.compare("1.21.1-3.0.0", "1.21.1-3.0.0"),
            "only contains() refuses them; the ordering is unchanged");
    }

    @Test
    void anExcludedUpperBoundAlsoExcludesItsPreReleases() {
        VersionRange range = VersionRange.parse("[1.0.0,3.0.0)");
        assertFalse(range.contains("3.0.0-beta.1"));
        assertFalse(range.contains("3.0-SNAPSHOT"));
        assertFalse(VersionRange.parse("(,3.0.0)").contains("3.0.0-pre"));
        assertTrue(range.contains("2.9.9-beta"));
        // A bound that is itself a pre-release keeps the ordinary ordering.
        assertTrue(VersionRange.parse("[1.0,3.0.0-rc.1)").contains("3.0.0-beta"));
    }
}
