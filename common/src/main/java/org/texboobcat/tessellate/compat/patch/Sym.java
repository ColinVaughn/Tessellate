package org.texboobcat.tessellate.compat.patch;

/**
 * A named entry in a {@link SymbolTable}, resolved when a patch runs so that defining a patch
 * never reads a class file.
 */
public record Sym(String table, String name) {

    // Takes the table's name, not its Class: a class literal would load the symbol class, and
    // through it Minecraft classes, while mixins are still being applied.
    public static Sym of(String table, String name) {
        return new Sym(table, name);
    }

    MemberRef resolve() {
        return SymbolTable.of(this.table).get(this.name);
    }

    @Override
    public String toString() {
        return this.table.substring(this.table.lastIndexOf('.') + 1) + "#" + this.name;
    }
}
