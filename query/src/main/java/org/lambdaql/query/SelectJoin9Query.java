package org.lambdaql.query;

import org.lambdaql.engine.render.HqlRenderer;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * A query with 9 explicitly joined entities (ROADMAP D44, D71): every lambda gets all entities in join order,
 * {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> ...}. Up to 10 entities can be joined (ROADMAP D71). Without {@code select}, the result is the main entity only. When the
 * join matches several rows, the SQL has one row per match: Hibernate returns each main entity once, but
 * {@code count()} and {@code limit} count the SQL rows; {@code distinct()} makes them count main rows. After
 * {@code leftJoin}, a condition on a joined entity column has the SQL meaning: with no match it is not true, so the
 * row is left out.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
 * {@snippet class="org.lambdaql.query.JoinQueryTest" region="ten"}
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
 */
public class SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> {

    /**
     * A join condition with all entities so far and the new one.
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
     */
    @FunctionalInterface
    public interface JoinOn<T, U, V, W, X, Y, Z, A, B> extends Serializable {
        /**
         * The join condition. lambdaQL reads it; it never runs it.
         *
         * @param o an entity
         * @param c an entity
         * @param i an entity
         * @param e3 an entity
         * @param e4 an entity
         * @param e5 an entity
         * @param e6 an entity
         * @param e7 an entity
         * @param e8 an entity
         * @return the condition
         */
        boolean on(T o, U c, V i, W e3, X e4, Y e5, Z e6, A e7, B e8);
    }

    /**
     * A condition on all entities.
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
     */
    @FunctionalInterface
    public interface Where<T, U, V, W, X, Y, Z, A, B> extends Serializable {
        /**
         * The condition. lambdaQL reads it; it never runs it.
         *
         * @param o an entity
         * @param c an entity
         * @param i an entity
         * @param e3 an entity
         * @param e4 an entity
         * @param e5 an entity
         * @param e6 an entity
         * @param e7 an entity
         * @param e8 an entity
         * @return the condition
         */
        boolean clause(T o, U c, V i, W e3, X e4, Y e5, Z e6, A e7, B e8);
    }

    /**
     * A sort on all entities: {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> asc(c.getName()).desc(e8.getId())}, or one key.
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
     */
    @FunctionalInterface
    public interface SortBy<T, U, V, W, X, Y, Z, A, B> extends Serializable {
        /**
         * The sort. lambdaQL reads it; it never runs it.
         *
         * @param o an entity
         * @param c an entity
         * @param i an entity
         * @param e3 an entity
         * @param e4 an entity
         * @param e5 an entity
         * @param e6 an entity
         * @param e7 an entity
         * @param e8 an entity
         * @return one key, or the keys made with {@link By}
         */
        Comparable<?> sort(T o, U c, V i, W e3, X e4, Y e5, Z e6, A e7, B e8);
    }

    /**
     * A select on all entities.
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
     * @param <R> the value type
     */
    @FunctionalInterface
    public interface Select<T, U, V, W, X, Y, Z, A, B, R> extends Serializable {
        /**
         * The value. lambdaQL reads it; it never runs it.
         *
         * @param o an entity
         * @param c an entity
         * @param i an entity
         * @param e3 an entity
         * @param e4 an entity
         * @param e5 an entity
         * @param e6 an entity
         * @param e7 an entity
         * @param e8 an entity
         * @return the value
         */
        R clause(T o, U c, V i, W e3, X e4, Y e5, Z e6, A e7, B e8);
    }

    final SelectQuery<T> base;
    final List<Class<?>> joined;
    final List<HqlRenderer.JoinBound> joinBounds;

    SelectJoin9Query(SelectQuery<T> from, List<Class<?>> joinedBefore, List<HqlRenderer.JoinBound> boundsBefore,
            Class<?> entity, boolean left, Object condition) {
        this(from, joinedBefore, boundsBefore, entity, left, condition, null);
    }

