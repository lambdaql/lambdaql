package org.lambdaql.engine.sem;

import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.ManagedType;
import jakarta.persistence.metamodel.Metamodel;
import jakarta.persistence.metamodel.SingularAttribute;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link EntityModel} that reads the JPA {@link Metamodel}. Only standard JPA API is used
 * (no Hibernate internal classes). Results are cached.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
 * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model"}
 */
public final class JpaEntityModel implements EntityModel {

    private final Metamodel metamodel;
    private final Map<String, Optional<Property>> cache = new ConcurrentHashMap<>();

    /**
     * The answer of {@link #isEntity(Class)} by class. The metamodel answers "not an entity" with an exception, and
     * every bound value is checked on every query (D82), so asking it again each time cost about 0.7 µs per value
     * (benchmark, 2027-01-01).
     */
    private final Map<Class<?>, Boolean> entities = new ConcurrentHashMap<>();

    /**
     * The answer of {@link #idName(Class)} by entity class. A sorted and paged query adds the id as the last sort key
     * and asks for its name on every call; reading the metamodel each time cost about 0.2 µs (profile, 2027-01-01).
     */
    private final Map<Class<?>, Optional<String>> ids = new ConcurrentHashMap<>();

    /** Stands for an entity class whose id {@link #hasNoId} does not read. */
    private static final Object NO_ID_READER = new Object();

    /**
     * How {@link #hasNoId} reads the id of each entity class: the id field or getter (accessible), or
     * {@link #NO_ID_READER}. Found once per class, because Hibernate makes a new set of attributes on every
     * {@code getSingularAttributes()} call.
     */
    private final Map<Class<?>, Object> idReaders = new ConcurrentHashMap<>();

    /**
     * Creates a model that reads the given metamodel.
     *
     * @param metamodel the JPA metamodel, from {@code EntityManagerFactory.getMetamodel()}
     */
    public JpaEntityModel(Metamodel metamodel) {
        this.metamodel = metamodel;
    }

    /**
     * {@inheritDoc}
     *
     * <p>The answer is kept per class, so the metamodel is asked once per class.
     */
    @Override
    public boolean isEntity(Class<?> type) {
        Boolean known = entities.get(type);
        if (known != null) return known;
        boolean entity;
        try {
            metamodel.entity(type);
            entity = true;
        } catch (IllegalArgumentException e) {
            entity = false;
        }
        // putIfAbsent runs no lookup under the map lock, so a virtual thread is not held there
        entities.putIfAbsent(type, entity);
        return entity;
    }

    /** {@inheritDoc} */
    @Override
    public String entityName(Class<?> type) {
        return metamodel.entity(type).getName();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Property> property(Class<?> owner, String name) {
        return cache.computeIfAbsent(owner.getName() + "#" + name, k -> lookup(owner, name));
    }

    /** {@inheritDoc} */
    @Override
    public List<String> attributeNames(Class<?> embeddable) {
        try {
            return metamodel.managedType(embeddable).getAttributes().stream()
                    .map(Attribute::getName).sorted().toList();
        } catch (IllegalArgumentException e) {
            return List.of();
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>The answer is kept per class. A class that is not an entity is not kept, so it throws every time.
     */
    @Override
    public Optional<String> idName(Class<?> entity) {
        Optional<String> known = ids.get(entity);
        if (known != null) return known;
        Optional<String> id = readIdName(entity);
        // putIfAbsent runs no lookup under the map lock, so a virtual thread is not held there
        ids.putIfAbsent(entity, id);
        return id;
    }

    private Optional<String> readIdName(Class<?> entity) {
        EntityType<?> type = metamodel.entity(entity);
        if (!type.hasSingleIdAttribute()) return Optional.empty();
        return type.getSingularAttributes().stream()
                .filter(SingularAttribute::isId)
                .map(Attribute::getName)
                .findFirst();
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasNoId(Object entity) {
        // a proxy class is not in the metamodel, and a proxy always has an id
        if (entity == null || !isEntity(entity.getClass())) return false;
        Object reader = idReaders.get(entity.getClass());
        if (reader == null) {
            reader = idReader(entity.getClass());
            idReaders.putIfAbsent(entity.getClass(), reader);   // no lookup under the map lock (virtual threads)
        }
        try {
            if (reader instanceof java.lang.reflect.Field f) return f.get(entity) == null;
            if (reader instanceof java.lang.reflect.Method method) return method.invoke(entity) == null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return false;       // cannot read it: Hibernate decides
        }
        return false;
    }

    /**
     * Finds how {@link #hasNoId} reads the id of an entity class: the field or getter of its single id attribute, made
     * accessible, or {@link #NO_ID_READER} when the class has no single id or the member cannot be made accessible.
     *
     * @param entity an entity class of the metamodel
     * @return the {@link java.lang.reflect.Field} or {@link java.lang.reflect.Method}, or {@link #NO_ID_READER}
     */
    private Object idReader(Class<?> entity) {
        EntityType<?> type = metamodel.entity(entity);
        if (!type.hasSingleIdAttribute()) return NO_ID_READER;
        for (SingularAttribute<?, ?> a : type.getSingularAttributes()) {
            if (!a.isId()) continue;
            try {
                java.lang.reflect.Member m = a.getJavaMember();
                if (m instanceof java.lang.reflect.Field || m instanceof java.lang.reflect.Method) {
                    ((java.lang.reflect.AccessibleObject) m).setAccessible(true);
                    return m;
                }
            } catch (RuntimeException e) {
                return NO_ID_READER;   // cannot read it: Hibernate decides
            }
            return NO_ID_READER;
        }
        return NO_ID_READER;
    }

    /** {@inheritDoc} */
    @Override
    public boolean versioned(Class<?> entity) {
        return metamodel.entity(entity).hasVersionAttribute();
    }

    @Override
    public java.util.Optional<String> versionName(Class<?> entity) {
        return metamodel.entity(entity).getSingularAttributes().stream()
                .filter(SingularAttribute::isVersion).map(a -> a.getName()).findFirst();
    }

    private Optional<Property> lookup(Class<?> owner, String name) {
        ManagedType<?> type;
        try {
            type = metamodel.managedType(owner);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        Attribute<?, ?> attr;
        try {
            attr = type.getAttribute(name);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        Kind kind = switch (attr.getPersistentAttributeType()) {
            case BASIC -> Kind.BASIC;
            case EMBEDDED -> Kind.EMBEDDED;
            case MANY_TO_ONE, ONE_TO_ONE -> Kind.ASSOCIATION;
            default -> Kind.COLLECTION;
        };
        boolean id = attr instanceof SingularAttribute<?, ?> s && s.isId();
        Class<?> javaType = box(attr.getJavaType());
        boolean primitive = attr.getJavaType().isPrimitive();
        boolean optional = !(attr instanceof SingularAttribute<?, ?> s2) || s2.isOptional();
        boolean nonNull = id || primitive || (!optional && kind == Kind.BASIC);
        if (kind == Kind.ASSOCIATION && type instanceof EntityType<?>) {
            nonNull = !optional;
        }
        boolean version = attr instanceof SingularAttribute<?, ?> s && s.isVersion();
        return Optional.of(new Property(name, javaType, kind, id, nonNull, version));
    }

    /**
     * Returns the wrapper class for a primitive class.
     *
     * @param c a class
     * @return {@code Integer.class} for {@code int.class} and so on; other classes unchanged
     */
    static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == float.class) return Float.class;
        if (c == boolean.class) return Boolean.class;
        if (c == short.class) return Short.class;
        if (c == byte.class) return Byte.class;
        if (c == char.class) return Character.class;
        return c;
    }
}
