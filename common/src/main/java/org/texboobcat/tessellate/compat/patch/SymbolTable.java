package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Minecraft member references read back from Tessellate's own compiled bytecode, so they match
 * the running game's namespace.
 *
 * A symbol class is never loaded. Each static method is one symbol whose body makes exactly one
 * call or field access:
 *
 * <pre>{@code
 * static Object levelGetChunk(Level level) { return level.getChunk(0, 0); }
 * }</pre>
 *
 * Loom remaps the class with the rest of the jar, so reading it as a resource yields
 * {@code net/minecraft/world/level/Level.getChunk} on NeoForge and
 * {@code net/minecraft/class_1937.method_8497} on Fabric. Patches never spell Minecraft names as
 * strings, which lets one patch work on both loaders.
 */
public final class SymbolTable {

    private static final Map<String, SymbolTable> CACHE = new ConcurrentHashMap<>();
    private static volatile Function<String, byte[]> source = SymbolTable::readClass;

    private final String className;
    private final Map<String, MemberRef> symbols;

    private SymbolTable(String className, Map<String, MemberRef> symbols) {
        this.className = className;
        this.symbols = symbols;
    }

    /** The symbols declared by a class, given by its binary name (dots or slashes). */
    public static SymbolTable of(String className) {
        String internal = className.replace('.', '/');
        return CACHE.computeIfAbsent(internal, SymbolTable::load);
    }

    static SymbolTable fromClass(ClassNode node) {
        Map<String, MemberRef> symbols = new LinkedHashMap<>();
        for (MethodNode method : node.methods) {
            if (method.name.startsWith("<") || method.name.startsWith("lambda$")) {
                continue;
            }
            if (symbols.put(method.name, onlyReference(node, method)) != null) {
                throw new IllegalStateException("symbol " + node.name + "." + method.name
                    + " is overloaded; symbol names must be unique");
            }
        }
        return new SymbolTable(node.name, Collections.unmodifiableMap(symbols));
    }

    private static MemberRef onlyReference(ClassNode node, MethodNode method) {
        MemberRef found = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (!(insn instanceof MethodInsnNode) && !(insn instanceof FieldInsnNode)) {
                continue;
            }
            if (found != null) {
                throw new IllegalStateException("symbol " + node.name + "." + method.name
                    + " must make exactly one call or field access");
            }
            found = MemberRef.of(insn);
        }
        if (found == null) {
            throw new IllegalStateException("symbol " + node.name + "." + method.name
                + " makes no call or field access");
        }
        return found;
    }

    private static SymbolTable load(String internalName) {
        ClassNode node = new ClassNode();
        new ClassReader(source.apply(internalName)).accept(node, ClassReader.SKIP_FRAMES);
        return fromClass(node);
    }

    /**
     * Reads symbol classes through {@code classBytes} (internal name to class file) instead of
     * the classpath, or from the classpath again when null. Lets the compatibility audit check
     * patches against another loader's names.
     */
    static void useSource(Function<String, byte[]> classBytes) {
        source = classBytes == null ? SymbolTable::readClass : classBytes;
        CACHE.clear();
    }

    private static byte[] readClass(String internalName) {
        String resource = internalName + ".class";
        ClassLoader[] loaders = {SymbolTable.class.getClassLoader(),
            Thread.currentThread().getContextClassLoader()};
        for (ClassLoader loader : loaders) {
            if (loader == null) {
                continue;
            }
            try (InputStream in = loader.getResourceAsStream(resource)) {
                if (in != null) {
                    return in.readAllBytes();
                }
            } catch (IOException e) {
                throw new IllegalStateException("could not read symbol class " + internalName, e);
            }
        }
        throw new IllegalStateException("symbol class " + internalName + " is not on the classpath");
    }

    public MemberRef get(String symbol) {
        MemberRef ref = this.symbols.get(symbol);
        if (ref == null) {
            throw new IllegalArgumentException("no symbol " + symbol + " in " + this.className);
        }
        return ref;
    }

    public Map<String, MemberRef> all() {
        return this.symbols;
    }

    public String className() {
        return this.className;
    }
}
