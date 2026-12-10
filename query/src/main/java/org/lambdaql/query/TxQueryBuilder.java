package org.lambdaql.query;

import jakarta.persistence.EntityManager;

/**
 * A transaction handle (ROADMAP D88): the query methods of {@link Queries}, run in one transaction that lambdaQL
 * opened. lambdaQL also manages the life of the handle's {@link EntityManager}.
 * <p>
 * A handle has three states:
 * <ul>
 *   <li>In progress: queries run in the transaction. {@link #commit()} or {@link #rollback()} ends it.</li>
 *   <li>Ended (committed or rolled back): query methods, {@code commit()}, {@code rollback()} and
 *       {@link #entityManager()} fail with {@code LQL-4057}. Query objects built on the handle before it ended
 *       also fail with {@code LQL-4057} when they run, before any SQL is sent. {@link #close()} cleans up.</li>
 *   <li>Closed: the same methods fail with {@code LQL-4057}; {@code close()} does nothing.</li>
 * </ul>
 * {@code close()} on a handle in progress rolls back first, so always open a handle with try-with-resources
 * (Kotlin: {@code use}). When a commit fails, the exception is thrown and the handle has ended.
 * <p>
 * There is no {@code begin()} here: a handle cannot start a second transaction on its own session. Open another
 * handle from the {@link QueryBuilder} for an independent transaction.
 * <p>
 * Use one handle from one thread or coroutine at a time (one after another). Using it at the same time from two
 * threads is not checked and not supported. A handle of the Spring mode can be used only on the thread that opened it
 * ({@code LQL-4060}).
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
 * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
 */
public interface TxQueryBuilder extends Queries, AutoCloseable {

    /**
     * Commits the transaction. The handle has ended after this, also when the commit fails.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
     *
     * @throws IllegalStateException {@code LQL-4057} if the handle has already ended or is closed
     */
    void commit();

    /**
     * Rolls back the transaction. The handle has ended after this.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-rollback"}
     *
     * @throws IllegalStateException {@code LQL-4057} if the handle has already ended or is closed
     */
    void rollback();

    /**
     * Closes the handle: rolls back if it is still in progress, then frees its resources (the session, the
     * connection). Closing a closed handle does nothing. If the rollback fails, the resources are still freed and
     * the rollback exception is thrown.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
     */
    @Override
    void close();

    /**
     * Returns the {@link EntityManager} of the transaction, for JPA calls that lambdaQL does not have (for example
     * {@code persist}). It is valid only while the handle is in progress: do not keep it after {@link #commit()},
     * {@link #rollback()} or {@link #close()}. Do not close it yourself: close the handle. If it is closed directly,
     * its connection goes back to the pool without lambdaQL putting the isolation level back.
     * <p>
     * In the Spring mode this is the entity manager of the handle's Spring transaction at the time of the call (the
     * one Spring Data repositories use in the handle), not the shared proxy. With open-in-view and no transaction
     * before the handle, Spring runs the handle's transaction on the open-in-view entity manager, so this is that one.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
     *
     * @return the entity manager of the transaction
     * @throws IllegalStateException {@code LQL-4057} if the handle has ended or is closed
     */
    EntityManager entityManager();
}
