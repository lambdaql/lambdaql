package org.lambdaql.query;

import org.lambdaql.i18n.LqlMessage;
import jakarta.persistence.NonUniqueResultException;
import org.lambdaql.engine.ir.Expr;
import org.lambdaql.engine.ir.Pred;
import org.lambdaql.engine.ir.SortItem;
import org.lambdaql.engine.load.LambdaRef;
import org.lambdaql.engine.render.HqlRenderer;
import org.objectweb.asm.Type;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.SequencedSet;

/**
 * A select query on one entity: {@code qb.from(Order.class).where(...).toList()}.
 * <p>
 * Each {@link #where(Where)} call adds a condition; all conditions are joined with AND.
 * The lambda is analyzed when you call {@code where} (errors show up early), and only once per lambda class.
 * The HQL is built when the query runs, because captured values can change the HQL
 * (for example a null value gives {@code is null}).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-list"}
 *
 * @param <T> the entity type
 */
public class SelectQuery<T> {

    private final Class<T> entityClass;
    private final QueryContext context;
    private final List<HqlRenderer.Bound> wheres = new ArrayList<>();

    /**
     * A condition lambda: {@code o -> o.getStatus() == 1}.
     *
     * @param <U> the entity type
     */
    @FunctionalInterface
    public interface Where<U> extends Serializable {
        /**
         * The condition. lambdaQL reads this method's bytecode; it never calls it.
         *
         * @param obj the entity
         * @return the condition
         */
        boolean clause(U obj);
    }


    /**
     * A value lambda: {@code o -> o.getPrice()} or {@code o -> new OrderView(...)}.
     *
     * @param <T> the entity type
     * @param <R> the value type
     */
    @FunctionalInterface
    public interface Select<T, R> extends Serializable {
        /**
         * The value. lambdaQL reads this method's bytecode; it never calls it.
         *
         * @param entity the entity
         * @return the value
         */
        R clause(T entity);
    }

    /**
     * Creates a select query. Use {@link QueryBuilder#from(Class)} instead.
     *
     * @param entityClass the entity class
     * @param context     the builder context
     */
    SelectQuery(Class<T> entityClass, QueryContext context) {
        this.entityClass = entityClass;
        this.context = context;
    }

    /**
     * Adds a condition. Several calls are joined with AND.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SelectQueryTest" region="where-many"}
     *
     * @param condition the condition lambda
     * @return this query
     * @throws org.lambdaql.exception.LambdaAnalysisException if the lambda cannot become a condition
     */
    public SelectQuery<T> where(Where<T> condition) {
        LambdaRef ref = QueryContext.read(condition);
        Pred pred = context.analyzeWhere(ref, List.of(entityClass));
        wheres.add(new HqlRenderer.Bound(pred, ref.capturedArgs(), ref.lambdaClass()));
        return this;
    }

    /**
     * Adds a condition that can use subqueries: {@code (o, sub) -> sub.from(Item.class).where(i -> ...).exists()}
     * (ROADMAP M8). Several calls are joined with AND.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SubqueryTest.java">SubqueryTest</a>):
     * {@snippet class="org.lambdaql.query.SubqueryTest" region="exists"}
     *
     * @param condition the condition lambda
     * @return this query
     * @throws org.lambdaql.exception.LambdaAnalysisException if the lambda cannot become a condition
     */
    public SelectQuery<T> where(WhereSub<T> condition) {
        LambdaRef ref = QueryContext.read(condition);
        Pred pred = context.analyzeWhere(ref, List.of(entityClass));
        wheres.add(new HqlRenderer.Bound(pred, ref.capturedArgs(), ref.lambdaClass()));
        return this;
    }

    /**
     * Builds the HQL and the parameter values with the current captured values. Useful for logs and tests.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-hql"}
     *
     * @return the HQL and its parameters
     */
    public RenderedQuery toHql() {
        fetchPlan.requireMainEntity(roots());      // the rows are main entities only (D87 5.3)
        return renderer().select(entityClass, wheres);
    }

    /**
     * Builds the HQL like {@link #toHql()}, without the HQL shape cache: every call renders. For tests that compare
     * the cached result with a plain render. Not public API.
     *
     * @return the HQL and its parameters
     */
    RenderedQuery toHqlWithoutCache() {
        fetchPlan.requireMainEntity(roots());
        return renderer().withShapeCache(null).select(entityClass, wheres);
    }

