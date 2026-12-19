package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.tree.AbstractInsnNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * State for one patch applied to one class. Staged edits run only after every operation has found
 * what it expected, so a patch is applied whole or not at all.
 */
public final class PatchContext {

    private final String target;
    private final Map<Sym, MemberRef> resolved = new HashMap<>();
    private final List<Runnable> edits = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private final Set<AbstractInsnNode> claimed =
        Collections.newSetFromMap(new IdentityHashMap<>());

    // Whether the patch's synchronized methods lock the class (static) or the object; null until
    // one is chosen.
    private Boolean staticMonitor;

    PatchContext(String target) {
        this.target = target;
    }

    /**
     * Records that a method of the patch locks the class ({@code isStatic}) or the object; false if
     * an earlier method locks the other, so the two would not exclude each other.
     */
    boolean lockOn(boolean isStatic) {
        if (this.staticMonitor == null) {
            this.staticMonitor = isStatic;
        }
        return this.staticMonitor == isStatic;
    }

    /** The runtime reference behind a symbol. */
    public MemberRef resolve(Sym symbol) {
        return this.resolved.computeIfAbsent(symbol, Sym::resolve);
    }

    /** Queues a change to make once every operation of the patch has been checked. */
    public void stage(Runnable edit) {
        this.edits.add(edit);
    }

    /**
     * Claims an instruction for replacement; false if another operation already claimed it.
     * Replacing an already replaced instruction would cut the method's instruction list.
     */
    public boolean claim(AbstractInsnNode insn) {
        return this.claimed.add(insn);
    }

    /** Fails the patch; nothing it staged will run. */
    public void fail(String reason) {
        this.failures.add(reason);
    }

    /** Records what an operation changed, for logs and {@code /tessellate compat}. */
    public void note(String change) {
        this.notes.add(change);
    }

    public String target() {
        return this.target;
    }

    boolean failed() {
        return !this.failures.isEmpty();
    }

    void commit() {
        for (Runnable edit : this.edits) {
            edit.run();
        }
    }

    List<String> failures() {
        return List.copyOf(this.failures);
    }

    List<String> notes() {
        return List.copyOf(this.notes);
    }
}
