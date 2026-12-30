package org.texboobcat.tessellate.compat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;

/**
 * Replaces a field that another mod's mixin adds to a Minecraft class, which our mixins cannot
 * shadow.
 */
public final class AddedFields {

    private static final Logger LOGGER = LoggerFactory.getLogger("tessellate/compat");

    private AddedFields() {
    }

    /** Returns false if the class has no such field, or its type differs. */
    public static boolean replace(Object owner, Class<?> declaring, String name, Class<?> type,
                                  Object value) {
        try {
            Field field = declaring.getDeclaredField(name);
            if (field.getType() != type) {
                return false;
            }
            field.setAccessible(true);
            field.set(owner, value);
            return true;
        } catch (NoSuchFieldException e) {
            return false;
        } catch (IllegalAccessException | RuntimeException e) {
            LOGGER.error("tessellate: could not replace {}.{}", declaring.getName(), name, e);
            return false;
        }
    }
}
