package org.texboobcat.tessellate.compat.patch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * A class hierarchy read from class files, never loading a class: the compat audit's stand-in for
 * Mixin's {@code ClassInfo}, which answers the same questions in game. Names are internal names.
 *
 * A class whose file is not found is unknown, and recorded in {@link #unknown()}. A question
 * whose answer depends on one gets no answer ({@code null}) rather than a guess; what to do then is
 * up to the caller.
 */
final class ClassHierarchy {

    static final String OBJECT = "java/lang/Object";

    private final Function<String, Header> source;
    private final Map<String, Optional<Header>> headers = new ConcurrentHashMap<>();
    private final Set<String> unknown = new ConcurrentSkipListSet<>();

    /** What the hierarchy needs from one class file. */
    record Header(String superName, List<String> interfaces, boolean isInterface) {

        static Header read(byte[] bytes) {
            ClassReader reader = new ClassReader(bytes);
            return new Header(reader.getSuperName(), List.of(reader.getInterfaces()),
                (reader.getAccess() & Opcodes.ACC_INTERFACE) != 0);
        }

        Header rename(UnaryOperator<String> names) {
            return new Header(this.superName == null ? null : names.apply(this.superName),
                this.interfaces.stream().map(names).toList(), this.isInterface);
        }
    }

    // Whether a walk up from a class met the type it looked for, and whether it saw every class.
    private record Walk(boolean found, boolean complete) {
    }

    /** @param source the header of a class by internal name, or null if it has no class file */
    ClassHierarchy(Function<String, Header> source) {
        this.source = source;
    }

    /** Class files on a loader's class path, the JDK's included. Cached: they never change. */
    static Function<String, Header> resources(ClassLoader loader) {
        Map<String, Optional<Header>> cache = new ConcurrentHashMap<>();
        return name -> cache.computeIfAbsent(name, key -> Optional.ofNullable(resource(loader, key)))
            .orElse(null);
    }

    /** The given class files first (a mod jar's), then the fallback. */
    static Function<String, Header> classes(Map<String, byte[]> classes,
                                            Function<String, Header> fallback) {
        return name -> {
            byte[] bytes = classes.get(name);
            return bytes != null ? Header.read(bytes) : fallback.apply(name);
        };
    }

    private static Header resource(ClassLoader loader, String name) {
        try (InputStream in = loader.getResourceAsStream(name + ".class")) {
            return in == null ? null : Header.read(in.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The class's header, or null (and recorded) if it has no class file. */
    Header header(String name) {
        Header header = this.headers.computeIfAbsent(name,
            key -> Optional.ofNullable(this.source.apply(key))).orElse(null);
        if (header == null) {
            this.unknown.add(name);
        }
        return header;
    }

    /** Classes asked about that have no class file, in name order. */
    Set<String> unknown() {
        return Collections.unmodifiableSet(this.unknown);
    }

    /**
     * Whether {@code sub} is {@code sup} or extends or implements it, directly or not; null if
     * that depends on a class with no class file.
     */
    Boolean isSubtype(String sub, String sup) {
        if (sub.equals(sup) || OBJECT.equals(sup)) {
            return true;
        }
        Walk walk = this.walk(sub, sup);
        return walk.found() ? Boolean.TRUE : walk.complete() ? Boolean.FALSE : null;
    }

    /** Whether every supertype has a class file, so every hierarchy question has an answer. */
    boolean isComplete(String name) {
        return this.walk(name, null).complete();
    }

    private Walk walk(String from, String target) {
        Deque<String> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.add(from);
        boolean complete = true;
        while (!pending.isEmpty()) {
            String name = pending.pop();
            if (name.equals(target)) {
                return new Walk(true, complete);
            }
            if (!seen.add(name)) {
                continue;
            }
            Header header = this.header(name);
            if (header == null) {
                complete = false;
                continue;
            }
            if (header.superName() != null) {
                pending.add(header.superName());
            }
            pending.addAll(header.interfaces());
        }
        return new Walk(false, complete);
    }

    /**
     * The nearest common superclass, as {@link ClassWriter#getCommonSuperClass} computes it for
     * stack map frames: one of the two if it is the other's supertype, otherwise the closest
     * shared superclass, and {@code Object} for an interface or a class with no class file.
     */
    String commonSuperClass(String first, String second) {
        if (Boolean.TRUE.equals(this.isSubtype(second, first))) {
            return first;
        }
        if (Boolean.TRUE.equals(this.isSubtype(first, second))) {
            return second;
        }
        Header header = this.header(first);
        Header other = this.header(second);
        if (header == null || other == null || header.isInterface() || other.isInterface()) {
            return OBJECT;
        }
        for (String type = header.superName(); type != null; ) {
            if (Boolean.TRUE.equals(this.isSubtype(second, type))) {
                return type;
            }
            Header next = this.header(type);
            type = next == null ? null : next.superName();
        }
        return OBJECT;
    }

    /** A writer that takes frame merges from this hierarchy, as Mixin's does from ClassInfo. */
    ClassWriter classWriter(int flags) {
        return new ClassWriter(flags) {
            @Override
            protected String getCommonSuperClass(String first, String second) {
                return ClassHierarchy.this.commonSuperClass(first, second);
            }
        };
    }
}
