package org.texboobcat.tessellate.compat.patch;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The class hierarchy the redirect operations check widened hooks and factories against, as used
 * in-game: Mixin's {@code ClassInfo}, which reads JDK classes even without a Mixin environment.
 * The operations' own tests replace it with a stub, so this is where the real one is pinned down.
 */
class MixinHierarchyTest {

    @ParameterizedTest(name = "{0} <: {1} is {2}")
    @CsvSource({
        // Interfaces, which Mixin's hasSuperClass(.., true) never finds.
        "java/util/List, java/util/Collection, true",
        "java/util/ArrayList, java/util/List, true",
        "java/util/ArrayList, java/util/Collection, true",
        "java/util/HashMap, java/util/Map, true",
        "java/util/concurrent/ConcurrentHashMap, java/util/Map, true",
        "java/util/concurrent/ConcurrentHashMap, java/util/concurrent/ConcurrentMap, true",
        "java/util/LinkedHashMap, java/util/HashMap, true",
        "java/util/HashMap, java/util/AbstractMap, true",
        // Object, which findSuperClass never returns.
        "java/util/List, java/lang/Object, true",
        "java/util/HashMap, java/lang/Object, true",
        "java/util/HashMap, java/util/List, false",
        "java/util/Map, java/util/HashMap, false",
        "java/util/Collection, java/util/List, false",
        "java/util/HashMap, java/util/LinkedHashMap, false",
    })
    void answersForJdkTypes(String sub, String sup, boolean expected) {
        assertEquals(expected, RedirectCalls.mixinHierarchy(sub, sup));
    }

    @ParameterizedTest
    @CsvSource({"testmod/NotAClass, java/util/Map"})
    void aClassThatCannotBeReadIsUnknown(String sub, String sup) {
        assertNull(RedirectCalls.mixinHierarchy(sub, sup));
    }
}
