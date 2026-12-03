package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import jakarta.persistence.NonUniqueResultException;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.render.RenderedQuery;
import org.lambdaql.engine.sem.SelectReader;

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
        this.root = root;
        this.context = context;
        this.wheres = List.copyOf(wheres);
        this.select = new HqlRenderer.ValueBound(projection.columns(), selectCaptured);
        this.groupBy = groupBy;
        this.havings = List.copyOf(havings);
        this.sorts = List.copyOf(sorts);
        this.projector = context.projector(projection, loader);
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
     */
    public RenderedQuery toHql() {
        return render(distinct);
    }

    private RenderedQuery render(boolean distinctRows) {
        return renderer().withKeyset(keyset)
                .values(root, wheres, select, groupBy, havings, sorts, distinctRows, limit != null || offset > 0);
    }

    /**
     * Runs the query.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="value"}
     *
     * @return the values in order
     * @throws IllegalStateException if a NULL goes into a primitive constructor argument (rule J4)
     */
    @SuppressWarnings("unchecked")
    public List<R> toList() {
        List<R> rows = (List<R>) projector.build(context.rows(toHql(), offset, limit, hints));
        return backwards() ? OrderedSelectQuery.reversed(rows) : rows;
    }

    /**
     * Runs the query and returns the values as a stream that reads them from the database while it is used, instead of
     * loading every row first (ROADMAP D85). Close the stream after use (try-with-resources): it holds a database
     * cursor. With a shared entity manager (Spring), use it inside a transaction. Selected entities stay in the
     * persistence context until it is cleared.
     * With {@code beforeKeys} the values are read first, because they come from the database backwards.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StreamQueryTest.java">StreamQueryTest</a>):
     * {@snippet class="org.lambdaql.query.StreamQueryTest" region="to-stream"}
     *
     * @return the values in order; close it after use
     * @throws IllegalStateException if a NULL goes into a primitive constructor argument (rule J4)
     */
    @SuppressWarnings("unchecked")
    public java.util.stream.Stream<R> toStream() {
        if (backwards()) return toList().stream();
        return context.resultStream(null, toHql(), offset, limit, hints).map(row -> (R) projector.build(row));
    }

    /**
     * Runs the query with {@code select distinct} and returns the values as a set in order. Repeated values are
     * expected here, so there is no size check (unlike entity {@code toSet()}).
     *
     * @return the distinct values in order
     */
    @SuppressWarnings("unchecked")
    public SequencedSet<R> toSet() {
        List<R> rows = (List<R>) projector.build(context.rows(render(true), offset, limit, hints));
        return new LinkedHashSet<>(backwards() ? OrderedSelectQuery.reversed(rows) : rows);
    }

    /**
     * Returns the first value (in the query order), or empty.
     *
     * @return the first value
     */
    @SuppressWarnings("unchecked")
    public Optional<R> first() {
        if (limit != null && limit == 0) return Optional.empty();
        // reads one row, so the order gets the id tie-breaker as with limit (S9): ties give the same row every time
        if (backwards()) {
            // the first value before the place: read from the start, unless limit or offset count from the place
            if (limit != null || offset > 0) return toList().stream().findFirst();
            RenderedQuery q = renderer().withKeyset(new HqlRenderer.Keyset(true, keyset.row(), keyset.keys(), true))
                    .values(root, wheres, select, groupBy, havings, sorts, distinct, true);
            return ((List<R>) projector.build(context.rows(q, 0, 1, hints))).stream().findFirst();
        }
        RenderedQuery q = renderer().withKeyset(keyset).values(root, wheres, select, groupBy, havings, sorts, distinct, true);
        return ((List<R>) projector.build(context.rows(q, offset, 1, hints))).stream().findFirst();
    }

    /**
     * Returns the only value, or empty.
     *
     * @return the value
     * @throws NonUniqueResultException if two or more rows match
     */
    @SuppressWarnings("unchecked")
    public Optional<R> one() {
        List<R> rows = (List<R>) projector.build(context.rows(toHql(), offset, 2, hints));
        if (rows.size() > 1) throw new NonUniqueResultException(LqlMessage.MORE_THAN_ONE_ROW.format(toHql().hql()));
        return rows.stream().findFirst();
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

    private HqlRenderer renderer() {
        HqlRenderer r = new HqlRenderer(context.model(), root.getClassLoader()).withJoins(joins);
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
        if (backwards()) throw new IllegalStateException(LqlMessage.KEYSET_BEFORE_IN_SOURCE.format());
        inner.withJoins(joins).withAliases(names).withKeyset(keyset);
        if (source != null) source.apply(inner);
        StringBuilder hql = new StringBuilder(inner.values(root, wheres, select, groupBy, havings, sorts, distinct,
                limit != null || offset > 0).hql());
        if (limit != null) hql.append(" limit ").append(limit);
        if (offset > 0) hql.append(" offset ").append(offset);
        return hql.toString();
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