    /**
     * Runs the query and returns all rows.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-list"}
     *
     * @return the matching entities
     */
    public List<T> toList() {
        return context.resultListWithFetch(entityClass, toHql(), 0, null, hints, fetchPlan);
    }

    /**
     * Runs the query and returns the rows as a stream that reads them from the database while it is used, instead of
     * loading every row first (ROADMAP D85). Close the stream after use (try-with-resources): it holds a database
     * cursor. With a shared entity manager (Spring), use it inside a transaction (or with open-in-view): without
     * one it fails with {@code LQL-4056} when you call this method. The entities read stay in the
     * persistence context until it is cleared.
     * With a collection {@code fetch} the rows are read first, as {@link #toList()} does, and then given as a stream:
     * the queries run when you call this method, no cursor is opened, and no transaction is needed (ROADMAP D87).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/StreamQueryTest.java">StreamQueryTest</a>):
     * {@snippet class="org.lambdaql.query.StreamQueryTest" region="to-stream"}
     *
     * @return the matching entities; close it after use
     * @throws jakarta.persistence.TransactionRequiredException if a Spring shared entity manager has no transaction or
     *                                                          open-in-view entity manager (not with a collection
     *                                                          {@code fetch}, which opens no cursor)
     */
    public java.util.stream.Stream<T> toStream() {
        // a collection fetch reads the rows first (D87 6.7): its owner queries cannot run while a cursor is open
        if (!fetchPlan.collections().isEmpty() || hints.lazyCollections()) return toList().stream();
        return context.resultStream(entityClass, toHql(), 0, null, hints);
    }

    /**
     * Returns the first row, or empty if there is no row.
     * Without {@code orderBy} there is no order by, so "first" is any matching row (ROADMAP D73).
     * To choose the order, use {@code orderBy(...).first()}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="first"}
     *
     * @return the first row, or {@link Optional#empty()}
     */
    public Optional<T> first() {
        return limit(1).first();
    }

    /**
     * Returns the only row, or empty if there is no row.
     * Use it when the condition can match at most one row, for example a unique key.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="one"}
     *
     * @return the row, or {@link Optional#empty()}
     * @throws NonUniqueResultException if two or more rows match
     */
    public Optional<T> one() {
        // with a collection fetch, the collections of both rows are read before the error below: one more query on the
        // error path only, so the main query and the owner queries keep one persistence context (D87 6.3)
        List<T> rows = context.resultListWithFetch(entityClass, toHql(), 0, 2, hints, fetchPlan);
        if (rows.size() > 1) {
            throw new NonUniqueResultException(LqlMessage.MORE_THAN_ONE_ROW.format(toHql().hql()));
        }
        return rows.stream().findFirst();
    }

    /**
     * Counts the rows that match. For a paged screen, count with this query, then add {@code orderBy} and paging.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="count"}
     *
     * @return the number of rows
     */
    public long count() {
        return context.resultList(Long.class, countHql(), 0, null, hints).get(0);
    }

    /**
     * Counts the rows whose value of one column is not NULL: {@code select count(e0.description) from ...}.
     * After {@link #distinct()} each different value is counted once: {@code count(distinct e0.customer.id)}.
     * The entity itself, {@code o -> o}, is the whole row: {@code select count(*) from ...} (ROADMAP D69).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CountColumnTest.java">CountColumnTest</a>):
     * {@snippet class="org.lambdaql.query.CountColumnTest" region="count-column"}
     * {@snippet class="org.lambdaql.query.CountColumnTest" region="count-distinct"}
     * {@snippet class="org.lambdaql.query.CountColumnTest" region="count-row"}
     *
     * @param column the column lambda, for example {@code o -> o.getDescription()} or {@code o -> o.getCustomer().getId()};
     *               {@code o -> o} for every row
     * @return the number of non-NULL values, or of different non-NULL values after {@link #distinct()}
     * @throws org.lambdaql.exception.LambdaAnalysisException if the lambda is not one value of the entity
     */
    public long count(Select<T, ?> column) {
        return context.resultList(Long.class, countHql(column, distinct), 0, null, hints).get(0);
    }

