package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.engine.render.HqlRenderer;
import org.lambdaql.engine.render.RenderedQuery;

import java.util.List;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * A select query after {@code orderBy}, {@code limit} or {@code offset}.
 * <p>
 * Only paging and running are left here, so you cannot add {@code where} after the sort or sort twice
 * (ROADMAP S5; the compiler checks it).
 * When the query is sorted and paged and the sort keys do not contain the id, lambdaQL adds {@code id asc} as the last
 * key (S9), so rows do not move between pages. Without {@code orderBy} there is no order by at all (D73). Paging values go to Hibernate
 * ({@code setFirstResult}/{@code setMaxResults}); they are not in the HQL text.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-page"}
 *
 * @param <T> the entity type
 */
public class OrderedSelectQuery<T> {

    private final Class<T> entityClass;
    private final QueryContext context;
    private final List<HqlRenderer.Bound> wheres;
    private final List<HqlRenderer.SortBound> sorts;
    private Integer limit;
    private int offset;
    private HqlRenderer.Keyset keyset;

    /**
     * Creates the query. Use {@code SelectQuery.orderBy}, {@code limit} or {@code offset} instead.
     *
     * @param entityClass the entity class
     * @param context     the builder context
     * @param wheres      the conditions so far
     * @param sorts       the sort keys, one entry per sort lambda (empty for paging only)
     */
    OrderedSelectQuery(Class<T> entityClass, QueryContext context, List<HqlRenderer.Bound> wheres,
                       List<HqlRenderer.SortBound> sorts) {
        this.entityClass = entityClass;
        this.context = context;
        this.wheres = List.copyOf(wheres);
        this.sorts = List.copyOf(sorts);
    }

    /**
     * Returns at most {@code count} rows.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-page"}
     *
     * @param count the most rows to return (0 or more)
     * @return this query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public OrderedSelectQuery<T> limit(int count) {
        if (count < 0) throw new IllegalArgumentException(LqlMessage.LIMIT_NEGATIVE.format(count));
        this.limit = count;
        return this;
    }

    /**
     * Skips the first {@code count} rows.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-page"}
     *
     * @param count rows to skip (0 or more)
     * @return this query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public OrderedSelectQuery<T> offset(int count) {
        if (count < 0) throw new IllegalArgumentException(LqlMessage.OFFSET_NEGATIVE.format(count));
        this.offset = count;
        return this;
    }

    /**
     * Keyset paging: returns the rows that come after {@code row} in this order (ROADMAP D83).
     * The sort key values are read from the row, and the condition is written from them, so the database does not read
     * and drop the rows before (as {@code offset} does), and rows added before the place do not move the page.
     * The id is added as the last key when the keys do not contain it (S9), so every row has its own place.
     * {@code limit} and {@code offset} still apply after the place.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-after"}
     *
     * @param row the last row of the page before, usually from the same query
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     * @throws NullPointerException  if {@code row} is null
     */
    public OrderedSelectQuery<T> after(T row) {
        this.keyset = new HqlRenderer.Keyset(false, Objects.requireNonNull(row, "row"), null, false);
        return requireOrder();
    }

    /**
     * Keyset paging: returns the rows that come before {@code row} in this order (ROADMAP D83). With {@code limit}, these
     * are the rows just before {@code row} (the page before), still in this order. {@code offset} skips rows from
     * {@code row} backwards.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-before"}
     *
     * @param row the first row of the page after, usually from the same query
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     * @throws NullPointerException  if {@code row} is null
     */
    public OrderedSelectQuery<T> before(T row) {
        this.keyset = new HqlRenderer.Keyset(true, Objects.requireNonNull(row, "row"), null, false);
        return requireOrder();
    }

    /**
     * Keyset paging with the sort key values: returns the rows after the place they give (ROADMAP D83). Give one value
     * per sort key in key order, then the id when the sort keys do not contain it (S9). Use this when the values come from outside,
     * for example from a request.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-keys"}
     *
     * @param keys the sort key values; {@code null} is a NULL key value
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     */
    public OrderedSelectQuery<T> afterKeys(Object... keys) {
        this.keyset = new HqlRenderer.Keyset(false, null, keys == null ? new Object[]{null} : keys.clone(), false);
        return requireOrder();
    }

    /**
     * Keyset paging with the sort key values: returns the rows before the place they give (ROADMAP D83). See
     * {@link #afterKeys(Object...)} for the values and {@link #before(Object)} for the order of the rows.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/KeysetPagingTest.java">KeysetPagingTest</a>):
     * {@snippet class="org.lambdaql.query.KeysetPagingTest" region="keyset-keys"}
     *
     * @param keys the sort key values; {@code null} is a NULL key value
     * @return this query
     * @throws IllegalStateException if the query has no {@code orderBy}
     */
    public OrderedSelectQuery<T> beforeKeys(Object... keys) {
        this.keyset = new HqlRenderer.Keyset(true, null, keys == null ? new Object[]{null} : keys.clone(), false);
        return requireOrder();
    }

    private OrderedSelectQuery<T> requireOrder() {
        if (sorts.stream().allMatch(s -> s.items().isEmpty())) {
            throw new IllegalStateException(LqlMessage.KEYSET_NO_ORDER.format());
        }
        return this;
    }

    /**
     * Builds the HQL and the parameter values with the current captured values (including run-time directions).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-basic"}
     *
     * @return the HQL and its parameters
     */
    public RenderedQuery toHql() {
        return renderer().withKeyset(keyset)
                .select(entityClass, wheres, sorts, isPaged());
    }

