package org.lambdaql.query;

import jakarta.persistence.Query;
import org.lambdaql.i18n.LqlMessage;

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
