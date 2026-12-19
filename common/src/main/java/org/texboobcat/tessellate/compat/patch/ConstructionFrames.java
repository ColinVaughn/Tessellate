package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Stack map frames that name an object under construction, for {@link RedirectConstructions}.
 *
 * A frame lists an uninitialized object as the label of the {@code new} that created it; in
 * ASM's tree that is a {@link LabelNode} whose next instruction, past labels, line numbers and
 * frames, is the {@code new}. Each frame inside the arguments of {@code new T(args)} lists the
 * two entries {@code new} and {@code dup} leave, under the arguments. When the rewrite removes
 * those instructions it removes the two entries from those frames too: the stack then holds
 * exactly what the frame says, less the object, and nothing else changes. A frame naming the
 * object anywhere else, such as in dead code after the construction, cannot be fixed that way, so
 * the construction is refused.
 *
 * Frame entries count values, not slots (a {@code long} is one entry), as the analyzer's stack
 * does, so the object's stack depth there is its index here. A full frame ({@code F_FULL}, or
 * {@code F_NEW} when read expanded) lists its whole stack and stays a valid frame of the same
 * kind with two entries fewer; compressed frames are relative to the previous frame's locals only,
 * so later frames stay valid too. Any other kind cannot hold the pair and is refused.
 */
final class ConstructionFrames {

    private final InsnList instructions;
    // Where frames name each new instruction's object.
    private final Map<AbstractInsnNode, List<Entry>> entries = new IdentityHashMap<>();

    /** One frame entry naming an object: {@code label} at {@code index} of a local or stack. */
    private record Entry(FrameNode frame, boolean local, int index, LabelNode label) {
    }

    private ConstructionFrames(InsnList instructions) {
        this.instructions = instructions;
    }

    /** Indexes every frame of the method, dead code included. */
    static ConstructionFrames of(MethodNode method) {
        ConstructionFrames frames = new ConstructionFrames(method.instructions);
        Map<LabelNode, AbstractInsnNode> designated = new IdentityHashMap<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof FrameNode frame) {
                frames.index(frame, true, frame.local, designated);
                frames.index(frame, false, frame.stack, designated);
            }
        }
        return frames;
    }

    private void index(FrameNode frame, boolean local, List<Object> types,
                       Map<LabelNode, AbstractInsnNode> designated) {
        if (types == null) {
            return;
        }
        for (int i = 0; i < types.size(); i++) {
            if (types.get(i) instanceof LabelNode label) {
                AbstractInsnNode named = designated.computeIfAbsent(label,
                    ConstructionFrames::designated);
                this.entries.computeIfAbsent(named, key -> new ArrayList<>())
                    .add(new Entry(frame, local, i, label));
            }
        }
    }

    // The instruction a label stands for: the next one that is not a label, line or frame.
    private static AbstractInsnNode designated(LabelNode label) {
        AbstractInsnNode insn = label.getNext();
        while (insn != null && insn.getOpcode() < 0) {
            insn = insn.getNext();
        }
        return insn;
    }

    /**
     * Why the frames naming {@code created}'s object could not be rewritten once it is gone, or
     * null if they can: every one must be reachable, inside the arguments, before {@code init},
     * and name it exactly at stack entries {@code depth} and {@code depth + 1} of a full frame.
     * The arguments must also not start at a frame: once {@code new} and {@code dup} are gone it
     * would share an offset with any frame before them, which a class file cannot hold. javac
     * never starts arguments at a jump target, so nothing it writes is refused for that.
     */
    String problem(TypeInsnNode created, AbstractInsnNode dup, MethodInsnNode init, int depth,
                   String what, Predicate<AbstractInsnNode> reachable) {
        if (startsAtFrame(dup)) {
            return "the arguments of " + what + " start at a stack map frame";
        }
        int from = this.instructions.indexOf(created);
        int to = this.instructions.indexOf(init);
        for (Map.Entry<FrameNode, List<Entry>> named : this.byFrame(created).entrySet()) {
            FrameNode frame = named.getKey();
            int at = this.instructions.indexOf(frame);
            if (at < from || at > to) {
                return "a stack map frame outside the arguments of " + what
                    + " names its uninitialized object";
            }
            if (!underTheArguments(frame, named.getValue(), depth)) {
                return "a stack map frame inside the arguments of " + what + " names its "
                    + "uninitialized object other than as the two entries under them";
            }
            // Even in the right shape: the verifier checks dead code against its frame too, and
            // the dead code may still initialize the object the frame names.
            if (!reachable.test(frame)) {
                return "a stack map frame in dead code names the uninitialized object of " + what;
            }
        }
        return null;
    }

    // A frame between the dup and the first instruction of the arguments.
    private static boolean startsAtFrame(AbstractInsnNode dup) {
        for (AbstractInsnNode insn = dup.getNext(); insn != null && insn.getOpcode() < 0;
             insn = insn.getNext()) {
            if (insn instanceof FrameNode) {
                return true;
            }
        }
        return false;
    }

    private Map<FrameNode, List<Entry>> byFrame(TypeInsnNode created) {
        Map<FrameNode, List<Entry>> byFrame = new LinkedHashMap<>();
        for (Entry entry : this.entries.getOrDefault(created, List.of())) {
            byFrame.computeIfAbsent(entry.frame(), key -> new ArrayList<>()).add(entry);
        }
        return byFrame;
    }

    // A full frame naming the object at exactly stack entries depth and depth + 1.
    private static boolean underTheArguments(FrameNode frame, List<Entry> named, int depth) {
        boolean full = frame.type == Opcodes.F_FULL || frame.type == Opcodes.F_NEW;
        if (!full || named.size() != 2) {
            return false;
        }
        for (Entry entry : named) {
            if (entry.local() || (entry.index() != depth && entry.index() != depth + 1)) {
                return false;
            }
        }
        // Two entries at two distinct indexes, both in range.
        return named.get(0).index() != named.get(1).index();
    }

    /**
     * The edit, to stage once {@link #problem} found none, that removes {@code created}'s object
     * from the frames naming it. Entries are matched by label, not index, so nested constructions
     * can be rewritten in any order. It cannot throw: each frame gets a new list.
     */
    Runnable removal(TypeInsnNode created) {
        Map<FrameNode, List<Entry>> byFrame = this.byFrame(created);
        Set<LabelNode> labels = Collections.newSetFromMap(new IdentityHashMap<>());
        byFrame.values().forEach(named -> named.forEach(entry -> labels.add(entry.label())));
        List<FrameNode> frames = List.copyOf(byFrame.keySet());
        return () -> {
            for (FrameNode frame : frames) {
                List<Object> stack = new ArrayList<>(frame.stack);
                stack.removeIf(labels::contains);
                frame.stack = stack;
            }
        };
    }
}