    /**
     * Runs the query and returns the rows in order.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-page"}
     *
     * @return the rows
     */
    public List<T> toList() {
        List<T> rows = context.resultList(entityClass, toHql(), offset, limit, hints);
        return backwards() ? reversed(rows) : rows;
    }

    /**
     * Runs the query and returns the rows as a stream that reads them from the database while it is used, instead of
     * loading every row first (ROADMAP D85). Close the stream after use (try-with-resources): it holds a database
     * cursor. With a shared entity manager (Spring), use it inside a transaction. The entities read stay in the
     * persistence context until it is cleared.
     * With {@code before} the rows are read first, because they come from the database backwards.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StreamQueryTest.java">StreamQueryTest</a>):
     * {@snippet class="org.lambdaql.query.StreamQueryTest" region="to-stream"}
     *
     * @return the rows in order; close it after use
     */
    public java.util.stream.Stream<T> toStream() {
        if (backwards()) return toList().stream();
        return context.resultStream(entityClass, toHql(), offset, limit, hints);
    }

    /** {@code before}: the rows were read from the place backwards, so they are reversed back to this order. */
    private boolean backwards() {
        return keyset != null && keyset.before();
    }

    static <E> List<E> reversed(List<E> rows) {
        List<E> out = new java.util.ArrayList<>(rows);
        java.util.Collections.reverse(out);
        return out;
    }

    /**
     * Returns the first row in this order (after {@code offset}), or empty if there is no row.
     * Only one row is read.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="first"}
     *
     * @return the first row, or {@link Optional#empty()}
     */
    public Optional<T> first() {
        if (limit != null && limit == 0) return Optional.empty();
        if (backwards()) {
            // the first row before the place: read from the start, unless limit or offset count from the place
            if (limit != null || offset > 0) return toList().stream().findFirst();
            RenderedQuery q = renderer().withKeyset(new HqlRenderer.Keyset(true, keyset.row(), keyset.keys(), true))
                    .select(entityClass, wheres, sorts, true);
            return context.resultList(entityClass, q, 0, 1, hints).stream().findFirst();
        }
        RenderedQuery q = renderer().withKeyset(keyset)
                .select(entityClass, wheres, sorts, true);
        return context.resultList(entityClass, q, offset, 1, hints).stream().findFirst();
    }

    private boolean isPaged() {
        return limit != null || offset > 0 || keyset != null;
    }

    /**
     * Runs the query and returns the rows as a set that keeps the row order ({@link LinkedHashSet}).
     * The set has the same rows as {@link #toList()}: Hibernate returns each entity once, also after an explicit join,
     * and a repeated object would keep its first place (D68).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="to-set"}
     *
     * @return the rows in order
     * @throws IllegalStateException if the entity's {@code equals}/{@code hashCode} treat two different rows as equal:
     *                               one of them would be lost without a sign
     */
    public SequencedSet<T> toSet() {
        return DmlParts.toSet(toList());
    }

    /**
     * Selects values in this order: {@code orderBy(...).select(o -> o.getPrice())}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="value"}
     *
     * @param clause the select lambda
     * @param <R>    the value type
     * @return the value query (with this order, limit and offset)
     */
    public <R> ValueQuery<R> select(SelectQuery.Select<T, R> clause) {
        var ref = QueryContext.read(clause);
        var projection = context.analyzeSelect(ref, List.of(entityClass));
        org.lambdaql.engine.sem.SelectReader.checkGrouping(projection.columns(), List.of(), List.of(), ref.describe());
        return new ValueQuery<R>(entityClass, context, wheres, projection, ref.capturedArgs(), ref.classLoader(), null, List.of(),
                sorts, limit, offset).withJoins(joins).withKeyset(keyset).withHints(hints);
    }

    // ------------------------------------------------------------------ explicit joins (ROADMAP D44)

    private List<HqlRenderer.JoinBound> joins = List.of();

    /** Sets the entity joins of a join query; the joined entities are roots 1, 2 ... Not public API. */
    OrderedSelectQuery<T> withJoins(List<HqlRenderer.JoinBound> joins) {
        this.joins = List.copyOf(joins);
        return this;
    }

    private boolean distinct;

    /** Makes the rows distinct ({@code select distinct e0}) for a join query. Not public API. */
    OrderedSelectQuery<T> withDistinct(boolean distinct) {
        this.distinct = distinct;
        return this;
    }

    /** The keyset place, or null. Not public API. */
    HqlRenderer.Keyset keyset() {
        return keyset;
    }

    /** Whether the rows are distinct. Not public API. */
    boolean isDistinct() {
        return distinct;
    }

    private HqlRenderer renderer() {
        return new HqlRenderer(context.model(), entityClass.getClassLoader()).withJoins(joins).withDistinct(distinct);
    }

    // ------------------------------------------------------------------ query hints (ROADMAP D86)

    private QueryHints hints = new QueryHints();

    /** Shares the hints of the step before. Not public API. */
    OrderedSelectQuery<T> withHints(QueryHints hints) {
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
    public OrderedSelectQuery<T> readOnly() {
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
    public OrderedSelectQuery<T> fetchSize(int rows) {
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
    public OrderedSelectQuery<T> hint(String name, Object value) {
        hints.hint(name, value);
        return this;
    }
}
