package org.lambdaql.query;

/**
 * The query-building methods shared by {@link QueryBuilder} and the transaction handle (ROADMAP D88).
 * A helper that takes {@code Queries} works with both: {@code long count(Queries q) { return q.from(Order.class).count(); }}.
 *
 * <p>The transaction methods ({@code begin}, {@code transaction}) are not here: they belong to {@link QueryBuilder} only,
 * so a handle cannot start a second transaction on its own session. {@code warmUp()} is also only on {@link QueryBuilder}.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueriesTest.java">QueriesTest</a>):
 * {@snippet class="org.lambdaql.query.QueriesTest" region="helper"}
 */
public interface Queries {
    /**
     * Starts a select query on an entity.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
     * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-list"}
     *
     * @param entityClass the entity class
     * @param <T>         the entity type
     * @return a new select query
     */
    <T> SelectQuery<T> from(Class<T> entityClass);

    /**
     * Starts an UPDATE (ROADMAP D28, M10).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="update"}
     *
     * @param entityClass the entity class
     * @param <T>         the entity type
     * @return the start of the UPDATE: call {@code set}
     */
    <T> UpdateQuery<T> update(Class<T> entityClass);

    /**
     * Starts a DELETE.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="delete"}
     *
     * @param entityClass the entity class
     * @param <T>         the entity type
     * @return the start of the DELETE: call {@code where} or {@code all}
     */
    <T> DeleteQuery<T> delete(Class<T> entityClass);

    /**
     * Starts an INSERT.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="insert"}
     *
     * @param entityClass the entity class
     * @param <T>         the entity type
     * @return the start of the INSERT: call {@code values} or {@code from}
     */
    <T> InsertQuery<T> insert(Class<T> entityClass);

    /**
     * Starts an upsert keyed by the {@code @Id} (ROADMAP D40).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DmlQueryTest.java">DmlQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DmlQueryTest" region="upsert"}
     *
     * @param entityClass the entity class
     * @param <T>         the entity type
     * @return the start of the upsert: call {@code values}
     */
    <T> UpsertQuery<T> upsert(Class<T> entityClass);

    /**
     * Calls a stored procedure that gives a result: {@code qb.call(OrderProcs.class, p -> p.calc(id, rate)).execute()}
     * (ROADMAP M11, D30). The stub method needs {@link org.lambdaql.SqlProcedure}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProcedureTest.java">ProcedureTest</a>):
     * {@snippet class="org.lambdaql.query.ProcedureTest" region="call"}
     *
     * @param procs the stub interface
     * @param call  one stub call; the arguments are captured values or constants
     * @param <P>   the stub type
     * @param <R>   the result type
     * @return the call, run it with {@code execute()}
     */
    <P, R> ProcedureCall<R> call(Class<P> procs, Call<P, R> call);

    /**
     * Calls a stored procedure without a result: {@code qb.exec(OrderProcs.class, p -> p.purge(30)).execute()}.
     * A procedure with OUT parameters is rejected, because their values would be lost (PR12).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProcedureTest.java">ProcedureTest</a>):
     * {@snippet class="org.lambdaql.query.ProcedureTest" region="exec"}
     *
     * @param procs the stub interface
     * @param call  one stub call
     * @param <P>   the stub type
     * @return the call, run it with {@code execute()}
     */
    <P> ProcedureCall<Void> exec(Class<P> procs, Exec<P> call);

    /**
     * Calls a database function on its own: {@code qb.call(() -> OrderFns.discount(price)).execute()} (PR6).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ProcedureTest.java">ProcedureTest</a>):
     * {@snippet class="org.lambdaql.query.ProcedureTest" region="function"}
     *
     * @param call one {@code @SqlFunction} call; the arguments are captured values or constants
     * @param <R>  the result type
     * @return the call, run it with {@code execute()}
     */
    <R> ProcedureCall<R> call(FunctionCall<R> call);

    /**
     * Reads from a derived table: the rows of another query (ROADMAP M8-2), for example
     * {@code qb.from(qb.from(Order.class).groupBy(...).select(o -> new Stat(...))).where(r -> r.total() > 100)}.
     * The row type must be a Java record or a Kotlin data class (J5); its components name the columns.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DerivedQueryTest.java">DerivedQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DerivedQueryTest" region="derived"}
     *
     * @param rows the inner query (a {@code select} that builds a record or data class)
     * @param <R>  the row type
     * @return the query over the rows
     * @throws org.lambdaql.exception.LambdaQLException if the row type is not a record or data class (LQL-3064)
     */
    <R> DerivedQuery<R> from(ValueQuery<R> rows);

    /**
     * Makes a CTE handle from a query (ROADMAP M8-2, J6); read it with {@link #from(Cte)}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/DerivedQueryTest.java">DerivedQueryTest</a>):
     * {@snippet class="org.lambdaql.query.DerivedQueryTest" region="cte"}
     *
     * @param rows the inner query (a {@code select} that builds a record or data class)
     * @param <R>  the row type
     * @return the CTE handle
     */
    <R> Cte<R> with(ValueQuery<R> rows);

    /**
     * Queries the rows of a union as a table (ROADMAP D97): sort, filter or page the rows of all its queries.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-order"}
     *
     * @param rows the union; its queries build a record or data class
     * @param <R>  the row type
     * @return the query over the rows
     * @throws org.lambdaql.exception.LambdaQLException if the row type is not a record or data class (LQL-3064)
     */
    <R> DerivedQuery<R> from(UnionQuery<R> rows);

    /**
     * Makes a CTE handle from a union (ROADMAP D97); read it with {@link #from(Cte)} or join it.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/UnionQueryTest.java">UnionQueryTest</a>):
     * {@snippet class="org.lambdaql.query.UnionQueryTest" region="union-cte"}
     *
     * @param rows the union; its queries build a record or data class
     * @param <R>  the row type
     * @return the CTE handle
     * @throws org.lambdaql.exception.LambdaQLException if the row type is not a record or data class (LQL-3064)
     */
    <R> Cte<R> with(UnionQuery<R> rows);

    /**
     * Reads from a CTE: {@code with t as (...) select ... from t e0}.
     *
     * @param cte the CTE handle
     * @param <R> the row type
     * @return the query over the rows
     */
    <R> DerivedQuery<R> from(Cte<R> cte);
}