    /**
     * Makes the query distinct: {@code count(column)} then counts each different value once
     * ({@code count(distinct x)}), and the rows are read with {@code select distinct e0}. Without a join the rows
     * of the entity are already different, so only {@code count(column)} changes.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/CountColumnTest.java">CountColumnTest</a>):
     * {@snippet class="org.lambdaql.query.CountColumnTest" region="count-distinct"}
     *
     * @return this
     */
    public SelectQuery<T> distinct() {
        this.distinct = true;
        return this;
    }

    /**
     * Builds the HQL used by {@link #count(Select)}. The column lambda is read like
     * a {@code select} lambda and its value is put in {@code count(...)}, so paths join the same way as in
     * {@code select}.
     *
     * @param column   the column lambda
     * @param distinct {@code count(distinct x)} instead of {@code count(x)}
     * @return {@code select count(x) from ...}
     */
    RenderedQuery countHql(Select<T, ?> column, boolean distinct) {
        LambdaRef ref = QueryContext.read(column);
        if (context.isWholeRow(ref)) {          // count(o -> o): every row, count(*)
            return distinct ? renderer().count(entityClass, wheres) : renderer().countAll(entityClass, wheres);
        }
        var projection = context.analyzeSelect(ref, List.of(entityClass));
        if (projection.constructs() || projection.columns().size() != 1
                || projection.columns().get(0) instanceof org.lambdaql.engine.ir.Expr.Aggregate) {
            throw org.lambdaql.i18n.LqlMessage.COUNT_COLUMN_NOT_VALUE.exceptionAt(ref.describe());
        }
        var fn = distinct ? org.lambdaql.engine.ir.Expr.Aggregate.Fn.COUNT_DISTINCT : org.lambdaql.engine.ir.Expr.Aggregate.Fn.COUNT;
        var counted = new org.lambdaql.engine.sem.SelectReader.Projection(
                List.of(new org.lambdaql.engine.ir.Expr.Aggregate(fn, projection.columns().get(0), org.objectweb.asm.Type.LONG_TYPE)), null, null);
        return new ValueQuery<Long>(entityClass, context, wheres, counted, ref.capturedArgs(), ref.classLoader(), null, List.of(),
                List.of(), null, 0).withJoins(joins).toHql();
    }

    /**
     * Checks if at least one row matches. Only one row is read, and no entity is loaded.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ResultQueryTest.java">ResultQueryTest</a>):
     * {@snippet class="org.lambdaql.query.ResultQueryTest" region="exists"}
     *
     * @return {@code true} if a row matches
     */
    public boolean exists() {
        return !context.resultList(Integer.class, existsHql(), 0, 1, hints).isEmpty();
    }

    /**
     * Builds the HQL used by {@link #count()}.
     *
     * @return {@code select count(e0) from ...}
     */
    RenderedQuery countHql() {
        return renderer().count(entityClass, wheres);
    }

    /**
     * Builds the HQL used by {@link #exists()}.
     *
     * @return {@code select 1 from ...}
     */
    RenderedQuery existsHql() {
        return renderer().exists(entityClass, wheres);
    }