    SelectJoin9Query(SelectQuery<T> from, List<Class<?>> joinedBefore, List<HqlRenderer.JoinBound> boundsBefore,
            Class<?> entity, boolean left, Object condition, HqlRenderer.JoinSource source) {
        this.joined = new ArrayList<>(joinedBefore);
        this.joined.add(entity);
        this.base = new SelectQuery<>(from.entityClass(), from.context());
        from.wheres().forEach(base::addWhere);
        base.withDistinct(from.isDistinct());
        base.withHints(from.hints());           // the hints are shared by all steps, also the join (D86)
        // a fetch given before the join applies too; a copy, so a path from a joined entity stays here (D87)
        base.withFetch(from.fetchPlan().copy());
        this.joinBounds = new ArrayList<>(boundsBefore);
        if (condition == null) {
            this.joinBounds.add(new HqlRenderer.JoinBound(entity, false, null, source));  // cross join (D45)
        } else {
            var ref = QueryContext.read(condition);
            this.joinBounds.add(new HqlRenderer.JoinBound(entity, left,
                    new HqlRenderer.Bound(base.context().analyzeWhere(ref, roots()), ref.capturedArgs(), ref.lambdaClass()), source));
        }
        base.withJoins(joinBounds);
    }

    /**
     * Makes each main row one SQL row: {@code select distinct e0} (ROADMAP D44 extension). A join has one SQL row per
     * match; Hibernate already returns each main entity once, but {@code count()} and {@code limit} count the SQL rows.
     * With {@code distinct()} they count main rows, so a page of {@code limit} rows is full. A sort key must then be a
     * column of the main entity itself (J7). An {@code exists} subquery in {@code where} gives the same rows without
     * repeated SQL rows, often faster.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-distinct"}
     *
     * @return this
     */
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> distinct() {
        base.withDistinct(true);
        return this;
    }

    private List<Class<?>> roots() {
        List<Class<?>> roots = new ArrayList<>();
        roots.add(base.entityClass());
        roots.addAll(joined);
        return roots;
    }

    /**
     * Adds a condition on all entities (joined with AND).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="left-join"}
     *
     * @param condition the condition
     * @return this query
     */
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> where(Where<T, U, V, W, X, Y, Z, A, B> condition) {
        var ref = QueryContext.read(condition);
        base.addWhere(new HqlRenderer.Bound(base.context().analyzeWhere(ref, roots()), ref.capturedArgs(), ref.lambdaClass()));
        return this;
    }

    /**
     * Adds an inner join with a tenth entity: {@code join(Item.class, (o, c, i, e3, e4, e5, e6, e7, e8, e9) -> ...)}.
     *
     * @param entity    the joined entity class
     * @param condition the join condition
     * @param <C>       the joined entity type
     * @return the join query with one more entity
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> join(Class<C> entity, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        return new SelectJoin10Query<>(base, joined, joinBounds, entity, false, condition);
    }

    /**
     * Adds a left join with a tenth entity: main rows without a match stay.
     *
     * @param entity    the joined entity class
     * @param condition the join condition
     * @param <C>       the joined entity type
     * @return the join query with one more entity
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> leftJoin(Class<C> entity, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        return new SelectJoin10Query<>(base, joined, joinBounds, entity, true, condition);
    }

    /**
     * Adds a cross join with a tenth entity: every pair of rows (ROADMAP D45). Put the conditions in {@code where}.
     *
     * @param entity the joined entity class
     * @param <C>    the joined entity type
     * @return the join query with one more entity
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> crossJoin(Class<C> entity) {
        return new SelectJoin10Query<>(base, joined, joinBounds, entity, false, null);
    }

    /**
     * Joins the rows of a CTE as the tenth root (ROADMAP D44 extension).
     *
     * @param cte       the CTE
     * @param condition the join condition
     * @param <C>       the row type
     * @return the join query
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> join(Cte<C> cte, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        return new SelectJoin10Query<>(base, joined, joinBounds, cte.source.rowType, false, condition, cte.source.joinSource());
    }

    /**
     * Left-joins the rows of a CTE as the tenth root (ROADMAP D44 extension).
     *
     * @param cte       the CTE
     * @param condition the join condition
     * @param <C>       the row type
     * @return the join query
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> leftJoin(Cte<C> cte, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        return new SelectJoin10Query<>(base, joined, joinBounds, cte.source.rowType, true, condition, cte.source.joinSource());
    }

    /**
     * Joins the rows of a query as a derived table, as the tenth root (ROADMAP D44 extension).
     *
     * @param rows      the inner query
     * @param condition the join condition
     * @param <C>       the row type
     * @return the join query
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> join(ValueQuery<C> rows, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        DerivedSource d = new DerivedSource(rows, null);
        return new SelectJoin10Query<>(base, joined, joinBounds, d.rowType, false, condition, d.joinSource());
    }

    /**
     * Left-joins the rows of a query as a derived table, as the tenth root (ROADMAP D44 extension).
     *
     * @param rows      the inner query
     * @param condition the join condition
     * @param <C>       the row type
     * @return the join query
     */
    public <C> SelectJoin10Query<T, U, V, W, X, Y, Z, A, B, C> leftJoin(ValueQuery<C> rows, SelectJoin10Query.JoinOn<T, U, V, W, X, Y, Z, A, B, C> condition) {
        DerivedSource d = new DerivedSource(rows, null);
        return new SelectJoin10Query<>(base, joined, joinBounds, d.rowType, true, condition, d.joinSource());
    }

