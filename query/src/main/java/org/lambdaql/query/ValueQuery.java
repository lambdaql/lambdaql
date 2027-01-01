package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import jakarta.persistence.NonUniqueResultException;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.sem.SelectReader;

import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.ir.FetchPath;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * A query that returns values instead of entities: {@code qb.from(Order.class).select(o -> o.getPrice())},
 * a record or DTO {@code select(o -> new OrderView(...))}, or aggregates with {@code groupBy} (ROADMAP M9).
 * <p>
 * lambdaQL selects only the columns and calls the constructor in Java (rule J2). Paths in select use a left join,
 * so rows without the association stay (J1).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
 * {@snippet class="org.lambdaql.query.ProjectionTest" region="record"}
 *
 * <p>Fetch (ROADMAP D87): the {@code fetch} paths given before {@code select} are read for the entities in the
 * selected values. The rules are checked when the query runs (and by {@link #toHql()}):
 * <ul>
 *   <li>A path must start at a selected entity or go through one: the entity itself ({@code o}, or {@code c} of a
 *       join) or an association path such as {@code o.getCustomer()}. When several selected entities are on the path,
 *       the one with the longest path is used.</li>
 *   <li>A path that ends at the selected entity needs nothing more: the query loads that entity.</li>
 *   <li>A to-one rest of the path is read by the same query ({@code left join fetch} on the selected entity).</li>
 *   <li>A collection rest is read with one more query for the selected entities of all rows, each owner once, before
 *       the records are made. The EntityManager is chosen as for {@link SelectQuery#fetch}, so in a transaction the
 *       entities stay managed.</li>
 *   <li>A select of values only (no entity on the path) fails with {@code LQL-3075}; a {@code groupBy} result holds
 *       no entity (D70), so any {@code fetch} there fails with {@code LQL-3076}.</li>
 * </ul>
 *
 * <p>Example of fetch (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
 * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-projection"}
 *
 * @param <R> the value type
 */
public class ValueQuery<R> {

    private final Class<?> root;
    private final QueryContext context;
    private final List<HqlRenderer.Bound> wheres;
    private final HqlRenderer.ValueBound select;
    private final HqlRenderer.ValueBound groupBy;
    private final List<HqlRenderer.Bound> havings;
    private final List<HqlRenderer.SortBound> sorts;
    private final Projector projector;
    private final org.lambdaql.engine.sem.SelectReader.Projection projection;
    private final ClassLoader loader;
    private DerivedSource source;
    private boolean distinct;
    private Integer limit;
    private int offset;
    private HqlRenderer.Keyset keyset;

    ValueQuery(Class<?> root, QueryContext context, List<HqlRenderer.Bound> wheres, SelectReader.Projection projection,
               Object[] selectCaptured, ClassLoader loader, HqlRenderer.ValueBound groupBy, List<HqlRenderer.Bound> havings,
               List<HqlRenderer.SortBound> sorts, Integer limit, int offset) {
        this(root, context, wheres, projection, selectCaptured, loader, groupBy, havings, sorts, limit, offset,
                context.projector(projection, loader), null);
    }

    /** Like the other constructor, with the result builder already found ({@link QueryContext#selected}). */
    ValueQuery(Class<?> root, QueryContext context, List<HqlRenderer.Bound> wheres, QueryContext.Selected selected,
               Object[] selectCaptured, ClassLoader loader, HqlRenderer.ValueBound groupBy, List<HqlRenderer.Bound> havings,
               List<HqlRenderer.SortBound> sorts, Integer limit, int offset) {
        this(root, context, wheres, selected.projection(), selectCaptured, loader, groupBy, havings, sorts, limit, offset,
                selected.projector(), selected.lambda());
    }

    private ValueQuery(Class<?> root, QueryContext context, List<HqlRenderer.Bound> wheres, SelectReader.Projection projection,
                       Object[] selectCaptured, ClassLoader loader, HqlRenderer.ValueBound groupBy, List<HqlRenderer.Bound> havings,
                       List<HqlRenderer.SortBound> sorts, Integer limit, int offset, Projector projector,
                       Class<?> selectLambda) {
        this.root = root;
        this.context = context;
        this.wheres = List.copyOf(wheres);
        this.select = new HqlRenderer.ValueBound(projection.columns(), selectCaptured, selectLambda);
        this.groupBy = groupBy;
        this.havings = List.copyOf(havings);
        this.sorts = List.copyOf(sorts);
        this.projector = projector;
        this.projection = projection;
        this.loader = loader;
        this.limit = limit;
        this.offset = offset;
    }

    /**
     * Removes repeated rows in the database: {@code select distinct}. With a sort, the sort keys must be selected
     * values (rule J7).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="distinct"}
     *
     * @return this query
     */
    public ValueQuery<R> distinct() {
        this.distinct = true;
        if (source == null) LobCheck.check(context.model(), List.of(root), select.exprs(), "distinct");
        return this;
    }

    /**
     * Returns at most {@code count} rows.
     *
     * @param count the most rows (0 or more)
     * @return this query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public ValueQuery<R> limit(int count) {
        if (count < 0) throw new IllegalArgumentException(LqlMessage.LIMIT_NEGATIVE.format(count));
        this.limit = count;
        return this;
    }

    /**
     * Skips the first {@code count} rows.
     *
     * @param count rows to skip (0 or more)
     * @return this query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public ValueQuery<R> offset(int count) {
        if (count < 0) throw new IllegalArgumentException(LqlMessage.OFFSET_NEGATIVE.format(count));
        this.offset = count;
        return this;
    }

    /**
     * Keyset paging with the sort key values: returns the values after the place they give (ROADMAP D83). Give one
     * value per sort key in key order, then the id when the sort keys do not contain it (S9; not for grouped or distinct values). A join adds the id of each joined entity after it (D44).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-values"}
     *
     * @param keys the sort key values; {@code null} is a NULL key value
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     */
    public ValueQuery<R> afterKeys(Object... keys) {
        this.keyset = new HqlRenderer.Keyset(false, null, keys == null ? new Object[]{null} : keys.clone(), false);
        return requireOrder();
    }

    /**
     * Keyset paging with the sort key values: returns the values before the place they give, still in the query order
     * (ROADMAP D83). See {@link #afterKeys(Object...)}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-values"}
     *
     * @param keys the sort key values; {@code null} is a NULL key value
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     */
    public ValueQuery<R> beforeKeys(Object... keys) {
        this.keyset = new HqlRenderer.Keyset(true, null, keys == null ? new Object[]{null} : keys.clone(), false);
        return requireOrder();
    }

    private ValueQuery<R> requireOrder() {
        if (sorts.stream().allMatch(s -> s.items().isEmpty())) {
            throw new IllegalStateException(LqlMessage.KEYSET_NO_ORDER.format());
        }
        return this;
    }

    /** Sets the keyset place of the entity query this value query comes from. Not public API. */
    ValueQuery<R> withKeyset(HqlRenderer.Keyset keyset) {
        this.keyset = keyset;
        return this;
    }

    private boolean backwards() {
        return keyset != null && keyset.before();
    }

    /**
     * Builds the HQL with the current captured values.
     *
     * @return the HQL and its parameters
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    public RenderedQuery toHql() {
        return render(distinct, fetchUse());
    }

    private RenderedQuery render(boolean distinctRows, FetchUse use) {
        return renderer(use).withKeyset(keyset)
                .values(root, wheres, select, groupBy, havings, sorts, distinctRows, limit != null || offset > 0);
    }

    /**
     * Builds the HQL like {@link #toHql()}, without the HQL shape cache: every call renders. For tests that compare
     * the cached result with a plain render. Not public API.
     *
     * @return the HQL and its parameters
     */
    RenderedQuery toHqlWithoutCache() {
        return renderer(fetchUse()).withShapeCache(null).withKeyset(keyset)
                .values(root, wheres, select, groupBy, havings, sorts, distinct, limit != null || offset > 0);
    }

    /**
     * Runs the query.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="value"}
     *
     * <p>With {@code fetch} before {@code select} (ROADMAP D87), the selected entities get their associations: a
     * to-one path is a fetch join of the same query, and a collection is read with one more query for all its owners
     * in the rows, before the records are made. The rules are in the class description.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-projection"}
     *
     * @return the values in order
     * @throws IllegalStateException if a NULL goes into a primitive constructor argument (rule J4)
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    @SuppressWarnings("unchecked")
    public List<R> toList() {
        FetchUse use = fetchUse();
        List<R> rows = (List<R>) projector.build(rows(render(distinct, use), offset, limit, use));
        return backwards() ? OrderedSelectQuery.reversed(rows) : rows;
    }

    /**
     * Runs the query and returns the values as a stream that reads them from the database while it is used, instead of
     * loading every row first (ROADMAP D85). Close the stream after use (try-with-resources): it holds a database
     * cursor. With a shared entity manager (Spring), use it inside a transaction (or with open-in-view): without
     * one it fails with {@code LQL-4056} when you call this method (not for {@code limit(0)}, {@code beforeKeys} or a
     * collection {@code fetch}, which open no cursor). Selected entities stay in the persistence context until it is
     * cleared.
     * With {@code beforeKeys} the values are read first, because they come from the database backwards. With a
     * collection {@code fetch} (ROADMAP D87) the values are read with {@link #toList()} too, when this method is
     * called, so no cursor stays open while the collections are read; a to-one {@code fetch} is part of the streamed
     * query.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StreamQueryTest.java">StreamQueryTest</a>):
     * {@snippet class="org.lambdaql.query.StreamQueryTest" region="to-stream"}
     *
     * @return the values in order; close it after use
     * @throws jakarta.persistence.TransactionRequiredException if a Spring shared entity manager has no transaction or
     *                                                          open-in-view entity manager (not with {@code limit(0)},
     *                                                          {@code beforeKeys} or a collection {@code fetch}, which
     *                                                          open no cursor)
     * @throws IllegalStateException if a NULL goes into a primitive constructor argument (rule J4)
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    @SuppressWarnings("unchecked")
    public java.util.stream.Stream<R> toStream() {
        FetchUse use = fetchUse();
        if (backwards() || !use.collections().isEmpty()) return toList().stream();
        return context.resultStream(null, render(distinct, use), offset, limit, hints).map(row -> (R) projector.build(row));
    }

    /**
     * Runs the query with {@code select distinct} and returns the values as a set in order. Repeated values are
     * expected here, so there is no size check (unlike entity {@code toSet()}).
     *
     * @return the distinct values in order
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    @SuppressWarnings("unchecked")
    public SequencedSet<R> toSet() {
        FetchUse use = fetchUse();
        List<R> rows = (List<R>) projector.build(rows(render(true, use), offset, limit, use));
        return new LinkedHashSet<>(backwards() ? OrderedSelectQuery.reversed(rows) : rows);
    }

    /**
     * Returns the first value (in the query order), or empty. A NULL value also gives empty, because an
     * {@code Optional} cannot hold null: use {@link #toList()} to tell a NULL value from no row.
     *
     * @return the first value
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    @SuppressWarnings("unchecked")
    public Optional<R> first() {
        FetchUse use = fetchUse();
        if (limit != null && limit == 0) return Optional.empty();
        // reads one row, so the order gets the id tie-breaker as with limit (S9): ties give the same row every time
        if (backwards()) {
            // the first value before the place: read from the start, unless limit or offset count from the place
            if (limit != null || offset > 0) return firstOf(toList());
            RenderedQuery q = renderer(use).withKeyset(new HqlRenderer.Keyset(true, keyset.row(), keyset.keys(), true))
                    .values(root, wheres, select, groupBy, havings, sorts, distinct, true);
            return firstOf((List<R>) projector.build(rows(q, 0, 1, use)));
        }
        RenderedQuery q = renderer(use).withKeyset(keyset).values(root, wheres, select, groupBy, havings, sorts, distinct, true);
        return firstOf((List<R>) projector.build(rows(q, offset, 1, use)));
    }

    /**
     * Returns the only value, or empty. A NULL value also gives empty, as in {@link #first()}.
     *
     * @return the value
     * @throws NonUniqueResultException if two or more rows match
     * @throws org.lambdaql.exception.TranslationException if a {@code fetch} path has no selected entity on it
     *                                           ({@code LQL-3075}), or the query has {@code groupBy} and a
     *                                           {@code fetch} ({@code LQL-3076})
     */
    @SuppressWarnings("unchecked")
    public Optional<R> one() {
        FetchUse use = fetchUse();
        RenderedQuery q = render(distinct, use);
        List<R> rows = (List<R>) projector.build(rows(q, offset, 2, use));
        if (rows.size() > 1) throw new NonUniqueResultException(LqlMessage.MORE_THAN_ONE_ROW.format(q.hql()));
        return firstOf(rows);
    }

    /** The first value of the rows; empty if there is no row or the value is NULL (an {@code Optional} cannot hold null). */
    private static <R> Optional<R> firstOf(List<R> rows) {
        return rows.isEmpty() ? Optional.empty() : Optional.ofNullable(rows.get(0));
    }

    // ------------------------------------------------------------------ union (ROADMAP D97)

    /**
     * The rows of this query and of another one ({@code union all}): rows that repeat stay.
     *
     * @param other a query with the same row type
     * @return the rows of both queries
     * @throws org.lambdaql.exception.LambdaQLException {@code LQL-3082} if the row type or its constructor is different
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-all"}
     */
    public UnionQuery<R> unionAll(ValueQuery<R> other) {
        return new UnionQuery<>(List.of(this, other), List.of("union all"));
    }

    /**
     * The rows of this query and of another one without repeats ({@code union}). The database compares all rows, so
     * {@link #unionAll} is faster when no row can repeat.
     *
     * @param other a query with the same row type
     * @return the rows of both queries
     * @throws org.lambdaql.exception.LambdaQLException {@code LQL-3082} if the row type or its constructor is different
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-three"}
     */
    public UnionQuery<R> union(ValueQuery<R> other) {
        return new UnionQuery<>(List.of(this, other), List.of("union"));
    }

    // ------------------------------------------------------------------ explicit joins (ROADMAP D44)

    private List<HqlRenderer.JoinBound> joins = List.of();

    /** Sets the entity joins of a join query; the joined entities are roots 1, 2 ... Not public API. */
    /** Whether a selected value is an entity itself ({@code select((o, c) -> c)}, D70). Not public API. */
    boolean selectsEntity() {
        return select.exprs().stream().anyMatch(e -> e instanceof org.lambdaql.engine.ir.Expr.Root);
    }

    ValueQuery<R> withJoins(List<HqlRenderer.JoinBound> joins) {
        this.joins = List.copyOf(joins);
        return this;
    }

    private HqlRenderer renderer(FetchUse use) {
        HqlRenderer r = new HqlRenderer(context.model(), root.getClassLoader()).withJoins(joins)
                .withSelectFetch(use.toOne()).withShapeCache(context.shapeCache());
        if (source != null) source.apply(r);
        return r;
    }

    /** Reads from a derived table or CTE instead of the entity (ROADMAP M8-2). Not public API. */
    ValueQuery<R> withSource(DerivedSource source) {
        this.source = source;
        return this;
    }

    /**
     * Writes this query as the inner query of a derived table or CTE: the values are named after the row type (J6),
     * and limit and offset are written in the HQL. Not public API.
     */
    String renderInner(HqlRenderer inner, List<String> names) {
        return renderInner(inner, names, List.of());
    }

    /** Whether the query has an order, a limit or an offset of its own. Not public API. */
    boolean ordered() {
        return limit != null || offset > 0 || sorts.stream().anyMatch(s -> !s.items().isEmpty());
    }

    /** Whether a selected value is an entity: the entity itself or an association path. Not public API. */
    boolean selectsAnyEntity() {
        return select.exprs().stream().anyMatch(this::isEntity);
    }

    /** The class loader of the main entity. Not public API. */
    ClassLoader entityLoader() {
        return root.getClassLoader();
    }

    /** The selected values with their captured values and lambda class. Not public API. */
    HqlRenderer.ValueBound select() {
        return select;
    }

    /** The group keys, or {@code null} without {@code groupBy}. Not public API. */
    HqlRenderer.ValueBound groupBy() {
        return groupBy;
    }

    /** The conditions on groups. Not public API. */
    List<HqlRenderer.Bound> havings() {
        return havings;
    }

    /** The entity joins. Not public API. */
    List<HqlRenderer.JoinBound> joins() {
        return joins;
    }

    /** The selected values. Not public API. */
    List<Expr> selected() {
        return select.exprs();
    }

    /** Runs a statement whose columns are the columns of this query. Not public API. */
    @SuppressWarnings("unchecked")
    List<R> build(RenderedQuery query) {
        return (List<R>) projector.build(context.rows(query, 0, null, hints));
    }

    /** Renders like {@link #renderInner(HqlRenderer, List)}, and casts the columns that have a type in {@code casts}. */
    String renderInner(HqlRenderer inner, List<String> names, List<org.objectweb.asm.Type> casts) {
        HqlRenderer.ValueBound select = this.select;
        if (casts.stream().anyMatch(java.util.Objects::nonNull)) {
            List<Expr> exprs = new ArrayList<>(select.exprs());
            for (int i = 0; i < exprs.size(); i++) {
                if (casts.get(i) != null) exprs.set(i, Expr.Func.cast(exprs.get(i), casts.get(i)));
            }
            select = new HqlRenderer.ValueBound(exprs, select.captured());
        }
        if (backwards()) throw new IllegalStateException(LqlMessage.KEYSET_BEFORE_IN_SOURCE.format());
        // the rows of a derived table or CTE are values only (an entity is refused, LQL-3071): a fetch has no target
        if (!fetchPlan.isEmpty()) {
            throw groupBy != null ? FetchPlan.onGroups(fetchPlan.paths().getFirst(), roots())
                    : FetchPlan.noTarget(fetchPlan.paths().getFirst(), roots());
        }
        inner.withJoins(joins).withAliases(names).withKeyset(keyset);
        if (source != null) source.apply(inner);
        StringBuilder hql = new StringBuilder(inner.values(root, wheres, select, groupBy, havings, sorts, distinct,
                limit != null || offset > 0).hql());
        if (limit != null) hql.append(" limit ").append(limit);
        if (offset > 0) hql.append(" offset ").append(offset);
        return hql.toString();
    }

    /** The descriptor of the constructor that select calls, or null for one value. Not public API. */
    String rowConstructor() {
        return projection.constructor();
    }

    /** The row type that select builds (a record or Kotlin data class), or null for one value. Not public API. */
    Class<?> rowClass() {
        if (!projection.constructs()) return null;
        try {
            return Class.forName(projection.className().replace('/', '.'), false, loader);
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(org.lambdaql.i18n.LqlMessage.RESULT_CONSTRUCTOR_NOT_FOUND.format(projection.className()), e);
        }
    }

    QueryContext context() {
        return context;
    }

    // ------------------------------------------------------------------ query hints (ROADMAP D86)

    private QueryHints hints = new QueryHints();

    /** Shares the hints of the step before. Not public API. */
    ValueQuery<R> withHints(QueryHints hints) {
        this.hints = hints;
        return this;
    }

    /** The hints of this query. Not public API. */
    QueryHints hints() {
        return hints;
    }

    // ------------------------------------------------------------------ association fetch (ROADMAP D87)

    private FetchPlan fetchPlan = new FetchPlan();

    /**
     * Shares the fetch paths given before {@code select} (D87 6.4). Not public API. The paths are matched with the
     * selected entities when the query runs or {@link #toHql()} is called, not here: the plan is shared with the step
     * before {@code select}, so a path may still be added there after this call.
     * <ul>
     *   <li>Each path needs a selected entity at its start or on it: the entity itself ({@code o}, {@code c} of a join)
     *       or an association path ({@code o.getCustomer()}). The selected entity with the longest path is used.</li>
     *   <li>A path that ends at the selected entity needs nothing more: the query loads that entity.</li>
     *   <li>A to-one rest of the path is a fetch join on the selected entity
     *       ({@link HqlRenderer#withSelectFetch}).</li>
     *   <li>A collection rest is read for the selected values of all rows with one more query
     *       ({@link FetchLoader#loadAll}), in the EntityManager of the main query, before the records are made.</li>
     *   <li>A path with no selected entity on it fails with {@code LQL-3075}, and any path of a {@code groupBy} query
     *       with {@code LQL-3076} (a group has no entity, D70). A to-one step of a longer path is not checked on its own: the longer path must
     *       reach a selected entity.</li>
     * </ul>
     *
     * <p>Example: for {@code fetch(o -> o.getCustomer().getOrders())} and
     * {@code select(o -> new OrderView(o.getId(), o.getCustomer()))}, the customer is the selected entity; its path
     * {@code customer} is the whole to-one step, so only the orders of the customers are read, with one more query.
     *
     * @param fetchPlan the plan of the step before
     * @return this query
     */
    ValueQuery<R> withFetch(FetchPlan fetchPlan) {
        this.fetchPlan = fetchPlan;
        return this;
    }

    /**
     * How the fetch paths apply to the selected entities.
     *
     * @param toOne       the to-one fetch joins past selected entities
     * @param collections the collections read for selected entities
     */
    private record FetchUse(List<HqlRenderer.SelectFetch> toOne, List<CollectionUse> collections) {
        static final FetchUse NONE = new FetchUse(List.of(), List.of());
    }

    /**
     * A collection read for the values of one selected entity.
     *
     * @param column the index of the selected entity
     * @param type   the entity class of that value
     * @param path   the collection path from that value
     */
    private record CollectionUse(int column, Class<?> type, FetchPath path) {
    }

    /**
     * Matches the fetch paths with the selected entities (see {@link #withFetch}).
     *
     * @return the fetch joins and the collections
     * @throws org.lambdaql.exception.TranslationException if a path has no selected entity on it ({@code LQL-3075}), the
     *                                           query has {@code groupBy} ({@code LQL-3076}), or {@code lazy(path)} is
     *                                           used with a select that holds an entity ({@code LQL-3085})
     */
    private FetchUse fetchUse() {
        // lazy(path) reads the EAGER associations of the main entity; a select that holds entities is not covered (D89)
        if (hints.lazyPlan() != null && groupBy == null && select.exprs().stream().anyMatch(this::isEntity)) {
            throw LqlMessage.LAZY_WITH_ENTITY_SELECT.exception();
        }
        if (fetchPlan.isEmpty()) return FetchUse.NONE;
        List<Class<?>> roots = roots();
        List<FetchPath> paths = fetchPlan.paths();
        if (groupBy != null) throw FetchPlan.onGroups(paths.getFirst(), roots);
        List<HqlRenderer.SelectFetch> toOne = new ArrayList<>();
        List<CollectionUse> collections = new ArrayList<>();
        for (FetchPath path : paths) {
            int column = target(path);
            if (column < 0) {
                // a to-one step of a longer path that reaches a selected entity further on: nothing to fetch here
                if (!path.collection() && paths.stream().anyMatch(p -> p.names().size() > path.names().size()
                        && startsWith(p, path.root(), path.names()) && target(p) >= 0)) continue;
                throw FetchPlan.noTarget(path, roots);
            }
            List<String> rest = path.names().subList(selectedPath(column).size(), path.names().size());
            if (rest.isEmpty()) continue;                       // the selected entity is the end of the path
            if (path.collection()) {
                collections.add(new CollectionUse(column, selectedType(column, roots), new FetchPath(0, rest, true)));
            } else {
                toOne.add(new HqlRenderer.SelectFetch(column, rest));
            }
        }
        return new FetchUse(toOne, collections);
    }

    /**
     * Finds the selected entity of a fetch path: of the selected entities whose path starts the fetch path, the one
     * with the longest path (the first one when two are the same).
     *
     * @param path the fetch path
     * @return the index of the selected value, or -1 if no selected entity is on the path
     */
    private int target(FetchPath path) {
        int best = -1;
        for (int i = 0; i < select.exprs().size(); i++) {
            Expr e = select.exprs().get(i);
            if (!isEntity(e) || !startsWith(path, rootOf(e), selectedPath(i))) continue;
            if (best < 0 || selectedPath(i).size() > selectedPath(best).size()) best = i;
        }
        return best;
    }

    /** Whether a selected value is an entity: the entity itself or an association path (D70). */
    private boolean isEntity(Expr e) {
        if (e instanceof Expr.Root) return true;
        return e instanceof Expr.Column c && !c.idPath() && !c.association().isEmpty() && c.association().getLast()
                && context.model().isEntity(c.javaType());
    }

    private static int rootOf(Expr e) {
        return e instanceof Expr.Root r ? r.root() : ((Expr.Column) e).root();
    }

    /** The property names from the root to a selected entity: empty for the entity itself. */
    private List<String> selectedPath(int column) {
        return select.exprs().get(column) instanceof Expr.Column c ? c.path() : List.of();
    }

    /** The entity class of a selected entity. */
    private Class<?> selectedType(int column, List<Class<?>> roots) {
        Expr e = select.exprs().get(column);
        return e instanceof Expr.Column c ? c.javaType() : roots.get(((Expr.Root) e).root());
    }

    /** Whether a fetch path starts at the given root with the given names. */
    private static boolean startsWith(FetchPath path, int root, List<String> names) {
        return path.root() == root && path.names().size() >= names.size()
                && path.names().subList(0, names.size()).equals(names);
    }

    /** The entity class of each entity parameter: the main entity (or row type), then the joined ones. */
    private List<Class<?>> roots() {
        List<Class<?>> roots = new ArrayList<>();
        roots.add(root);
        for (HqlRenderer.JoinBound j : joins) roots.add(j.entity());
        return roots;
    }

    /**
     * Runs the query. With collection fetches, the collections of the selected entities are read before the rows are
     * made into records (D87 6.4), in the persistence context of the main query.
     */
    private List<?> rows(RenderedQuery query, int offset, Integer limit, FetchUse use) {
        if (use.collections().isEmpty()) return context.rows(query, offset, limit, hints);
        return context.rowsWithFetch(query, offset, limit, hints,
                rows -> firstEntity(rows, use),
                (em, rows) -> FetchLoader.loadAll(em, use.collections().stream()
                        .map(c -> new FetchLoader.Source(columnValues(rows, c.column()), c.type(), c.path())).toList(),
                        context.model(), hints));
    }

    /** The first selected entity that has a collection to read, or null when every such value is null. */
    private Object firstEntity(List<?> rows, FetchUse use) {
        for (CollectionUse c : use.collections()) {
            for (Object v : columnValues(rows, c.column())) {
                if (v != null) return v;
            }
        }
        return null;
    }

    /** The values of one selected column: the row itself for one column, else one element of the {@code Object[]}. */
    private List<Object> columnValues(List<?> rows, int column) {
        boolean one = select.exprs().size() == 1;
        List<Object> values = new ArrayList<>(rows.size());
        for (Object row : rows) values.add(one ? row : ((Object[]) row)[column]);
        return values;
    }

    /** The fetch paths of this query. Not public API. */
    FetchPlan fetchPlan() {
        return fetchPlan;
    }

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
    public ValueQuery<R> readOnly() {
        hints.readOnly();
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
    public ValueQuery<R> fetchSize(int rows) {
        hints.fetchSize(rows);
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
    public ValueQuery<R> hint(String name, Object value) {
        hints.hint(name, value);
        return this;
    }
}
