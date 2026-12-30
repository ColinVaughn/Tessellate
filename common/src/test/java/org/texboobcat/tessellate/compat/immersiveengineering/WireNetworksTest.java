package org.texboobcat.tessellate.compat.immersiveengineering;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;

class WireNetworksTest {

    @Test
    void eachLevelKeepsItsOwnNetwork() {
        Object overworld = new Object();
        Object nether = new Object();
        Object first = new Object();
        Object second = new Object();
        assertSame(first, WireNetworks.get(overworld, () -> first));
        assertSame(second, WireNetworks.get(nether, () -> second));
        assertSame(first, WireNetworks.get(overworld, Object::new));
        assertSame(second, WireNetworks.get(nether, Object::new));
    }
}
