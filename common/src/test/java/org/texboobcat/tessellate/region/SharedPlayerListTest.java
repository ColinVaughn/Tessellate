package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SharedPlayerListTest {

    @Test
    void aLoopByIndexOutlivesARemoval() {
        SharedPlayerList<String> players = new SharedPlayerList<>();
        players.add("a");
        players.add("b");
        int last = players.size() - 1;

        players.remove("b");

        assertEquals("b", players.get(last));
        players.remove(0);
        assertEquals("a", players.get(0));
    }

    @Test
    void aLoopSeesThePlayersFromItsStart() {
        SharedPlayerList<String> players = new SharedPlayerList<>();
        players.addAll(List.of("a", "b"));
        Iterator<String> loop = players.iterator();

        players.add("c");
        players.remove("a");

        assertEquals("a", loop.next());
        assertEquals("b", loop.next());
        assertFalse(loop.hasNext());
    }

    @Test
    void anIndexThatNeverWasStillFails() {
        SharedPlayerList<String> players = new SharedPlayerList<>();
        players.add("a");
        players.remove("nobody");

        assertThrows(IndexOutOfBoundsException.class, () -> players.get(1));
        assertThrows(IndexOutOfBoundsException.class, () -> players.get(-1));
    }
}
