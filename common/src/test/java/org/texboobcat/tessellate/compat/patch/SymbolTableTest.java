package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SymbolTableTest {

    @Test
    void readsSableSymbolsWithoutLoadingThem() {
        SymbolTable table = SymbolTable.of("org.texboobcat.tessellate.compat.sable.SableSymbols");

        MemberRef getChunk = table.get("levelGetChunk");
        assertEquals("net/minecraft/world/level/Level", getChunk.owner());
        assertEquals("getChunk", getChunk.name());
        assertEquals("(II)Lnet/minecraft/world/level/chunk/LevelChunk;", getChunk.desc());
        assertEquals(Opcodes.INVOKEVIRTUAL, getChunk.opcode());

        MemberRef hook = table.get("hookGetChunk");
        assertEquals(Opcodes.INVOKESTATIC, hook.opcode());
        assertEquals("org/texboobcat/tessellate/compat/sable/SableHooks", hook.owner());

        assertEquals("net/minecraft/server/level/ServerLevel",
            table.get("serverLevelGetBlockState").owner());
    }

    @Test
    void unknownSymbolNamesTheTable() {
        SymbolTable table = SymbolTable.of("org.texboobcat.tessellate.compat.sable.SableSymbols");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> table.get("missing"));
        assertEquals("no symbol missing in org/texboobcat/tessellate/compat/sable/SableSymbols",
            error.getMessage());
    }

    @Test
    void symbolMustMakeExactlyOneReference() {
        assertThrows(IllegalStateException.class, () -> SymbolTable.fromClass(
            symbolClass(new MethodInsnNode(Opcodes.INVOKESTATIC, "a/B", "c", "()V"),
                new MethodInsnNode(Opcodes.INVOKESTATIC, "a/B", "d", "()V"))));
        assertThrows(IllegalStateException.class, () -> SymbolTable.fromClass(symbolClass()));
    }

    private static ClassNode symbolClass(MethodInsnNode... calls) {
        ClassNode node = new ClassNode();
        node.name = "test/Symbols";
        MethodNode method = new MethodNode(Opcodes.ACC_STATIC, "symbol", "()V", null, null);
        for (MethodInsnNode call : calls) {
            method.instructions.add(call);
        }
        method.instructions.add(new InsnNode(Opcodes.RETURN));
        node.methods.add(method);
        return node;
    }
}
