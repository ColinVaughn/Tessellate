package org.texboobcat.tessellate.compat.patch;

import java.util.List;
import java.util.Locale;

public record PatchRecord(String id, String modId, String target, Status status, String detail,
                          List<String> changes) {

    public enum Status {
        /** The mod is installed but the target class has not loaded yet. */
        PENDING,
        APPLIED,
        /** The target did not look as expected; it was left unchanged. */
        FAILED,
        UNSUPPORTED_VERSION,
        DISABLED;

        public String label() {
            return this == PENDING ? "not loaded yet"
                : this.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        }
    }

    public PatchRecord {
        changes = List.copyOf(changes);
    }

    static PatchRecord applied(ClassPatch patch, List<String> changes) {
        return new PatchRecord(patch.id(), patch.modId(), patch.target(), Status.APPLIED, "",
            changes);
    }

    static PatchRecord failed(ClassPatch patch, String reason) {
        return new PatchRecord(patch.id(), patch.modId(), patch.target(), Status.FAILED, reason,
            List.of());
    }

    static PatchRecord of(ClassPatch patch, Status status, String detail) {
        return new PatchRecord(patch.id(), patch.modId(), patch.target(), status, detail,
            List.of());
    }

    public boolean isProblem() {
        return this.status == Status.FAILED;
    }
}
