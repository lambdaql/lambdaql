package org.lambdaql.query;

/**
 * Work that runs in a transaction and returns a result (ROADMAP D88), for {@code QueryBuilder.transaction(...)}.
 * <p>
 * {@code E} is the checked exception the work can throw. Java finds it from the lambda body: with no checked
 * exception it is {@code RuntimeException}, so the caller needs no {@code try} or {@code throws}. Kotlin cannot find
 * {@code E}; use {@code qb.begin().use { tx -> ... }} there.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
 * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-callback"}
 *
 * @param <R> the result type
 * @param <E> the checked exception the work can throw ({@code RuntimeException} when there is none)
 */
@FunctionalInterface
public interface TxWork<R, E extends Exception> {
    /**
     * Runs the work.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
     * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-callback"}
     *
     * @param tx the transaction handle; do not close, commit or keep it unless you mean to
     * @return the result
     * @throws E the checked exception of the work
     */
    R run(TxQueryBuilder tx) throws E;
}
