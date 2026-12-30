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
        q.withFetch(fetchPlan());
        return isDistinct() ? q.distinct() : q;
    }

    // ------------------------------------------------------------------ association fetch (ROADMAP D87)

    /**
     * Reads an association together with the main entities (ROADMAP D87), so using it later sends no more SQL (no N+1
     * selects). The lambda gets all entities of the join, {@code (o, c, i, e3, e4, e5, e6, e7, e8, e9) ->
     * o.getCustomer()}, and the path is a getter chain: every part before the last is a to-one association, and the
     * last part is a to-one association or a collection. A to-one association is read by the same query ({@code left
     * join fetch}); a collection is read by its own query after the rows, as {@link SelectQuery#fetch} tells, so {@code
     * limit} still counts the rows of this query. {@code toList()} and the other entity results return the main entity,
     * so there the path must start at it (the first parameter): a path from a joined entity, such as {@code (o, c, i,
     * e3, e4, e5, e6, e7, e8, e9) -> c.getOrders()}, fails when the query runs ({@code LQL-3075}), because no entity of
     * the result is on it. With {@code select}, the path may start at any entity in the selected values, such as {@code
     * (o, c, i, e3, e4, e5, e6, e7, e8, e9) -> c.getOrders()} with {@code select((o, c, i, e3, e4, e5, e6, e7, e8, e9)
     * -> new OrderWithCustomer(o, c))} (see {@link ValueQuery#toList()}). Call it again for more paths. The paths apply
     * to the whole query, also when they are given before {@code join} or {@code orderBy}.
     * {@code fetch} changes the query object it is called on, which the earlier steps share (like hints). So if you
     * use the same base query later for a select of values only or for {@code groupBy}, it fails with
     * {@code LQL-3075} or {@code LQL-3076}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-join"}
     *
     * @param path the path lambda with all entities, for example {@code (o, c, i, e3, e4, e5, e6, e7, e8, e9) -> o.getCustomer()}
     * @return this query
     * @throws org.lambdaql.exception.TranslationException if the path does not end at an association ({@code LQL-3072}), is not a
     *                                           getter chain ({@code LQL-3073}), or goes past a collection
     *                                           ({@code LQL-3074})
     */
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> fetch(SelectJoin10Query.Select<T, U, V, W, X, Y, Z, A, B, C, ?> path) {
        var ref = QueryContext.read(path);
        fetchPlan().add(ctx.analyzeFetch(ref, roots));
        return this;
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

    /**
     * Reads only the associations named by {@code fetch}; every other association mapped EAGER stays lazy for this
     * query (ROADMAP D89). Use it to make one read light when the entities have many EAGER associations. When the query
     * runs, it gets the JPA hint {@code jakarta.persistence.fetchgraph} with a graph of the main entity that names no
     * attribute, so Hibernate makes the other associations proxies or uninitialized collections. Associations named by
     * {@code fetch} are still read: a to-one association by the same query, a collection by its own query, which keeps the
     * other associations of its owners lazy too. An inverse one-to-one ({@code @OneToOne(mappedBy)}) cannot be lazy
     * without bytecode enhancement, so it is named in the graph and read with a join instead of one select per row.
     * The columns of the entities are still all read. Using a lazy association after the transaction or the entity
     * manager is closed fails with Hibernate's {@code LazyInitializationException}. Like hints, it applies to the
     * whole query, also when it is given before {@code join}, {@code orderBy} or {@code select}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyOthersTest.java">LazyOthersTest</a>):
     * {@snippet class="org.lambdaql.query.LazyOthersTest" region="lazy-others-fetch"}
     *
     * @return this query
     * @throws IllegalStateException when the query runs, if an entity graph hint ({@code jakarta.persistence.fetchgraph}
     *                               or {@code loadgraph}) is given too ({@code LQL-4065})
     */
    @Override
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> lazyOthers() {
        super.lazyOthers();
        return this;
    }

    /**
     * Keeps the given association lazy for this query and reads every other association mapped EAGER as the query would
     * without it (ROADMAP D89 stage 2). Use it when one read does not need one EAGER association, without changing the
     * mapping. The path is a getter chain from the main entity, as in {@code fetch}: {@code o -> o.getCustomer()}, or a
     * longer one such as {@code o -> o.getCustomer().getAddress()}, which keeps only the last association lazy. Call it
     * again for more paths.
     * When the query runs, it gets the JPA hint {@code jakarta.persistence.fetchgraph} with a graph that names the other
     * EAGER to-one associations, also those of their entities and so on, so they are read by joins in the same query.
     * The EAGER collections are read by their own queries after the rows, like a collection of {@code fetch}, so
     * {@code limit} still counts rows of this entity. Some associations stay lazy too: one to an entity type that is
     * already on its path (a cycle, such as a parent of the same type), an EAGER collection of the elements of a
     * collection, one inside an embeddable, and one that only a subclass has. An inverse one-to-one
     * ({@code @OneToOne(mappedBy)}) cannot be lazy without bytecode enhancement, so it is still read, and only its own
     * associations stay lazy. Hibernate's mapping model tells which associations are EAGER, so {@code orm.xml} mappings
     * count too. Using a lazy association after the transaction or the entity manager is closed fails with Hibernate's
     * {@code LazyInitializationException}. Like hints, it applies to the whole query, also when it is given before
     * {@code join}, {@code orderBy} or {@code select}; a select of values only ignores it.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LazyPathTest.java">LazyPathTest</a>):
     * {@snippet class="org.lambdaql.query.LazyPathTest" region="lazy-path"}
     *
     * @param path the path lambda, for example {@code o -> o.getCustomer()}; the lambda gets all entities, and the path must start at the first one
     * @return this query
     * @throws org.lambdaql.exception.TranslationException if the path does not end at an association ({@code LQL-3072}),
     *                                           is not a getter chain ({@code LQL-3073}), or goes past a collection
     *                                           ({@code LQL-3074}), starts at a joined entity
     *                                           ({@code LQL-3084}); when the query runs, if a {@code fetch} path
     *                                           is a lazy path or goes through one ({@code LQL-3083}), or a
     *                                           {@code select} holds an entity ({@code LQL-3085})
     * @throws IllegalStateException if {@code lazyOthers()} is given too ({@code LQL-4067}); when the query runs, if an
     *                               entity graph hint is given too ({@code LQL-4068})
     */
    public OrderedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> lazy(SelectJoin10Query.Select<T, U, V, W, X, Y, Z, A, B, C, ?> path) {
        var ref = QueryContext.read(path);
        hints().lazy(ctx, roots, ctx.analyzeFetch(ref, roots));
        return this;
    }
}
