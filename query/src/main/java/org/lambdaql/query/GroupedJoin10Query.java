package org.lambdaql.query;

/**
 * A query with 10 joined entities and group keys (ROADMAP D95):
 * {@code groupBy((o, c, i, e3, e4, e5, e6, e7, e8, e9) -> c.getName()).having(...).select(...)}. Every select value without an aggregate must be a
 * group key (rule J3).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
 * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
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
public class GroupedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> {

    private final JoinGroups groups;

    GroupedJoin10Query(JoinGroups groups) {
        this.groups = groups;
    }

    /**
     * Adds a condition on groups (joined with AND). Aggregates ({@code Agg.sum(...)}) are allowed here.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
     *
     * @param condition the condition
     * @return this query
     */
    public GroupedJoin10Query<T, U, V, W, X, Y, Z, A, B, C> having(SelectJoin10Query.Where<T, U, V, W, X, Y, Z, A, B, C> condition) {
        groups.having(condition);
        return this;
    }

    /**
     * Selects the values of each group.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
     *
     * @param clause the select lambda, for example {@code (o, c, i, e3, e4, e5, e6, e7, e8, e9) -> new Stat(c.getName(), Agg.count())}
     * @param <R>    the value type
     * @return the value query
     * @throws org.lambdaql.exception.LambdaAnalysisException if a value without an aggregate is not a group key (J3)
     */
    public <R> ValueQuery<R> select(SelectJoin10Query.Select<T, U, V, W, X, Y, Z, A, B, C, R> clause) {
        return groups.select(clause);
    }
}
