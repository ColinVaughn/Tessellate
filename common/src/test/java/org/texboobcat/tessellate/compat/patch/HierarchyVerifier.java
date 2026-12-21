package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.SimpleVerifier;

import java.util.Set;

/**
 * ASM's {@link SimpleVerifier}, answering its type questions from a {@link ClassHierarchy} instead
 * of loading classes. Checks what the JVM checks when it loads a class: each value used as a
 * receiver, argument, field or return value is of a type that fits there.
 *
 * As in the JVM, any class fits where an interface is expected (the JVM checks that at the
 * call instead). A type the hierarchy cannot place, such as a dependency of the audited mod that is
 * on neither its jar nor the class path, is assumed to fit and left in the hierarchy's
 * {@link ClassHierarchy#unknown()}; the audit reports those rather than failing on them.
 */
final class HierarchyVerifier extends SimpleVerifier {

    // Arrays fit these besides Object.
    private static final Set<String> ARRAY_INTERFACES =
        Set.of("java/lang/Cloneable", "java/io/Serializable");

    private final ClassHierarchy hierarchy;

    HierarchyVerifier(ClassHierarchy hierarchy, ClassNode owner) {
        super(Opcodes.ASM9, Type.getObjectType(owner.name),
            owner.superName == null ? null : Type.getObjectType(owner.superName),
            owner.interfaces.stream().map(Type::getObjectType).toList(),
            (owner.access & Opcodes.ACC_INTERFACE) != 0);
        this.hierarchy = hierarchy;
    }

    @Override
    protected boolean isSubTypeOf(BasicValue value, BasicValue expected) {
        Type expectedType = expected.getType();
        if (!isReference(expectedType)) {
            return super.isSubTypeOf(value, expected);
        }
        Type type = value.getType();
        return isReference(type) && !Boolean.FALSE.equals(this.fits(expectedType, type));
    }

    // Whether a value of type `from` may be used as a `to`, as the JVM's isJavaAssignable; null
    // if that depends on a class the hierarchy has no file for.
    private Boolean fits(Type to, Type from) {
        if (from.equals(NULL_TYPE) || to.equals(from)) {
            return true;
        }
        if (to.getSort() == Type.OBJECT) {
            return this.fitsClass(to.getInternalName(), from);
        }
        if (from.getSort() != Type.ARRAY) {
            return false;
        }
        Type toElement = componentOf(to);
        Type fromElement = componentOf(from);
        return isReference(toElement) && isReference(fromElement)
            ? this.fits(toElement, fromElement) : toElement.equals(fromElement);
    }

    private Boolean fitsClass(String to, Type from) {
        if (ClassHierarchy.OBJECT.equals(to)) {
            return true;
        }
        if (from.getSort() == Type.ARRAY) {
            return ARRAY_INTERFACES.contains(to);
        }
        ClassHierarchy.Header expected = this.hierarchy.header(to);
        if (expected == null) {
            // It may be an interface, which takes anything.
            return null;
        }
        if (expected.isInterface()) {
            return true;
        }
        return this.hierarchy.isSubtype(from.getInternalName(), to);
    }

    @Override
    protected boolean isAssignableFrom(Type type1, Type type2) {
        // Used by merge only, once both types are known to the hierarchy, so it must be exact.
        if (type1.equals(type2)) {
            return true;
        }
        if (type1.getSort() == Type.ARRAY && type2.getSort() == Type.ARRAY) {
            Type element1 = componentOf(type1);
            Type element2 = componentOf(type2);
            return isReference(element1) && isReference(element2)
                ? this.isAssignableFrom(element1, element2) : element1.equals(element2);
        }
        if (type1.getSort() != Type.OBJECT) {
            return false;
        }
        if (type2.getSort() == Type.ARRAY) {
            return ClassHierarchy.OBJECT.equals(type1.getInternalName())
                || ARRAY_INTERFACES.contains(type1.getInternalName());
        }
        return !Boolean.FALSE.equals(this.hierarchy.isSubtype(type2.getInternalName(),
            type1.getInternalName()));
    }

    @Override
    public BasicValue merge(BasicValue value1, BasicValue value2) {
        // The JVM would merge to a supertype this hierarchy cannot compute. Keep the value whose
        // supertypes are not all known: every later check on it then either holds or is unknown,
        // so a missing class never turns into a reported error.
        if (!value1.equals(value2) && isReference(value1.getType())
            && isReference(value2.getType())) {
            if (this.isIncomplete(value1.getType())) {
                return value1;
            }
            if (this.isIncomplete(value2.getType())) {
                return value2;
            }
        }
        return super.merge(value1, value2);
    }

    private boolean isIncomplete(Type type) {
        Type element = type.getSort() == Type.ARRAY ? type.getElementType() : type;
        return element.getSort() == Type.OBJECT && !element.equals(NULL_TYPE)
            && !this.hierarchy.isComplete(element.getInternalName());
    }

    @Override
    protected boolean isInterface(Type type) {
        ClassHierarchy.Header header = this.hierarchy.header(type.getInternalName());
        return header != null && header.isInterface();
    }

    @Override
    protected Type getSuperClass(Type type) {
        ClassHierarchy.Header header = this.hierarchy.header(type.getInternalName());
        if (header == null) {
            return Type.getObjectType(ClassHierarchy.OBJECT);
        }
        return header.superName() == null ? null : Type.getObjectType(header.superName());
    }

    /** Never called: every method that would load a class is overridden. */
    @Override
    protected Class<?> getClass(Type type) {
        throw new UnsupportedOperationException("the audit loads no classes: " + type);
    }

    private static boolean isReference(Type type) {
        return type != null && (type.getSort() == Type.OBJECT || type.getSort() == Type.ARRAY);
    }

    // One dimension down, unlike Type.getElementType, which strips them all.
    private static Type componentOf(Type array) {
        return Type.getType(array.getDescriptor().substring(1));
    }
}
