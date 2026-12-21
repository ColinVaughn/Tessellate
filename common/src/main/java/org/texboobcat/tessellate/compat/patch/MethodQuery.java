package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Selects methods of a target class by what survives remapping: names the target mod owns, the
 * runtime name of an overridden Minecraft method (via {@link Sym}), and argument types. Full
 * descriptors are avoided because their Minecraft class names differ between loaders.
 */
public final class MethodQuery {

    private final String label;
    private final Function<PatchContext, String> name;
    // Null matches any arguments.
    private final Function<PatchContext, Type[]> args;
    private final boolean includeSynthetic;

    private MethodQuery(String label, Function<PatchContext, String> name,
                        Function<PatchContext, Type[]> args, boolean includeSynthetic) {
        this.label = label;
        this.name = name;
        this.args = args;
        this.includeSynthetic = includeSynthetic;
    }

    /** Every non-synthetic method, constructors included. */
    public static MethodQuery any() {
        return new MethodQuery("*", context -> null, null, false);
    }

    /** Exact name match; for names the patched mod owns. */
    public static MethodQuery named(String name) {
        return new MethodQuery(name, context -> name, null, false);
    }

    /**
     * Methods overriding the Minecraft method behind a symbol, matched by runtime name (such as
     * {@code method_8320} on Fabric) and argument types. Arguments are matched because overloads
     * share a Mojang name but not an intermediary one.
     */
    public static MethodQuery overriding(Sym minecraftMethod) {
        return new MethodQuery("overrides " + minecraftMethod,
            context -> context.resolve(minecraftMethod).name(),
            context -> context.resolve(minecraftMethod).argumentTypes(), false);
    }

    /** Narrows the query to methods whose arguments are exactly these primitive or JDK types. */
    public MethodQuery args(Type... argumentTypes) {
        Type[] wanted = argumentTypes.clone();
        return new MethodQuery(this.label + describe(argumentTypes), this.name,
            context -> wanted, this.includeSynthetic);
    }

    /** Includes compiler-generated methods, such as lambda bodies. */
    public MethodQuery includingSynthetic() {
        return new MethodQuery(this.label, this.name, this.args, true);
    }

    List<MethodNode> select(ClassNode node, PatchContext context) {
        String wanted = this.name.apply(context);
        Type[] wantedArgs = this.args == null ? null : this.args.apply(context);
        List<MethodNode> result = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (!this.includeSynthetic && (method.access & Opcodes.ACC_SYNTHETIC) != 0) {
                continue;
            }
            if (wanted != null && !wanted.equals(method.name)) {
                continue;
            }
            if (wantedArgs != null) {
                Type[] actual = Type.getArgumentTypes(method.desc);
                if (!java.util.Arrays.equals(actual, wantedArgs)) {
                    continue;
                }
            }
            result.add(method);
        }
        return result;
    }

    private static String describe(Type[] types) {
        StringBuilder text = new StringBuilder("(");
        for (int i = 0; i < types.length; i++) {
            text.append(i == 0 ? "" : ", ").append(types[i].getClassName());
        }
        return text.append(')').toString();
    }

    @Override
    public String toString() {
        return this.label;
    }
}
