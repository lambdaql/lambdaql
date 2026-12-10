package org.lambdaql.query;

import jakarta.persistence.EntityGraph;
import jakarta.persistence.EntityManager;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Query;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import org.lambdaql.i18n.LqlMessage;

import java.lang.reflect.AnnotatedElement;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The JPA query hints of one query (ROADMAP D86): {@code readOnly()}, {@code fetchSize(n)} and {@code hint(name, value)}.
 * One object is shared by the steps of a query ({@code where}, {@code orderBy}, {@code select}, joins), so a hint given
 * at any step is used when the query runs. The hints are given to {@link Query#setHint(String, Object)}, the standard
 * JPA method; a provider that does not know a hint ignores it.
 *
 * <p>Example: {@code qb.from(Order.class).where(o -> o.isActive()).readOnly().orderBy(o -> asc(o.getId())).toList()}
 * sends {@code org.hibernate.readOnly = true}.
 */
final class QueryHints {

    /** Hibernate's hint for entities read without a snapshot for dirty checking. */
    static final String READ_ONLY = "org.hibernate.readOnly";

    /** Hibernate's hint for the JDBC fetch size. */
    static final String FETCH_SIZE = "org.hibernate.fetchSize";

    private final Map<String, Object> hints = new LinkedHashMap<>();

    /** Reads the entities as read-only. */
    void readOnly() {
        hints.put(READ_ONLY, Boolean.TRUE);
    }

    /**
     * Sets the JDBC fetch size.
     *
     * @param rows the rows the driver reads at a time (1 or more)
     * @throws IllegalArgumentException if {@code rows} is less than 1
     */
    void fetchSize(int rows) {
        if (rows < 1) throw new IllegalArgumentException(LqlMessage.FETCH_SIZE_INVALID.format(rows));
        hints.put(FETCH_SIZE, rows);
    }

    /**
     * Sets any JPA query hint.
     *
     * @param name  the hint name, for example {@code jakarta.persistence.query.timeout}
     * @param value the value
     * @throws NullPointerException if {@code name} is null
     */
    void hint(String name, Object value) {
        hints.put(Objects.requireNonNull(name, "name"), value);
    }

    /**
     * Gives the hints to a JPA query.
     *
     * @param query the query to run
     */
    void apply(Query query) {
        hints.forEach(query::setHint);
    }

    /** The JPA hint name of a fetch graph. */
    static final String FETCH_GRAPH = "jakarta.persistence.fetchgraph";

    /** The entity graph hint names, which {@link #lazyOthers(Class)} cannot be used with. */
    private static final java.util.Set<String> GRAPH_HINTS = java.util.Set.of(
            FETCH_GRAPH, "jakarta.persistence.loadgraph", "javax.persistence.fetchgraph", "javax.persistence.loadgraph");

    /** The entity class of {@code lazyOthers()}, or null when the query loads the EAGER associations as mapped. */
    private Class<?> lazyOthers;

    /**
     * Keeps every association that is not fetched lazy (ROADMAP D89): when the query runs, it gets a fetch graph of
     * this entity class (see {@link #apply(EntityManager, Query)}).
     *
     * @param entityClass the main entity class of the query, for example {@code Order.class}
     */
    void lazyOthers(Class<?> entityClass) {
        lazyOthers = Objects.requireNonNull(entityClass, "entityClass");
    }

    /**
     * Checks if the query keeps the associations that are not fetched lazy, with {@code lazyOthers()} or with a fetch
     * graph hint of its own. The owner queries of fetched collections then get an empty graph too (ROADMAP D87, D89).
     *
     * @return true for {@code lazyOthers()} or a {@code jakarta.persistence.fetchgraph} (or {@code javax}) hint
     */
    boolean lazyAssociations() {
        return lazyOthers != null || hints.get(FETCH_GRAPH) != null || hints.get("javax.persistence.fetchgraph") != null;
    }

    /**
     * Gives the hints to a JPA query, and for {@code lazyOthers()} a fetch graph made with the query's entity manager:
     * the entity class with no attributes, except the inverse one-to-one associations ({@code @OneToOne(mappedBy)}).
     * Hibernate cannot make those lazy without bytecode enhancement and would read each one with its own select, so
     * the graph names them and they are read with a join.
     *
     * <p>Example: for {@code qb.from(Crate.class).lazyOthers()} the query gets
     * {@code jakarta.persistence.fetchgraph = em.createEntityGraph(Crate.class)}.
     *
     * @param em    the entity manager that made the query
     * @param query the query to run
     * @throws IllegalStateException if {@code lazyOthers()} is used with an entity graph hint ({@code LQL-4065})
     */
    void apply(EntityManager em, Query query) {
        if (lazyOthers != null) {
            for (String name : GRAPH_HINTS) {
                if (hints.containsKey(name)) throw new IllegalStateException(LqlMessage.LAZY_OTHERS_WITH_GRAPH.format(name));
            }
        }
        apply(query);
        if (lazyOthers != null) query.setHint(FETCH_GRAPH, graph(em, lazyOthers));
    }

    /**
     * Makes the graph of {@code lazyOthers()}: no attributes, except the inverse one-to-one associations.
     *
     * @param em          the entity manager of the query
     * @param entityClass the main entity class
     * @return a new graph; it is made for each run and not changed after
     */
    private static <X> EntityGraph<X> graph(EntityManager em, Class<X> entityClass) {
        EntityGraph<X> graph = em.createEntityGraph(entityClass);
        EntityType<X> type = em.getMetamodel().entity(entityClass);
        for (Attribute<? super X, ?> attribute : type.getAttributes()) {
            if (attribute.getPersistentAttributeType() == Attribute.PersistentAttributeType.ONE_TO_ONE
                    && attribute.getJavaMember() instanceof AnnotatedElement member
                    && member.getAnnotation(OneToOne.class) != null
                    && !member.getAnnotation(OneToOne.class).mappedBy().isEmpty()) {
                graph.addAttributeNodes(attribute.getName());
            }
        }
        return graph;
    }

    /**
     * Gives some of the hints to a JPA query, for example to the owner query of a fetched collection (ROADMAP D87).
     *
     * @param query the query to run
     * @param keep  true for the hint names to give
     */
    void apply(Query query, java.util.function.Predicate<String> keep) {
        hints.forEach((name, value) -> {
            if (keep.test(name)) query.setHint(name, value);
        });
    }

    /** The hints, for tests and logs. */
    Map<String, Object> asMap() {
        return Map.copyOf(hints);
    }
}