    /**
     * Sorts by values of all entities: {@code orderBy((o, c, i, e3, e4, e5, e6, e7, e8) -> desc(c.getName()).asc(o.getId()))} (D18, D59).
     * Paths use a left join, so rows are not lost.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="sort"}
     *
     * @param spec the sort lambda
     * @return the ordered query
     */
    public OrderedJoin9Query<T, U, V, W, X, Y, Z, A, B> orderBy(SortBy<T, U, V, W, X, Y, Z, A, B> spec) {
        var ref = QueryContext.read(spec);
        var items = base.context().analyzeSortBy(ref, roots());
        if (base.isDistinct()) SelectJoinQuery.distinctKeys(items);
        OrderedJoin9Query<T, U, V, W, X, Y, Z, A, B> q = new OrderedJoin9Query<>(base.entityClass(), base.context(), base.wheres(),
                List.of(new HqlRenderer.SortBound(items, ref.capturedArgs(), false, ref.lambdaClass())), joinBounds, roots());
        q.withHints(base.hints());
        q.withFetch(base.fetchPlan());
        q.withDistinct(base.isDistinct());
        return q;
    }

    /**
     * Selects values of all entities: {@code select((o, c, i, e3, e4, e5, e6, e7, e8) -> new OrderView(o.getId(), c.getName()))}. An entity
     * itself is a value too: {@code select((o, c, i, e3, e4, e5, e6, e7, e8) -> e8)} or a record of entities (ROADMAP D70).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="select"}
     *
     * @param clause the select lambda
     * @param <R>    the value type
     * @return the value query
     */
    public <R> ValueQuery<R> select(Select<T, U, V, W, X, Y, Z, A, B, R> clause) {
        ValueQuery<R> q = SelectJoinQuery.selectValues(base.entityClass(), base.context(), base.wheres(), List.of(), joinBounds, roots(), clause);
        q.withHints(base.hints());
        q.withFetch(base.fetchPlan());
        return base.isDistinct() ? q.distinct() : q;
    }

    /**
     * Groups the joined rows (ROADMAP D95): one key {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> c.getName()} or many keys
     * {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> List.of(c.getId(), c.getName())}. The aggregates work on the SQL rows of the join: an order with
     * two items is two rows, so {@code Agg.sum(o.getPrice())} counts its price twice.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
     *
     * @param keys the key lambda with all entities
     * @return the grouped query: {@code having}, then {@code select}
     * @throws org.lambdaql.exception.TranslationException after {@code distinct()} ({@code LQL-3079})
     */
    public GroupedJoin9Query<T, U, V, W, X, Y, Z, A, B> groupBy(Select<T, U, V, W, X, Y, Z, A, B, ?> keys) {
        return new GroupedJoin9Query<>(new JoinGroups(base, joinBounds, roots(), keys));
    }

    /**
     * Builds the HQL.
     *
     * @return the HQL and its parameters
     */
    public RenderedQuery toHql() {
        return base.toHql();
    }

