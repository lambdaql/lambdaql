package org.lambdaql.engine.sem;

import java.util.List;
import java.util.Optional;

/**
 * Information about entity properties that the semantic step needs.
 * <p>
 * The main version is {@link JpaEntityModel} (it reads the JPA Metamodel).
 * Tests can use a small fake version.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
 * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model"}
 */
public interface EntityModel {

    /**
     * What kind of property it is.
     */
    enum Kind {
        /** A simple value column (number, string, date, enum, boolean ...). */
        BASIC,
        /** An {@code @Embedded} value object; its fields are in the same table. */
        EMBEDDED,
        /** A to-one association ({@code @ManyToOne}, {@code @OneToOne}); it needs a join. */
        ASSOCIATION,
        /** A collection ({@code @OneToMany}, {@code @ManyToMany}, {@code @ElementCollection}); not supported in paths. */
        COLLECTION
    }

    /**
     * One property of an entity or embeddable.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
     * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model"}
     * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model-id"}
     *
     * @param name     property name in HQL, for example {@code customer}
     * @param javaType Java type of the value (boxed for primitives); for associations the target entity class
     * @param kind     the kind of property
     * @param id       {@code true} if this is the {@code @Id}
     * @param nonNull  {@code true} if the column can never be NULL (id, primitive type, {@code optional = false})
     * @param version  {@code true} if this is the {@code @Version} column (it cannot be assigned, U15)
     */
    record Property(String name, Class<?> javaType, Kind kind, boolean id, boolean nonNull, boolean version) {

        /**
         * A property that is not a {@code @Version} column.
         *
         * <p>Example: {@code new Property("status", Integer.class, Kind.BASIC, false, true)}.
         *
         * @param name     property name in HQL
         * @param javaType Java type of the value
         * @param kind     the kind of property
         * @param id       {@code true} if this is the {@code @Id}
         * @param nonNull  {@code true} if the column can never be NULL
         */
        public Property(String name, Class<?> javaType, Kind kind, boolean id, boolean nonNull) {
            this(name, javaType, kind, id, nonNull, false);
        }
    }

    /**
     * Checks if a class is a managed entity.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
     * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model"}
     *
     * @param type a class
     * @return {@code true} if it is an {@code @Entity}
     */
    boolean isEntity(Class<?> type);

    /**
     * Returns the entity name used in HQL.
     *
     * @param type an entity class
     * @return the entity name, for example {@code Order}
     * @throws IllegalArgumentException if the class is not an entity
     */
    String entityName(Class<?> type);

    /**
     * Finds a property of an entity or embeddable class.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
     * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model"}
     *
     * @param owner the entity or embeddable class
     * @param name  property name, for example {@code price}
     * @return the property, or empty if there is no such property
     */
    Optional<Property> property(Class<?> owner, String name);

    /**
     * Returns the property names of an embeddable class, in name order. Used to write a value object comparison
     * column by column (ROADMAP D48, B6): {@code o.getAddress().equals(addr)} becomes
     * {@code address.city = :p1 and address.zip = :p2}.
     *
     * <p>Example: for {@code @Embeddable class Address { String city; String zip; }} this returns
     * {@code [city, zip]}.
     *
     * @param embeddable an {@code @Embeddable} class
     * @return the property names; empty if the class is not known
     */
    default List<String> attributeNames(Class<?> embeddable) {
        return List.of();
    }

    /**
     * Checks if an entity object has no id yet: it was never saved. Hibernate cannot bind such an entity as a
     * parameter, so a comparison with it is refused before the query runs (ROADMAP D82).
     *
     * <p>Example: {@code new Order()} with a generated id gives {@code true}; an order read from the database gives
     * {@code false}. A proxy, an object that is not an entity, and an entity with a composite id give {@code false}.
     *
     * @param entity a captured object
     * @return {@code true} if it is an entity whose single id is {@code null}
     */
    default boolean hasNoId(Object entity) {
        return false;
    }

    /**
     * Checks if a class is the row type of a derived table or CTE (a record or Kotlin data class registered for a
     * query), not an entity.
     *
     * @param type a class
     * @return {@code true} for a registered row type
     */
    default boolean isRow(Class<?> type) {
        return false;
    }

    /**
     * Returns the name of the {@code @Id} property of an entity.
     * Used to add a tie-breaker key when a sorted query is paged (ROADMAP S9).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/engine/sem/JpaEntityModelTest.java">JpaEntityModelTest</a>):
     * {@snippet class="org.lambdaql.engine.sem.JpaEntityModelTest" region="entity-model-id"}
     *
     * @param entity an entity class
     * @return the id property name, for example {@code id}; empty for a composite id ({@code @IdClass})
     */
    Optional<String> idName(Class<?> entity);

    /**
     * Checks if an entity has a {@code @Version} property. Then UPDATE is rendered as {@code update versioned},
     * so Hibernate also increases the version (ROADMAP M10).
     *
     * @param entity an entity class
     * @return {@code true} if the entity has a version property
     */
    boolean versioned(Class<?> entity);

    /**
     * The name of the {@code @Version} property of an entity. An upsert raises it in its update part.
     *
     * <p>Example: {@code versionName(VOrder.class)} gives {@code version}.
     *
     * @param entity the entity class
     * @return the property name, or empty without a version
     */
    default Optional<String> versionName(Class<?> entity) {
        return Optional.empty();
    }
}
