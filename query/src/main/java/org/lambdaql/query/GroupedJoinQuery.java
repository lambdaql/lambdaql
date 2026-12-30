package org.lambdaql.query;

/**
 * A query with 2 joined entities and group keys (ROADMAP D95):
 * {@code groupBy((o, c) -> c.getName()).having(...).select(...)}. Every select value without an aggregate must be a
 * group key (rule J3).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
 * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
 *
 * @param <T> the main entity type
 * @param <U> the joined entity type
 */
public class GroupedJoinQuery<T, U> {

    private final JoinGroups groups;

    GroupedJoinQuery(JoinGroups groups) {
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
    public GroupedJoinQuery<T, U> having(SelectJoinQuery.Where<T, U> condition) {
        groups.having(condition);
        return this;
    }

    /**
     * Selects the values of each group.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/JoinQueryTest.java">JoinQueryTest</a>):
     * {@snippet class="org.lambdaql.query.JoinQueryTest" region="join-group"}
     *
     * @param clause the select lambda, for example {@code (o, c) -> new Stat(c.getName(), Agg.count())}
     * @param <R>    the value type
     * @return the value query
     * @throws org.lambdaql.exception.LambdaAnalysisException if a value without an aggregate is not a group key (J3)
     */
    public <R> ValueQuery<R> select(SelectJoinQuery.Select<T, U, R> clause) {
        return groups.select(clause);
    }
}
