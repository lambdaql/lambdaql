package org.lambdaql.query;

import jakarta.persistence.EntityManager;

/**
 * Ends and cleans up the transaction of a {@link TxQueryBuilder} (ROADMAP D88). This is an integration SPI for lambdaQL
 * modules (the core's local mode, the Spring module): ordinary users do not implement it. Open transactions with
 * {@code QueryBuilder.begin()} instead.
 * <p>
 * The handle keeps the state (in progress, ended, closed) and calls these methods in this order:
 * <ul>
 *   <li>{@link #checkThread()} first, on every entry: the query methods, {@code commit()}, {@code rollback()},
 *       {@code close()} and {@code entityManager()} of the handle, and before every execution of a query built on
 *       the handle. {@code close()} on a closed handle calls nothing.</li>
 *   <li>{@link #checkCurrent()} after the state check, on every entry except {@code close()}: {@code close()} must
 *       still be able to end the transaction and clean up.</li>
 *   <li>At most one of {@link #commit()} and {@link #rollback()}: from {@code commit()}, {@code rollback()}, or from
 *       {@code close()} while the transaction is in progress (rollback).</li>
 *   <li>{@link #release()} once, from the first {@code close()}, after the commit or rollback.</li>
 * </ul>
 * The handle checks the state itself, so an implementation does not need to.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
 * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
 */
public interface TxControl {

    /**
     * Commits the transaction. If it fails, throw the exception: the handle has ended anyway, and
     * {@link #release()} still follows when the handle is closed.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
     * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
     */
    void commit();

    /**
     * Rolls back the transaction.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
     * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
     */
    void rollback();

    /**
     * Frees the resources after the commit or rollback: for example puts the isolation level of the connection back
     * and closes the session. Called once, also when the commit or rollback failed.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
     * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
     */
    void release();

    /**
     * Checks that the handle may be used on the current thread. Called before every entry method of the handle.
     * The local mode does nothing here; the Spring mode throws {@code IllegalStateException} ({@code LQL-4060}) on a
     * thread other than the one that opened the handle.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
     * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
     *
     * @throws IllegalStateException if the handle must not be used on this thread
     */
    void checkThread();

    /**
     * Tells if the control has already ended the transaction by itself, without a call from the handle: for example
     * the Spring mode rolls back and cleans up the handles opened later when an earlier handle is closed first
     * ({@code LQL-4061}). The handle then treats itself as ended: its methods and the queries built on it fail with
     * {@code LQL-4057}, and {@code close()} does not roll back again. {@code close()} still calls {@link #release()}
     * once, so {@code release()} must do nothing when the control has already cleaned up.
     * <p>
     * The default returns {@code false}: only the handle ends the transaction.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/RecordingTxControl.java">RecordingTxControl</a>):
     * {@snippet class="org.lambdaql.query.RecordingTxControl" region="control"}
     *
     * @return {@code true} once the control has rolled back or cleaned up the transaction by itself
     */
    default boolean ended() {
        return false;
    }

    /**
     * Checks that the handle's transaction is the current transaction of the thread: no other transaction was started
     * inside it and is still running. Called on every entry after {@link #checkThread()} and the state check, but not
     * from {@code close()}.
     * <p>
     * The default does nothing: it fits a control whose entity manager belongs to the handle alone, such as the local
     * mode's new session. The Spring mode runs its queries with a Spring shared entity manager, which always uses the
     * transaction bound to the thread at the moment; if another transaction was started inside the handle, the
     * handle's queries would run in that one. So the Spring mode throws {@code IllegalStateException}
     * ({@code LQL-4063}) then.
     * <p>
     * Example: in the Spring mode, with handle {@code h1} open, {@code qb.begin()} opens {@code h2}; until {@code h2}
     * is closed, {@code h1.from(...)} and {@code h1.commit()} fail with {@code LQL-4063}.
     *
     * @throws IllegalStateException if the handle's transaction is not the current one of the thread
     */
    default void checkCurrent() {
    }

    /**
     * Returns the entity manager that the handle's {@code entityManager()} gives to the user. Called after
     * {@link #checkThread()}, the state check and {@link #checkCurrent()}.
     * <p>
     * The default returns the given entity manager: it fits an entity manager that is not a proxy, such as the local
     * mode's session, which the local mode keeps. The Spring mode runs its queries with a Spring shared entity manager
     * (a proxy) and returns the entity manager of the handle's transaction behind it instead.
     * <p>
     * Example: in the local mode {@code tx.entityManager()} is the handle's Hibernate session; in the Spring mode it
     * is the entity manager that Spring Data repositories use inside the handle.
     *
     * @param queries the entity manager the handle runs its queries with (the one given to
     *                {@code QueryBuilder.newTransaction})
     * @return the entity manager for the user's JPA calls
     */
    default EntityManager entityManager(EntityManager queries) {
        return queries;
    }
}
