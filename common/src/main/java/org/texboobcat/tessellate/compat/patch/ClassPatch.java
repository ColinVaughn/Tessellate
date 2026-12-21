package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.tree.ClassNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A bytecode patch to one class of another mod, applied while that class loads. Every
 * {@link PatchOp} checks the class before anything is edited, so on a version the patch doesn't
 * fit it fails, is reported, and leaves the class untouched.
 *
 * <pre>{@code
 * ClassPatch.builder("sable.physics-system.serialize-block-changes")
 *     .mod("sable", "[1.0.4,2.0.6]")
 *     .target("dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem")
 *     .describe("Region workers report block changes to the physics engine one at a time.")
 *     .op(PatchOp.synchronize(MethodQuery.named("handleBlockChange"), Expect.exactly(1)))
 *     .build();
 * }</pre>
 */
public final class ClassPatch {

    private final String id;
    private final String modId;
    private final VersionRange versions;
    private final String target;
    private final String description;
    private final List<PatchOp> ops;

    private ClassPatch(Builder builder) {
        this.id = builder.id;
        this.modId = Objects.requireNonNull(builder.modId, "mod");
        this.versions = builder.versions;
        this.target = Objects.requireNonNull(builder.target, "target");
        this.description = builder.description;
        this.ops = List.copyOf(builder.ops);
        if (this.ops.isEmpty()) {
            throw new IllegalStateException("patch " + this.id + " has no operations");
        }
    }

    public static Builder builder(String id) {
        return new Builder(id);
    }

    /**
     * Applies the patch to a class. The class is changed only when the result is
     * {@link PatchRecord.Status#APPLIED}.
     */
    public PatchRecord apply(ClassNode node) {
        PatchContext context = new PatchContext(this.target);
        try {
            for (PatchOp op : this.ops) {
                op.stage(node, context);
            }
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            // Errors too: a hook class that fails to link must not abort the class load.
            context.fail(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        if (context.failed()) {
            return PatchRecord.failed(this, String.join("; ", context.failures()));
        }
        // Only custom ops can throw while editing; stock ops validate while staging. Keep a copy
        // so a throwing edit cannot leave the class half-patched.
        ClassNode original = new ClassNode();
        node.accept(original);
        try {
            context.commit();
        } catch (RuntimeException | LinkageError | StackOverflowError e) {
            restore(node, original);
            return PatchRecord.failed(this, "an edit threw " + e.getClass().getSimpleName() + ": "
                + e.getMessage() + "; the class was left unchanged");
        }
        return PatchRecord.applied(this, context.notes());
    }

    // Restored members are copies, not the original objects; only used when a custom edit throws.
    private static void restore(ClassNode node, ClassNode original) {
        node.sourceFile = null;
        node.sourceDebug = null;
        node.module = null;
        node.outerClass = null;
        node.outerMethod = null;
        node.outerMethodDesc = null;
        node.nestHostClass = null;
        node.visibleAnnotations = null;
        node.invisibleAnnotations = null;
        node.visibleTypeAnnotations = null;
        node.invisibleTypeAnnotations = null;
        node.attrs = null;
        node.innerClasses.clear();
        node.nestMembers = null;
        node.permittedSubclasses = null;
        node.recordComponents = null;
        node.fields.clear();
        node.methods.clear();
        original.accept(node);
    }

    public String id() {
        return this.id;
    }

    public String modId() {
        return this.modId;
    }

    public VersionRange versions() {
        return this.versions;
    }

    /** The target's binary name, such as {@code dev.ryanhcode.sable.util.LevelAccelerator}. */
    public String target() {
        return this.target;
    }

    public String description() {
        return this.description;
    }

    @Override
    public String toString() {
        return this.id;
    }

    public static final class Builder {
        private final String id;
        private String modId;
        private VersionRange versions = VersionRange.any();
        private String target;
        private String description = "";
        private final List<PatchOp> ops = new ArrayList<>();

        private Builder(String id) {
            // Fabric mod ids may contain hyphens, so the first segment may too.
            if (id == null || !id.matches("[a-z0-9_\\-]+(\\.[a-z0-9_\\-]+)+")) {
                throw new IllegalArgumentException("patch id must look like mod.area.change: " + id);
            }
            this.id = id;
        }

        /** The mod this patch changes, and the versions it was checked against. */
        public Builder mod(String modId, String versionRange) {
            this.modId = modId;
            this.versions = VersionRange.parse(versionRange);
            return this;
        }

        public Builder target(String binaryName) {
            this.target = binaryName.replace('/', '.');
            return this;
        }

        public Builder describe(String text) {
            this.description = text;
            return this;
        }

        public Builder op(PatchOp op) {
            this.ops.add(op);
            return this;
        }

        public ClassPatch build() {
            return new ClassPatch(this);
        }
    }
}
