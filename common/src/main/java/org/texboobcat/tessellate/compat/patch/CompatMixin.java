package org.texboobcat.tessellate.compat.patch;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a mixin in {@code tessellate.compat.mixins.json} as targeting another mod. It applies only
 * while {@link #mod()} is installed at a version inside {@link #versions()}.
 *
 * Injectors should use {@code require = 0}; {@link CompatPatchPlugin} checks them after the
 * mixin applies and records a miss in the {@link PatchLedger} instead of crashing.
 *
 * An anchor mixin (an empty {@code @Pseudo} mixin listing a mod's patched classes) gives
 * {@link ClassPatch}es for those classes a place to run.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface CompatMixin {

    String mod();

    /** A {@link VersionRange}; the mixin is skipped outside it. */
    String versions() default "*";

    /**
     * Text the mod puts before its own version, such as {@code "1.21.1-"} for a mod that reports
     * {@code 1.21.1-2.6.24}. It is removed before {@link #versions()} is checked, and a version
     * that does not start with it is outside the range. Without it {@link VersionRange} refuses
     * such a version from every range but {@code *}.
     */
    String versionPrefix() default "";
}
