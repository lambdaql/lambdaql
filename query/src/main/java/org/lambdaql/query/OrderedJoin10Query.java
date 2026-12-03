package org.lambdaql.query;

import org.lambdaql.engine.render.HqlRenderer;

import java.util.List;

/**
 * A sorted query with 10 joined entities (ROADMAP D44, D71): limit, offset, results, and a select on all entities.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
 * {@snippet class="org.lambdaql.query.JoinQueryTest" region="sort"}
 *
 * @param <T> the main entity type
 * @param <U> the joined entity type
 * @param <V> the joined entity type
 * @param <W> the joined entity type
 * @param <X> the joined entity type
 * @param <Y> the joined entity type
 * @param <Z> the joined entity type
 * @param <A> the joined entity type
 * @param <B> the joined entity type
 * @param <C> the joined entity type
 */
public class OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> extends OrderedSelectQuery<T> {

    private final Class<T> root;
    private final QueryContext ctx;
    private final List<HqlRenderer.Bound> conditions;
    private final List<HqlRenderer.SortBound> order;
    private final List<HqlRenderer.JoinBound> joinBounds;
    private final List<Class<?>> roots;

    OrderedJoin10Query(Class<T> root, QueryContext context, List<HqlRenderer.Bound> wheres, List<HqlRenderer.SortBound> sorts,
            List<HqlRenderer.JoinBound> joins, List<Class<?>> roots) {
        super(root, context, wheres, sorts);
        withJoins(joins);
        this.root = root;
        this.ctx = context;
        this.conditions = List.copyOf(wheres);
        this.order = List.copyOf(sorts);
        this.joinBounds = List.copyOf(joins);
        this.roots = List.copyOf(roots);
    }

    /**
     * Selects values of all entities in this order: {@code select((o, c, i, e3, e4, e5, e6, e7, e8, e9) -> ...)}.
     *
     * @param clause the select lambda
     * @param <R>    the value type
     * @return the value query
     */
    public <R> ValueQuery<R> select(SelectJoin10Query.Select<T, U, V, W, X, Y, Z, A, B, C, R> clause) {
        ValueQuery<R> q = SelectJoinQuery.selectValues(root, ctx, conditions, order, joinBounds, roots, clause);
        q.withKeyset(keyset());
        q.withHints(hints());
        return isDistinct() ? q.distinct() : q;
    }

    // ------------------------------------------------------------------ query hints (ROADMAP D86)

    /**
     * Reads the entities as read-only (ROADMAP D86). Hibernate keeps no snapshot of them for dirty checking, so a large
     * read uses less memory and the flush has less to check. Changes made to these entities are not written to the
     * database. Entities that are already in the persistence context stay as they are. This sends the JPA hint
     * {@code org.hibernate.readOnly}; a provider that does not know it ignores it. The hint applies to the whole
     * query, also when it is given before {@code orderBy} or {@code select}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueryHintsTest.java">QueryHintsTest</a>):
     * {@snippet class="org.lambdaql.query.QueryHintsTest" region="read-only"}
     *
     * @return this query
     */
    @Override
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> readOnly() {
        super.readOnly();
        return this;
    }

    /**
     * Sets how many rows the JDBC driver reads at a time (ROADMAP D86), for large results and {@code toStream()}.
     * This sends the hint {@code org.hibernate.fetchSize}. What the driver does with it depends on the database: for
     * example PostgreSQL reads in parts only inside a transaction, and MySQL only with {@code useCursorFetch=true}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueryHintsTest.java">QueryHintsTest</a>):
     * {@snippet class="org.lambdaql.query.QueryHintsTest" region="hints"}
     *
     * @param rows the rows to read at a time (1 or more)
     * @return this query
     * @throws IllegalArgumentException if {@code rows} is less than 1 ({@code LQL-4055})
     */
    @Override
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> fetchSize(int rows) {
        super.fetchSize(rows);
        return this;
    }

    /**
     * Sets a JPA query hint (ROADMAP D86), for example {@code jakarta.persistence.query.timeout} (milliseconds) or
     * {@code org.hibernate.comment}. The hint is given to {@code Query.setHint} when the query runs.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueryHintsTest.java">QueryHintsTest</a>):
     * {@snippet class="org.lambdaql.query.QueryHintsTest" region="hints"}
     *
     * @param name  the hint name
     * @param value the hint value
     * @return this query
     * @throws NullPointerException if {@code name} is null
     */
    @Override
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> hint(String name, Object value) {
        super.hint(name, value);
        return this;
    }
}
