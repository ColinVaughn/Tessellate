package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicInterpreter;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.Frame;
import org.objectweb.asm.tree.analysis.Interpreter;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Data flow for {@link RedirectConstructions}. Follows each object a {@code new} instruction
 * creates until its constructor runs, the way the JVM verifier does: every copy of an
 * uninitialized object is the same value, and the constructor call turns all of them into an
 * ordinary one. That pairs each {@code new} with its {@code <init>} call through nesting and
 * branches, and shows where else the uninitialized object went.
 */
final class ConstructionFlow {

    private final InsnList instructions;
    private final Frame<Tracked>[] frames;
    private final Map<AbstractInsnNode, Tracked> created;
    // Indexed once so each construction checks only its own entries, not the whole method.
    private final Map<Tracked, List<Place>> places = new IdentityHashMap<>();
    private final Map<Tracked, List<MethodInsnNode>> inits = new IdentityHashMap<>();

    /** An uninitialized object at instruction {@code insn}, in a local or stack {@code slot}. */
    private record Place(int insn, boolean local, int slot) {
    }

    private ConstructionFlow(InsnList instructions, Frame<Tracked>[] frames,
                             Map<AbstractInsnNode, Tracked> created) {
        this.instructions = instructions;
        this.frames = frames;
        this.created = created;
        this.index();
    }

    private void index() {
        for (int i = 0; i < this.frames.length; i++) {
            Frame<Tracked> frame = this.frames[i];
            if (frame == null) {
                continue;
            }
            for (int slot = 0; slot < frame.getLocals(); slot++) {
                this.place(frame.getLocal(slot), new Place(i, true, slot));
            }
            for (int slot = 0; slot < frame.getStackSize(); slot++) {
                this.place(frame.getStack(slot), new Place(i, false, slot));
            }
            AbstractInsnNode insn = this.instructions.get(i);
            Tracked receiver = TrackingFrame.receiver(frame, insn);
            if (receiver != null && receiver.uninitialized()) {
                this.inits.computeIfAbsent(receiver, key -> new ArrayList<>())
                    .add((MethodInsnNode) insn);
            }
        }
    }

    private void place(Tracked value, Place place) {
        if (value != null && value.uninitialized()) {
            this.places.computeIfAbsent(value, key -> new ArrayList<>()).add(place);
        }
    }

    static ConstructionFlow analyze(String owner, MethodNode method) throws AnalyzerException {
        Tracker tracker = new Tracker();
        Analyzer<Tracked> analyzer = new Analyzer<>(tracker) {
            @Override
            protected Frame<Tracked> newFrame(int numLocals, int numStack) {
                return new TrackingFrame(numLocals, numStack);
            }

            @Override
            protected Frame<Tracked> newFrame(Frame<? extends Tracked> frame) {
                return new TrackingFrame(frame);
            }
        };
        return new ConstructionFlow(method.instructions, analyzer.analyze(owner, method),
            tracker.created);
    }

    /** False for unreachable code, which the analyzer gives no frame. */
    boolean reachable(AbstractInsnNode insn) {
        return this.frames[this.instructions.indexOf(insn)] != null;
    }

    /** How many values are on the stack under the object {@code newInsn} creates. */
    int depth(TypeInsnNode newInsn) {
        return this.frames[this.instructions.indexOf(newInsn)].getStackSize();
    }

    /** Every constructor call whose receiver is the object {@code newInsn} creates. */
    List<MethodInsnNode> constructors(TypeInsnNode newInsn) {
        Tracked object = this.created.get(newInsn);
        return object == null ? List.of() : this.inits.getOrDefault(object, List.of());
    }

    /**
     * True when the object {@code newInsn} creates is, at every point of the method, exactly
     * the entries {@code new} and {@code dup} leave on the stack: one entry from the {@code new}
     * to the {@code dup}, two adjacent entries from there to the constructor call, which takes
     * the upper one as its receiver, and none anywhere else, in a local or deeper in the stack.
     * Then removing the {@code new} and {@code dup} shifts only what is above them.
     */
    boolean confined(TypeInsnNode newInsn, AbstractInsnNode dup, MethodInsnNode init) {
        Tracked object = this.created.get(newInsn);
        int created = this.instructions.indexOf(newInsn);
        int depth = this.frames[created].getStackSize();
        int duplicated = this.instructions.indexOf(dup);
        int constructed = this.instructions.indexOf(init);
        // Nowhere but the expected stack entries: no local, no other slot, no other instruction.
        for (Place place : this.places.getOrDefault(object, List.of())) {
            int copies = copies(place.insn(), created, duplicated, constructed);
            if (place.local() || place.slot() < depth || place.slot() >= depth + copies) {
                return false;
            }
        }
        // And in every one of them, for as long as the construction lasts.
        for (int i = created + 1; i <= constructed; i++) {
            Frame<Tracked> frame = this.frames[i];
            int copies = copies(i, created, duplicated, constructed);
            if (frame != null && !holds(frame, object, depth, copies)) {
                return false;
            }
        }
        Frame<Tracked> atInit = this.frames[constructed];
        return atInit.getStackSize() - Type.getArgumentTypes(init.desc).length - 1 == depth + 1;
    }

