package org.texboobcat.tessellate.compat.patch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Maven-style version range, such as {@code [1.0.4,2.0.6]}, {@code [2.0.6]}, {@code 2.0.6} or
 * {@code *}. Several ranges can be joined with commas between brackets:
 * {@code [1.0,1.3),[2.0,)}.
 *
 * Versions compare segment by segment: numbers numerically, other text alphabetically, and a
 * pre-release ({@code 2.0.0-beta.1}) sorts before its release, its identifiers ordered as in
 * semver. A release segment splits between digits and letters, so {@code 2.0.7a} comes after
 * {@code 2.0.7} and outside {@code [1.0,2.0.6]}. Build metadata after {@code +} is ignored, so
 * {@code 2.0.6+mc1.21.1} equals {@code 2.0.6}. Unlike Maven, an excluded upper bound also
 * excludes its own pre-releases: {@code [1.0,2.0)} does not contain {@code 2.0.0-beta.1}.
 *
 * A version whose pre-release part is itself a dotted version of numbers, such as
 * {@code 1.21.1-3.0.0} or {@code 1.21-2.0}, is almost certainly {@code <mc version>-<mod version>}.
 * Read as a pre-release of {@code 1.21.1} it would sort inside {@code [1.0.4,2.0.6]}, so
 * {@link #contains} refuses it from every range but {@code *}: the patch is reported unsupported
 * rather than applied to an unaudited release. That also refuses the rare semver pre-release made
 * only of numbers, such as {@code 1.0.0-0.3.7}; a pre-release with a word ({@code 2.0.0-beta.1},
 * {@code 2.0.0-rc.1}) or a single number ({@code 1.0.0-1}) is unaffected.
 */
public final class VersionRange {

    private static final VersionRange ANY = new VersionRange("*", List.of());
    private static final Pattern VERSION = Pattern.compile("[0-9A-Za-z][0-9A-Za-z._+\\-]*");
    private static final Pattern RELEASE_TOKEN = Pattern.compile("[0-9]+|[A-Za-z]+");
    private static final Pattern DOTTED_NUMBERS = Pattern.compile("[0-9]+(\\.[0-9]+)+");

    private final String spec;
    // Empty means every version.
    private final List<Interval> intervals;

    private VersionRange(String spec, List<Interval> intervals) {
        this.spec = spec;
        this.intervals = intervals;
    }

    public static VersionRange any() {
        return ANY;
    }

    public static VersionRange parse(String spec) {
        String trimmed = spec == null ? "" : spec.trim();
        if (trimmed.isEmpty() || "*".equals(trimmed)) {
            return ANY;
        }
        if (!isOpen(trimmed.charAt(0))) {
            if (trimmed.indexOf(',') >= 0) {
                throw new IllegalArgumentException("version range '" + spec
                    + "' needs brackets, such as [" + trimmed + ")");
            }
            return new VersionRange(trimmed,
                List.of(new Interval(checkedVersion(trimmed, spec), true, trimmed, true)));
        }
        return new VersionRange(trimmed, parseIntervals(trimmed));
    }

    private static List<Interval> parseIntervals(String spec) {
        List<Interval> intervals = new ArrayList<>();
        int index = 0;
        while (index < spec.length()) {
            char open = spec.charAt(index);
            if (open == ',' || Character.isWhitespace(open)) {
                index++;
                continue;
            }
            if (!isOpen(open)) {
                throw new IllegalArgumentException("bad version range '" + spec + "' at " + index);
            }
            int close = indexOfClose(spec, index + 1);
            if (close < 0) {
                throw new IllegalArgumentException("unclosed version range '" + spec + "'");
            }
            intervals.add(interval(spec.substring(index + 1, close), open == '[',
                spec.charAt(close) == ']', spec));
            index = close + 1;
        }
        return List.copyOf(intervals);
    }

    private static boolean isOpen(char c) {
        return c == '[' || c == '(';
    }

    private static int indexOfClose(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == ']' || c == ')') {
                return i;
            }
        }
        return -1;
    }

    private static Interval interval(String body, boolean lowerInclusive, boolean upperInclusive,
                                     String spec) {
        int comma = body.indexOf(',');
        if (comma < 0) {
            return exact(body.trim(), lowerInclusive && upperInclusive, spec);
        }
        String lower = body.substring(0, comma).trim();
        String upper = body.substring(comma + 1).trim();
        if (upper.indexOf(',') >= 0) {
            throw new IllegalArgumentException("more than two bounds in '" + spec + "'");
        }
        Interval interval = new Interval(bound(lower, spec), lowerInclusive, bound(upper, spec),
            upperInclusive);
        if (interval.isEmpty()) {
            throw new IllegalArgumentException("empty version range '" + spec + "'");
        }
        return interval;
    }

    // An empty bound is open.
    private static String bound(String text, String spec) {
        return text.isEmpty() ? null : checkedVersion(text, spec);
    }

    // [2.0.6]: only square brackets make sense around one version.
    private static Interval exact(String version, boolean bracketed, String spec) {
        if (!bracketed || version.isEmpty()) {
            throw new IllegalArgumentException("bad exact version in '" + spec + "'");
        }
        return new Interval(checkedVersion(version, spec), true, version, true);
    }

    // A typo such as a stray bracket would otherwise make a bound no version reaches.
    private static String checkedVersion(String text, String spec) {
        if (!VERSION.matcher(text).matches()) {
            throw new IllegalArgumentException("bad version '" + text + "' in '" + spec + "'");
        }
        return text;
    }

    public boolean contains(String version) {
        if (this.intervals.isEmpty()) {
            return true;
        }
        if (isMinecraftPrefixed(version)) {
            return false;
        }
        for (Interval interval : this.intervals) {
            if (interval.contains(version)) {
                return true;
            }
        }
        return false;
    }

    // See the class comment: 1.21.1-3.0.0 is not a pre-release of 1.21.1.
    private static boolean isMinecraftPrefixed(String version) {
        String core = Interval.withoutBuild(version.trim());
        int dash = core.indexOf('-');
        return dash >= 0 && DOTTED_NUMBERS.matcher(core.substring(dash + 1)).matches();
    }

    public boolean isAny() {
        return this.intervals.isEmpty();
    }

    @Override
    public String toString() {
        return this.spec;
    }

    /** Compares two version strings; see the class comment for the ordering. */
    public static int compare(String left, String right) {
        List<Segment> a = segments(left);
        List<Segment> b = segments(right);
        int length = Math.max(a.size(), b.size());
        for (int i = 0; i < length; i++) {
            Segment x = i < a.size() ? a.get(i) : null;
            Segment y = i < b.size() ? b.get(i) : null;
            int result = compareSegment(x, y);
            if (result != 0) {
                return result;
            }
        }
        return 0;
    }

    // "2.0.7a-beta.1" -> [2, 0, 7, a, <pre-release>, beta, 1]. Splitting 7a puts 2.0.7a after
    // 2.0.7 instead of making 7a a text segment below every number. Trailing zero segments are
    // dropped, so 2.0 equals 2.0.0.
    private static List<Segment> segments(String version) {
        String core = version.trim();
        int plus = core.indexOf('+');
        if (plus >= 0) {
            core = core.substring(0, plus);
        }
        String release = core;
        String pre = null;
        int dash = core.indexOf('-');
        if (dash >= 0) {
            release = core.substring(0, dash);
            pre = core.substring(dash + 1);
        }
        List<Segment> parts = new ArrayList<>();
        Matcher token = RELEASE_TOKEN.matcher(release);
        while (token.find()) {
            parts.add(new Segment(token.group(), false));
        }
        while (parts.size() > 1 && "0".equals(parts.get(parts.size() - 1).text())) {
            parts.remove(parts.size() - 1);
        }
        if (pre != null && !pre.isEmpty()) {
            parts.add(Segment.PRE_RELEASE);
            for (String identifier : pre.split("[.\\-]")) {
                parts.add(new Segment(identifier, true));
            }
        }
        return parts;
    }

    private static int compareSegment(Segment x, Segment y) {
        int byKind = Integer.compare(kind(x), kind(y));
        if (byKind != 0 || x == null || Segment.PRE_RELEASE.equals(x)) {
            return byKind;
        }
        if (isNumber(x.text()) && isNumber(y.text())) {
            return Long.compare(Long.parseLong(x.text()), Long.parseLong(y.text()));
        }
        return x.text().toLowerCase(Locale.ROOT).compareTo(y.text().toLowerCase(Locale.ROOT));
    }

    // Pre-release marker < missing segment < text < number, so 2.0-beta < 2.0 < 2.0a < 2.0.1.
    // Inside a pre-release semver puts numbers before text: beta.2 < beta.x.
    private static int kind(Segment segment) {
        if (Segment.PRE_RELEASE.equals(segment)) {
            return 0;
        }
        if (segment == null) {
            return 1;
        }
        boolean number = isNumber(segment.text());
        return number != segment.preRelease() ? 3 : 2;
    }

    private record Segment(String text, boolean preRelease) {
        static final Segment PRE_RELEASE = new Segment("-", false);
    }

    private static boolean isNumber(String segment) {
        if (segment.isEmpty() || segment.length() > 18) {
            return false;
        }
        for (int i = 0; i < segment.length(); i++) {
            if (!Character.isDigit(segment.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private record Interval(String lower, boolean lowerInclusive, String upper,
                            boolean upperInclusive) {
        boolean contains(String version) {
            if (this.lower != null) {
                int result = compare(version, this.lower);
                if (result < 0 || (result == 0 && !this.lowerInclusive)) {
                    return false;
                }
            }
            if (this.upper != null) {
                int result = compare(version, this.upper);
                if (!this.upperInclusive && isPreReleaseOf(version, this.upper)) {
                    return false;
                }
                return result < 0 || (result == 0 && this.upperInclusive);
            }
            return true;
        }

        // Such as [2.0,1.0] or (1.0,1.0]: a typo, since no version could be in it.
        boolean isEmpty() {
            if (this.lower == null || this.upper == null) {
                return false;
            }
            int order = compare(this.lower, this.upper);
            return order > 0 || (order == 0 && !(this.lowerInclusive && this.upperInclusive));
        }

        private static boolean isPreReleaseOf(String version, String release) {
            return !hasPreRelease(release) && hasPreRelease(version)
                && compare(releasePart(version), release) == 0;
        }

        private static boolean hasPreRelease(String version) {
            return withoutBuild(version).indexOf('-') >= 0;
        }

        private static String releasePart(String version) {
            String core = withoutBuild(version);
            int dash = core.indexOf('-');
            return dash < 0 ? core : core.substring(0, dash);
        }

        private static String withoutBuild(String version) {
            int plus = version.indexOf('+');
            return plus < 0 ? version : version.substring(0, plus);
        }
    }
}
