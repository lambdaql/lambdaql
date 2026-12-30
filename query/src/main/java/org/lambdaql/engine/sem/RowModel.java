package org.lambdaql.engine.sem;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An entity model that also knows the row types of derived tables and CTEs (ROADMAP M8-2, J5): Java records and
 * Kotlin data classes. Their components are columns, so {@code r.total()} (Kotlin {@code r.total}) reads the column
 * {@code total} of the derived table. Everything else goes to the JPA model.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DerivedQueryTest.java">DerivedQueryTest</a>):
 * {@snippet class="org.lambdaql.query.DerivedQueryTest" region="derived"}
 */
public final class RowModel implements EntityModel {

    private final EntityModel jpa;
    private final Set<Class<?>> rows = ConcurrentHashMap.newKeySet();

    /**
     * Wraps the JPA model.
     *
     * @param jpa the JPA entity model
     */
    public RowModel(EntityModel jpa) {
        this.jpa = jpa;
    }

    /** Names that at least one supported database refuses as a plain column name. */
    private static final Set<String> RESERVED = Set.of("""
            access add all alter and any array as asc audit between by case char check cluster column comment
            condition constraint create cross cume_dist current date day decimal default delete dense_rank desc
            distinct drop else end except exists fetch file float for foreign from full function grant group groups
            having hour if in increment index initial inner insert integer intersect interval is join key keys kill
            lag lateral lead leave left level like limit lock long loop match minus minute mode month natural not
            ntile null number of offset on option or order over percent_rank primary public range rank raw read
            recursive references release repeat replace resource revoke right row row_number rowid rownum rows schema
            second select session set share show signal size some sql ssl start synonym sysdate system table then
            time timestamp to trigger uid union unique update usage user using value values varchar view when where
            window with write year """.trim().split("\\s+"));

    /**
     * Gives the column name of a component in a derived table or CTE. It is the component name, with {@code _} at the end
     * when a database reserves the word: Hibernate writes the name without quotes, and {@code rank} fails on MySQL.
     *
     * <p>Example: {@code customerId} stays {@code customerId}; {@code rank} becomes {@code rank_}.
     *
     * @param component the name of a record component or property
     * @return the column name in the HQL and the SQL
     */
    public static String columnName(String component) {
        return RESERVED.contains(component.toLowerCase(java.util.Locale.ROOT)) ? component + "_" : component;
    }

    /**
     * Registers a row type of a derived table or CTE.
     *
     * @param row a record or Kotlin data class
     */
    public void register(Class<?> row) {
        rows.add(row);
    }

    @Override
    public boolean isRow(Class<?> type) {
        return rows.contains(type);
    }

    @Override
    public boolean isEntity(Class<?> type) {
        return rows.contains(type) || jpa.isEntity(type);
    }

    @Override
    public String entityName(Class<?> type) {
        return rows.contains(type) ? type.getSimpleName() : jpa.entityName(type);
    }

    @Override
    public Optional<Property> property(Class<?> owner, String name) {
        if (!rows.contains(owner)) return jpa.property(owner, name);
        if (owner.isRecord()) {
            for (RecordComponent c : owner.getRecordComponents()) {
                if (c.getName().equals(name)) return Optional.of(new Property(name, box(c.getType()), Kind.BASIC, false, false));
            }
            return Optional.empty();
        }
        for (Field f : owner.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && f.getName().equals(name)) {
                return Optional.of(new Property(name, box(f.getType()), Kind.BASIC, false, false));
            }
        }
        return Optional.empty();
    }

    @Override
    public List<String> attributeNames(Class<?> embeddable) {
        return jpa.attributeNames(embeddable);
    }

    @Override
    public Optional<String> idName(Class<?> entity) {
        return rows.contains(entity) ? Optional.empty() : jpa.idName(entity);
    }

    @Override
    public boolean hasNoId(Object entity) {
        return jpa.hasNoId(entity);
    }

    @Override
    public boolean versioned(Class<?> entity) {
        return !rows.contains(entity) && jpa.versioned(entity);
    }

    @Override
    public java.util.Optional<String> versionName(Class<?> entity) {
        return rows.contains(entity) ? java.util.Optional.empty() : jpa.versionName(entity);
    }

    private static Class<?> box(Class<?> c) {
        if (!c.isPrimitive()) return c;
        if (c == int.class) return Integer.class;
        if (c == long.class) return Long.class;
        if (c == double.class) return Double.class;
        if (c == boolean.class) return Boolean.class;
        if (c == float.class) return Float.class;
        if (c == short.class) return Short.class;
        return c;
    }
}