    // How many stack entries the object fills at an instruction: one after new, two after dup.
    private static int copies(int insn, int created, int duplicated, int constructed) {
        if (insn > duplicated && insn <= constructed) {
            return 2;
        }
        return insn > created && insn <= duplicated ? 1 : 0;
    }

    // The object is on the stack at depth .. depth + copies - 1.
    private static boolean holds(Frame<Tracked> frame, Tracked object, int depth, int copies) {
        if (frame.getStackSize() < depth + copies) {
            return false;
        }
        for (int i = depth; i < depth + copies; i++) {
            if (frame.getStack(i) != object) {
                return false;
            }
        }
        return true;
    }

    /**
     * A value: an object some {@code new} created that is not initialized yet, or anything else,
     * described only by its size. Compared by identity.
     */
    static final class Tracked implements org.objectweb.asm.tree.analysis.Value {
        static final Tracked ONE = new Tracked(1);
        static final Tracked TWO = new Tracked(2);

        private final int size;

        private Tracked(int size) {
            this.size = size;
        }

        boolean uninitialized() {
            return this != ONE && this != TWO;
        }

        @Override
        public int getSize() {
            return this.size;
        }
    }

    // Sizes come from BasicInterpreter, which ignores its operands; only `new` and copies differ.
    private static final class Tracker extends Interpreter<Tracked> {
        private final BasicInterpreter basic = new BasicInterpreter();
        private final Map<AbstractInsnNode, Tracked> created = new IdentityHashMap<>();

        Tracker() {
            super(Opcodes.ASM9);
        }

        private static Tracked sized(BasicValue value) {
            if (value == null) {
                return null;
            }
            return value.getSize() == 2 ? Tracked.TWO : Tracked.ONE;
        }

        @Override
        public Tracked newValue(Type type) {
            return sized(this.basic.newValue(type));
        }

        @Override
        public Tracked newOperation(AbstractInsnNode insn) throws AnalyzerException {
            if (insn.getOpcode() == Opcodes.NEW) {
                return this.created.computeIfAbsent(insn, key -> new Tracked(1));
            }
            return sized(this.basic.newOperation(insn));
        }

        @Override
        public Tracked copyOperation(AbstractInsnNode insn, Tracked value) {
            return value;
        }

        @Override
        public Tracked unaryOperation(AbstractInsnNode insn, Tracked value)
            throws AnalyzerException {
            return sized(this.basic.unaryOperation(insn, BasicValue.UNINITIALIZED_VALUE));
        }

        @Override
        public Tracked binaryOperation(AbstractInsnNode insn, Tracked value1, Tracked value2)
            throws AnalyzerException {
            return sized(this.basic.binaryOperation(insn, BasicValue.UNINITIALIZED_VALUE,
                BasicValue.UNINITIALIZED_VALUE));
        }

        @Override
        public Tracked ternaryOperation(AbstractInsnNode insn, Tracked value1, Tracked value2,
                                      Tracked value3) {
            return null;
        }

        @Override
        public Tracked naryOperation(AbstractInsnNode insn, List<? extends Tracked> values)
            throws AnalyzerException {
            return sized(this.basic.naryOperation(insn, List.of()));
        }

        @Override
        public void returnOperation(AbstractInsnNode insn, Tracked value, Tracked expected) {
        }

        // Two different objects meeting in one slot make it unusable as either, as in the
        // verifier; ONE is never paired with a constructor call.
        @Override
        public Tracked merge(Tracked value1, Tracked value2) {
            return value1 == value2 ? value1 : Tracked.ONE;
        }
    }

    private static final class TrackingFrame extends Frame<Tracked> {

        TrackingFrame(int numLocals, int numStack) {
            super(numLocals, numStack);
        }

        TrackingFrame(Frame<? extends Tracked> frame) {
            super(frame);
        }

        // The receiver of a constructor call made at this frame, or null for other instructions.
        static Tracked receiver(Frame<Tracked> frame, AbstractInsnNode insn) {
            if (insn.getOpcode() != Opcodes.INVOKESPECIAL
                || !"<init>".equals(((MethodInsnNode) insn).name)) {
                return null;
            }
            String desc = ((MethodInsnNode) insn).desc;
            return frame.getStack(frame.getStackSize() - Type.getArgumentTypes(desc).length - 1);
        }

        @Override
        public void execute(AbstractInsnNode insn, Interpreter<Tracked> interpreter)
            throws AnalyzerException {
            Tracked receiver = receiver(this, insn);
            super.execute(insn, interpreter);
            if (receiver == null || !receiver.uninitialized()) {
                return;
            }
            // Every copy of the object is initialized now.
            for (int i = 0; i < getLocals(); i++) {
                if (getLocal(i) == receiver) {
                    setLocal(i, Tracked.ONE);
                }
            }
            for (int i = 0; i < getStackSize(); i++) {
                if (getStack(i) == receiver) {
                    setStack(i, Tracked.ONE);
                }
            }
        }
    }
}
