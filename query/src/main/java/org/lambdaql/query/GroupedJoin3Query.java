package org.lambdaql.query;

/**
 * A query with 3 joined entities and group keys (ROADMAP D95):
 * {@code groupBy((o, c, i) -> c.getName()).having(...).select(...)}. Every select value without an aggregate must be a
 * group key (rule J3).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
 * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
 *
 * @param <T> the main entity type
 * @param <U> the joined entity type
 * @param <V> the joined entity type
 */
public class GroupedJoin3Query<T, U, V> {

    private final JoinGroups groups;

    GroupedJoin3Query(JoinGroups groups) {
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
    public GroupedJoin3Query<T, U, V> having(SelectJoin3Query.Where<T, U, V> condition) {
        groups.having(condition);
        return this;
    }

    /**
     * Selects the values of each group.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
     *
     * @param clause the select lambda, for example {@code (o, c, i) -> new Stat(c.getName(), Agg.count())}
     * @param <R>    the value type
     * @return the value query
     * @throws org.lambdaql.exception.LambdaAnalysisException if a value without an aggregate is not a group key (J3)
     */
    public <R> ValueQuery<R> select(SelectJoin3Query.Select<T, U, V, R> clause) {
        return groups.select(clause);
    }
}