    /**
     * Sorts with the builder: {@code (o, by) -> by.desc(o.getPrice()).asc(o.getId())}.
     * The lambda must be one straight chain of {@code by} calls (S4).
     * Association paths used only here become {@code LEFT JOIN}s, so rows without the association stay (S8).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-basic"}
     *
     * @param spec the sort lambda
     * @return the sorted query (only paging and running are left)
     * @throws org.lambdaql.exception.LambdaAnalysisException if the lambda is not a chain of {@code by} calls,
     *                                                       or a key cannot become SQL
     */
    public OrderedSelectQuery<T> orderBy(SortBy<T> spec) {
        LambdaRef ref = QueryContext.read(spec);
        List<SortItem> items = context.analyzeSortBy(ref, List.of(entityClass));
        return new OrderedSelectQuery<>(entityClass, context, wheres, List.of(new HqlRenderer.SortBound(items, ref.capturedArgs(), false, ref.lambdaClass()))).withJoins(joins).withDistinct(distinct).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Sorts with a reusable {@link SortSpec}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-spec"}
     *
     * @param spec the spec
     * @return the sorted query
     * @throws IllegalArgumentException                      if the spec is for another entity class,
     *                                                       or a path part ({@link SortSpec#ofPath}) is not a property
     * @throws org.lambdaql.exception.LambdaAnalysisException if a lambda of the spec cannot become SQL
     */
    public OrderedSelectQuery<T> orderBy(SortSpec<T> spec) {
        Objects.requireNonNull(spec, "spec");
        if (!spec.type().isAssignableFrom(entityClass)) {
            throw new IllegalArgumentException(LqlMessage.SORT_SPEC_TYPE.format(spec.type().getName(), entityClass.getName()));
        }
        return new OrderedSelectQuery<>(entityClass, context, wheres, spec.bind(context, entityClass)).withJoins(joins).withDistinct(distinct).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Sorts by one key with a direction: {@code orderBy(o -> o.getPrice(), Direction.DESC)}.
     * The direction can be a value known only at run time.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="sort-key"}
     *
     * @param key       the key lambda or a getter reference
     * @param direction the direction (and NULL position)
     * @return the sorted query
     * @throws NullPointerException                          if {@code direction} is null
     * @throws org.lambdaql.exception.LambdaAnalysisException if the key cannot become SQL
     */
    public OrderedSelectQuery<T> orderBy(SortBy<T> key, Direction direction) {
        Objects.requireNonNull(direction, "direction");
        LambdaRef ref = QueryContext.read(key);
        Expr k = context.analyzeSortKey(ref, entityClass);
        SortItem item = new SortItem(k, SortItem.Kind.SORT, new Expr.Const(direction, Type.getType(Direction.class)));
        return new OrderedSelectQuery<>(entityClass, context, wheres, List.of(new HqlRenderer.SortBound(List.of(item), ref.capturedArgs()))).withJoins(joins).withDistinct(distinct).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Returns at most {@code count} rows, without your own sort.
     * Without {@code orderBy} there is no order by, so which rows come is up to the database; add {@code orderBy} for
     * stable pages (ROADMAP D73).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="page-only"}
     *
     * @param count the most rows to return (0 or more)
     * @return the paged query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public OrderedSelectQuery<T> limit(int count) {
        return new OrderedSelectQuery<>(entityClass, context, wheres, List.of()).limit(count).withJoins(joins).withDistinct(distinct).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Skips the first {@code count} rows, without your own sort.
     * Without {@code orderBy} there is no order by, so which rows come is up to the database; add {@code orderBy} for
     * stable pages (ROADMAP D73).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SortQueryTest.java">SortQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SortQueryTest" region="page-only"}
     *
     * @param count rows to skip (0 or more)
     * @return the paged query
     * @throws IllegalArgumentException if {@code count} is negative
     */
    public OrderedSelectQuery<T> offset(int count) {
        return new OrderedSelectQuery<>(entityClass, context, wheres, List.of()).offset(count).withJoins(joins).withDistinct(distinct).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Selects values instead of entities: one value {@code o -> o.getPrice()}, or a record/DTO
     * {@code o -> new OrderView(o.getId(), o.getCustomer().getName())} (ROADMAP M9). Aggregates over all rows
     * ({@code o -> new Total(Agg.count(), Agg.avg(o.getPrice()))}) are allowed. The entity itself is a value too:
     * {@code o -> o} gives the same rows as {@code toList()} (ROADMAP D70).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="record"}
     *
     * @param clause the select lambda
     * @param <R>    the value type
     * @return the value query
     * @throws org.lambdaql.exception.LambdaAnalysisException if the lambda is not a value or one constructor call, or mixes
     *                                                       aggregates with other values (J3)
     */
    public <R> ValueQuery<R> select(Select<T, R> clause) {
        LambdaRef ref = QueryContext.read(clause);
        var selected = context.selected(ref, List.of(entityClass));
        org.lambdaql.engine.sem.SelectReader.checkGrouping(selected.projection().columns(), List.of(), List.of(), ref::describe);
        ValueQuery<R> values = new ValueQuery<R>(entityClass, context, wheres, selected, ref.capturedArgs(), ref.classLoader(), null, List.of(),
                List.of(), null, 0).withJoins(joins).withHints(hints).withFetch(fetchPlan);
        return distinct ? values.distinct() : values;
    }

    /**
     * Groups the rows: one key {@code o -> o.getCustomer().getId()} or many keys
     * {@code o -> List.of(o.getCustomer().getId(), o.getStatus())} (ROADMAP D27).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProjectionTest.java">ProjectionTest</a>):
     * {@snippet class="org.lambdaql.query.ProjectionTest" region="group-by"}
     *
     * @param keys the key lambda
     * @return the grouped query: {@code having}, then {@code select}
     */
    public GroupedQuery<T> groupBy(GroupBy<T> keys) {
        LambdaRef ref = QueryContext.read(keys);
        return new GroupedQuery<>(entityClass, context, wheres,
                new HqlRenderer.ValueBound(context.analyzeGroupKeys(ref, List.of(entityClass)), ref.capturedArgs(), ref.lambdaClass())).withHints(hints).withFetch(fetchPlan);
    }

    /**
     * Adds an inner join with another entity: {@code join(Customer.class, (o, c) -> o.getCustomer().getId() == c.getId())}
     * (ROADMAP D44). Hibernate writes it as an entity join {@code join Customer e1 on ...}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join"}
     *
     * @param entity    the joined entity class
     * @param condition the join condition
     * @param <U>       the joined entity type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> join(Class<U> entity, SelectJoinQuery.JoinOn<T, U> condition) {
        return new SelectJoinQuery<>(this, List.of(), List.of(), entity, false, condition);
    }

    /**
     * Adds a left join with another entity: rows of the main entity without a match stay (ROADMAP D44).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="left-join"}
     *
     * @param entity    the joined entity class
     * @param condition the join condition
     * @param <U>       the joined entity type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> leftJoin(Class<U> entity, SelectJoinQuery.JoinOn<T, U> condition) {
        return new SelectJoinQuery<>(this, List.of(), List.of(), entity, true, condition);
    }

    /**
     * Adds a cross join with another entity: every pair of rows, for example all customers with all products
     * (ROADMAP D45). The name says that the product of rows is meant; put the conditions in {@code where}.
     * To join on a condition, use {@link #join(Class, SelectJoinQuery.JoinOn)}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="cross-join"}
     *
     * @param entity the joined entity class
     * @param <U>    the joined entity type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> crossJoin(Class<U> entity) {
        return new SelectJoinQuery<>(this, List.of(), List.of(), entity, false, null);
    }

    /**
     * Joins the rows of a CTE: {@code with t as (...) select e0 from X e0 join t e1 on ...} (ROADMAP D44 extension).
     * The row type of the CTE is the second lambda parameter; its accessors read the CTE columns.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-cte"}
     *
     * @param cte       the CTE from {@code qb.with(...)}
     * @param condition the join condition
     * @param <U>       the row type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> join(Cte<U> cte, SelectJoinQuery.JoinOn<T, U> condition) {
        return new SelectJoinQuery<>(this, List.of(), List.of(), cte.source.rowType, false, condition, cte.source.joinSource());
    }

    /**
     * Left-joins the rows of a CTE: rows of the main entity without a match stay (ROADMAP D44 extension).
     *
     * @param cte       the CTE from {@code qb.with(...)}
     * @param condition the join condition
     * @param <U>       the row type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> leftJoin(Cte<U> cte, SelectJoinQuery.JoinOn<T, U> condition) {
        return new SelectJoinQuery<>(this, List.of(), List.of(), cte.source.rowType, true, condition, cte.source.joinSource());
    }

    /**
     * Joins the rows of a query as a derived table: {@code join (select ...) e1 on ...} (ROADMAP D44 extension).
     * The query must select a record or a Kotlin data class (J5); its accessors read the columns.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-derived"}
     *
     * @param rows      the inner query
     * @param condition the join condition
     * @param <U>       the row type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> join(ValueQuery<U> rows, SelectJoinQuery.JoinOn<T, U> condition) {
        DerivedSource d = new DerivedSource(rows, null);
        return new SelectJoinQuery<>(this, List.of(), List.of(), d.rowType, false, condition, d.joinSource());
    }

    /**
     * Left-joins the rows of a query as a derived table (ROADMAP D44 extension).
     *
     * @param rows      the inner query
     * @param condition the join condition
     * @param <U>       the row type
     * @return the join query
     */
    public <U> SelectJoinQuery<T, U> leftJoin(ValueQuery<U> rows, SelectJoinQuery.JoinOn<T, U> condition) {
        DerivedSource d = new DerivedSource(rows, null);
        return new SelectJoinQuery<>(this, List.of(), List.of(), d.rowType, true, condition, d.joinSource());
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

    // ------------------------------------------------------------------ explicit joins (ROADMAP D44)

    private List<HqlRenderer.JoinBound> joins = List.of();

    /** Sets the entity joins of a join query; the joined entities are roots 1, 2 ... Not public API. */
    SelectQuery<T> withJoins(List<HqlRenderer.JoinBound> joins) {
        this.joins = List.copyOf(joins);
        return this;
    }

    private boolean distinct;

    /** Makes the rows distinct ({@code select distinct e0}) for a join query. Not public API. */
    SelectQuery<T> withDistinct(boolean distinct) {
        this.distinct = distinct;
        return this;
    }

    /** Whether the rows are distinct. Not public API. */
    boolean isDistinct() {
        return distinct;
    }

    /** The entity class of each entity parameter: the main entity, then the joined ones (for fetch messages). */
    private List<Class<?>> roots() {
        List<Class<?>> roots = new java.util.ArrayList<>();
        roots.add(entityClass);
        for (HqlRenderer.JoinBound j : joins) roots.add(j.entity());
        return roots;
    }

    private HqlRenderer renderer() {
        // the to-one fetch paths are written only by the entity select, not by count and exists (D87)
        return new HqlRenderer(context.model(), entityClass.getClassLoader()).withJoins(joins).withDistinct(distinct)
                .withFetch(fetchPlan.toOne()).withShapeCache(context.shapeCache());
    }

    /** Adds a condition that was analyzed with all join roots. Not public API. */
    void addWhere(HqlRenderer.Bound where) {
        wheres.add(where);
    }

    List<HqlRenderer.JoinBound> joins() {
        return joins;
    }

    Class<T> entityClass() {
        return entityClass;
    }

    QueryContext context() {
        return context;
    }

    List<HqlRenderer.Bound> wheres() {
        return wheres;
    }

    // ------------------------------------------------------------------ query hints (ROADMAP D86)

    private QueryHints hints = new QueryHints();

    /** Shares the hints of the step before. Not public API. */
    SelectQuery<T> withHints(QueryHints hints) {
        this.hints = hints;
        return this;
    }

    /** The hints of this query. Not public API. */
    QueryHints hints() {
        return hints;
    }

    // ------------------------------------------------------------------ association fetch (ROADMAP D87)

    private FetchPlan fetchPlan = new FetchPlan();

    /** Shares the fetch paths of the step before. Not public API. */
    SelectQuery<T> withFetch(FetchPlan fetchPlan) {
        this.fetchPlan = fetchPlan;
        return this;
    }

    /** The fetch paths of this query. Not public API. */
    FetchPlan fetchPlan() {
        return fetchPlan;
    }

    /**
     * Reads an association together with the entities (ROADMAP D87), so using it later sends no more SQL (no N+1
     * selects). The path is a getter chain from the entity: every part before the last is a to-one association
     * ({@code @ManyToOne}, {@code @OneToOne}), and the last part is a to-one association or a collection.
     * <ul>
     *   <li>A to-one association is read by the same query ({@code left join fetch}).</li>
     *   <li>A collection ({@code @OneToMany}, {@code @ElementCollection}, also a value {@code Map}; {@code @ManyToMany},
     *       sets and maps of entities are not tested) is read by its own query after the rows: {@code select x
     *       from Owner x left join fetch x.collection where x in :owners}, for at most 500 owners at a time. So the
     *       rows are not repeated for each element, an owner on many rows is read once, and {@code limit} and {@code
     *       offset} still count rows of this entity.</li>
     * </ul>
     * Both queries use one EntityManager, so the collections are filled on the entities you get. It is the
     * EntityManager of the builder when it keeps the rows: a plain EntityManager, or a Spring shared EntityManager in a
     * transaction or with open-in-view (the entities stay managed). Otherwise ({@code new QueryBuilder(emf)}, or a Spring
     * shared EntityManager with no transaction) a new EntityManager is opened and closed after, and the entities come
     * back detached with their collections loaded. If the EntityManager of the builder does not keep the rows
     * ({@code contains} is false, for example a container's transaction-scoped EntityManager outside a transaction),
     * the main query runs again on a new EntityManager. A collection is read when its query runs, so a change that
     * another transaction makes between the two queries can be seen.
     * Call it again for more paths; a path given twice is read once, and {@code o.getCustomer().getOrders()} also reads
     * {@code o.getCustomer()}. The paths apply to the whole query, also when they are given before {@code orderBy},
     * {@code limit} or {@code select}. {@code count()} and {@code exists()} ignore them.
     * With {@code select}, the paths are read for the entities in the selected values, such as
     * {@code o.getCustomer()} in {@code select(o -> new OrderView(o.getId(), o.getCustomer()))}: a path must start at a
     * selected entity or go through one, so a select of values only fails with {@code LQL-3075}, and {@code groupBy}
     * with {@code LQL-3076}, when the query runs (see {@link ValueQuery}).
     * {@code fetch} changes the query object it is called on, which the earlier steps share (like hints). So if you
     * use the same base query later for a select of values only or for {@code groupBy}, it fails with
     * {@code LQL-3075} or {@code LQL-3076}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/FetchQueryTest.java">FetchQueryTest</a>):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-path"}
     *
     * <p>Example of a collection (from the same test):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-collection"}
     *
     * <p>Example with {@code select} (from the same test):
     * {@snippet class="org.lambdaql.query.FetchQueryTest" region="fetch-projection"}
     *
     * @param path the path lambda, for example {@code o -> o.getCustomer()} or {@code o -> o.getCustomer().getOrders()};
     *             a getter reference such as {@code Order::getCustomer} also works
     * @return this query
     * @throws org.lambdaql.exception.TranslationException if the path does not end at an association ({@code LQL-3072}), is not a
     *                                           getter chain ({@code LQL-3073}), or goes past a collection
     *                                           ({@code LQL-3074})
     */
    public SelectQuery<T> fetch(Select<T, ?> path) {
        LambdaRef ref = QueryContext.read(path);
        fetchPlan.add(context.analyzeFetch(ref, List.of(entityClass)));
        return this;
    }

    /**
     * Reads the entities as read-only (ROADMAP D86). Hibernate keeps no snapshot of them for dirty checking, so a large
     * read uses less memory and the flush has less to check. Changes made to these entities are not written to the
     * database. Entities that are already in the persistence context stay as they are. This sends the JPA hint
     * {@code org.hibernate.readOnly}; a provider that does not know it ignores it. The hint applies to the whole
     * query, also when it is given before {@code orderBy}, {@code select} or {@code join}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueryHintsTest.java">QueryHintsTest</a>):
     * {@snippet class="org.lambdaql.query.QueryHintsTest" region="read-only"}
     *
     * @return this query
     */
    public SelectQuery<T> readOnly() {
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
    public SelectQuery<T> fetchSize(int rows) {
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
    public SelectQuery<T> hint(String name, Object value) {
        hints.hint(name, value);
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
    public SelectQuery<T> lazyOthers() {
        hints.lazyOthers(entityClass);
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
     * @param path the path lambda, for example {@code o -> o.getCustomer()}
     * @return this query
     * @throws org.lambdaql.exception.TranslationException if the path does not end at an association ({@code LQL-3072}),
     *                                           is not a getter chain ({@code LQL-3073}), or goes past a collection
     *                                           ({@code LQL-3074}); when the query runs, if a {@code fetch} path
     *                                           is a lazy path or goes through one ({@code LQL-3083}), or a
     *                                           {@code select} holds an entity ({@code LQL-3085})
     * @throws IllegalStateException if {@code lazyOthers()} is given too ({@code LQL-4067}); when the query runs, if an
     *                               entity graph hint is given too ({@code LQL-4068})
     */
    public SelectQuery<T> lazy(Select<T, ?> path) {
        LambdaRef ref = QueryContext.read(path);
        hints.lazy(context, List.of(entityClass), context.analyzeFetch(ref, List.of(entityClass)));
        return this;
    }
}
