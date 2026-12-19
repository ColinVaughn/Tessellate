package org.texboobcat.tessellate.compat.patch;

/**
 * How many matches a patch operation requires. A count outside the bounds fails the whole patch
 * before anything is changed, so a target mod that changed shape is reported instead of being
 * half-patched.
 */
public record Expect(int min, int max) {

    public Expect {
        if (min < 0 || max < min) {
            throw new IllegalArgumentException("expected count must satisfy 0 <= min <= max: "
                + min + ".." + max);
        }
    }

    public static Expect exactly(int count) {
        return new Expect(count, count);
    }

    public static Expect atLeast(int count) {
        return new Expect(count, Integer.MAX_VALUE);
    }

    public static Expect between(int min, int max) {
        return new Expect(min, max);
    }

    /** Zero or more: for optional edits that must not fail the patch. */
    public static Expect optional() {
        return new Expect(0, Integer.MAX_VALUE);
    }

    boolean accepts(int count) {
        return count >= this.min && count <= this.max;
    }

    @Override
    public String toString() {
        if (this.min == this.max) {
            return "exactly " + this.min;
        }
        if (this.max == Integer.MAX_VALUE) {
            return "at least " + this.min;
        }
        return this.min + ".." + this.max;
    }
}