    /**
     * Runs the query and returns the main entities, each once (Hibernate removes the rows that the join repeats).
     *
     * @return the rows
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path starts at a joined entity ({@code LQL-3075})
     */
    public List<T> toList() {
        return base.toList();
    }

    /**
     * Returns the first main entity, or empty. Without {@code orderBy} there is no order by, so it is any matching row (D73).
     *
     * @return the first row
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path starts at a joined entity ({@code LQL-3075})
     */
    public Optional<T> first() {
        return base.first();
    }

    /**
     * Counts the SQL rows: one per join match. After {@code distinct()} it counts main rows.
     *
     * @return the number of rows
     */
    public long count() {
        return base.count();
    }

    /**
     * Checks if there is a result row.
     *
     * @return {@code true} if a row matches
     */
    public boolean exists() {
        return base.exists();
    }

    /**
     * Returns at most {@code count} rows. Without {@code orderBy} there is no order by, so which rows come is up to the database (D73).
     *
     * @param count the most rows
     * @return the ordered query
     */
    public OrderedSelectQuery<T> limit(int count) {
        return base.limit(count);
    }

    /**
     * Runs the query and returns the main entities as a set in order: the same rows as {@link #toList()}, each once
     * (D68). Without {@code distinct()}, {@code limit} counts the SQL rows that the join repeats, so a page can have
     * fewer entities.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-set"}
     *
     * @return the rows
     * @throws IllegalStateException if the entity's {@code equals}/{@code hashCode} treat two different rows as equal
     */
    public SequencedSet<T> toSet() {
        return base.toSet();
    }

    // ------------------------------------------------------------------ association fetch (ROADMAP D87)

    /**
     * Reads an association together with the main entities (ROADMAP D87), so using it later sends no more SQL (no N+1
     * selects). The lambda gets all entities of the join, {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> o.getCustomer()},
     * and the path is a getter chain: every part before the last is a to-one association, and the last part is a to-one
     * association or a collection. A to-one association is read by the same query ({@code left join fetch}); a
     * collection is read by its own query after the rows, as {@link SelectQuery#fetch} tells. {@code toList()} and the
     * other entity results return the main entity, so there the path must start at it (the first parameter): a path
     * from a joined entity, such as {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> c.getOrders()}, fails when the query
     * runs ({@code LQL-3075}), because no entity of the result is on it. With {@code select}, the path may start at any
     * entity in the selected values, such as {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> c.getOrders()} with {@code
     * select((o, c, i, e3, e4, e5, e6, e7, e8) -> new OrderWithCustomer(o, c))} (see {@link ValueQuery#toList()}). Call
     * it again for more paths. The paths apply to the whole query, also when they are given before {@code join} or
     * {@code orderBy}. {@code count()} and {@code exists()} ignore them.
     * {@code fetch} changes the query object it is called on, which the earlier steps share (like hints). So if you
     * use the same base query later for a select of values only or for {@code groupBy}, it fails with
     * {@code LQL-3075} or {@code LQL-3076}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-join"}
     *
     * @param path the path lambda with all entities, for example {@code (o, c, i, e3, e4, e5, e6, e7, e8) -> o.getCustomer()}
     * @return this query
     * @throws org.lambdaql.exception.TranslationException if the path does not end at an association ({@code LQL-3072}), is not a
     *                                           getter chain ({@code LQL-3073}), or goes past a collection
     *                                           ({@code LQL-3074})
     */
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> fetch(Select<T, U, V, W, X, Y, Z, A, B, ?> path) {
        var ref = QueryContext.read(path);
        base.fetchPlan().add(base.context().analyzeFetch(ref, roots()));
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
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> readOnly() {
        base.readOnly();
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
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> fetchSize(int rows) {
        base.fetchSize(rows);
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
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> hint(String name, Object value) {
        base.hint(name, value);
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
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> lazyOthers() {
        base.lazyOthers();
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
    public SelectJoin9Query<T, U, V, W, X, Y, Z, A, B> lazy(Select<T, U, V, W, X, Y, Z, A, B, ?> path) {
        var ref = QueryContext.read(path);
        base.hints().lazy(base.context(), roots(), base.context().analyzeFetch(ref, roots()));
        return this;
    }
}
