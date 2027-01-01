package org.lambdaql.engine.sem;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Reads one property of a captured value object, when a value object comparison is written column by column
 * (ROADMAP D48, B6): {@code o.getAddress().equals(addr)} becomes {@code city = :p1 and zip = :p2}, and the values
 * come from {@code addr} when the query runs. A null value object gives null for every property, so each part is
 * compared with NULL (the SQL meaning). Not public API; called by the value evaluator.
 */
public final class EmbeddedValues {

    private EmbeddedValues() {
    }

    /** Stands for a property that has no getter and no field. */
    private static final Object NONE = new Object();

    /**
     * The reader of each property, by value object class and property name: a {@link Method}, a {@link Field}, or
     * {@link #NONE}. Found once, so a record or a class with fields only does not make a {@code NoSuchMethodException}
     * on every call. A {@code ClassValue}, so the entries go away with the class.
     */
    private static final ClassValue<ConcurrentHashMap<String, Object>> READERS = new ClassValue<>() {
        @Override
        protected ConcurrentHashMap<String, Object> computeValue(Class<?> type) {
            return new ConcurrentHashMap<>();
        }
    };

    /**
     * Returns one property of a value object.
     *
     * <p>Example: {@code property(new Address("Seoul", "04524"), "city")} gives {@code "Seoul"}.
     *
     * @param owner the value object, or null
     * @param name  the property name
     * @return the property value, or null when {@code owner} is null
     * @throws IllegalStateException if the class has no such property, or the getter fails
     */
    public static Object property(Object owner, String name) {
        if (owner == null) return null;
        Class<?> type = owner.getClass();
        ConcurrentHashMap<String, Object> readers = READERS.get(type);
        Object reader = readers.get(name);
        if (reader == null) {
            reader = find(type, name);
            readers.putIfAbsent(name, reader);
        }
        try {
            if (reader instanceof Method m) return m.invoke(owner);
            if (reader instanceof Field f) return f.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(org.lambdaql.i18n.LqlMessage.INTERNAL_ERROR.format(e), e);
        }
        throw new IllegalStateException(org.lambdaql.i18n.LqlMessage.PROPERTY_NOT_FOUND.format(type.getSimpleName() + "." + name));
    }

    /**
     * Finds the reader of a property: in each class from {@code type} up, a declared method {@code getX}, {@code isX}
     * or {@code x}, else a declared field {@code x}. The methods of a class are looked at without exceptions.
     *
     * @param type the class of the value object
     * @param name the property name
     * @return the method or field (access already asked for), or {@link #NONE}
     */
    private static Object find(Class<?> type, String name) {
        String cap = Character.toUpperCase(name.charAt(0)) + name.substring(1);
        String[] getters = {"get" + cap, "is" + cap, name};
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            Method[] declared = c.getDeclaredMethods();
            for (String getter : getters) {
                Method m = noArgs(declared, getter);
                if (m != null) {
                    m.trySetAccessible();
                    return m;
                }
            }
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    f.trySetAccessible();
                    return f;
                }
            }
        }
        return NONE;
    }

    /**
     * The declared method with a name and no parameters, as {@link Class#getDeclaredMethod} finds it: of several (a
     * bridge method for a covariant return type), the one with the most specific return type.
     */
    private static Method noArgs(Method[] declared, String name) {
        Method found = null;
        for (Method m : declared) {
            if (m.getParameterCount() != 0 || !m.getName().equals(name)) continue;
            if (found == null || found.getReturnType().isAssignableFrom(m.getReturnType())) found = m;
        }
        return found;
    }
}
