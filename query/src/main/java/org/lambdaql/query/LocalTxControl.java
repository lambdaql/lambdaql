package org.lambdaql.query;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.EntityTransaction;
import org.hibernate.FlushMode;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder;
import org.lambdaql.i18n.LqlMessage;

/**
 * The transaction of a local-mode handle (ROADMAP D88 8.1): a new Hibernate session with its own resource-local
 * transaction, opened by {@code QueryBuilder.begin()} when no Spring transaction manager is used.
 * <p>
 * The session keeps one connection from the first use until it is closed
 * ({@link PhysicalConnectionHandlingMode#DELAYED_ACQUISITION_AND_HOLD}). Hibernate's default for a local transaction
 * gives the connection back at the commit, so the isolation level would be put back on another connection, or on none.
 * With one connection, {@link #release()} puts the level back on the connection that got it, before the connection goes
 * back to the pool. HikariCP does this by itself, other pools may not.
 * <p>
 * Closing the handle's entity manager directly ({@code tx.entityManager().close()}) is not supported: the session then
 * gives its connection back by itself, without lambdaQL's restore, so putting the level back is left to the pool.
 * Closing the handle after it does not fail: a transaction that is still active is rolled back (so the session lets
 * its connection go), and the restore is skipped.
 * <p>
 * The handle refers to the session, not to a thread, so it may move between threads one after another (virtual
 * threads, coroutines): {@link #checkThread()} does nothing.
 * <p>
 * Only Hibernate APIs with the same signature in Hibernate 6.6 and 7.4 are used: {@code SessionFactory.withOptions()},
 * {@code SessionBuilder}'s {@code connectionHandlingMode}, {@code Session.doWork}, and the
 * {@link TransactionCoordinatorBuilder} service.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
 * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
 */
final class LocalTxControl implements TxControl {

    private final Session session;
    private final EntityTransaction transaction;

    /** The isolation level of the connection before the handle changed it, or {@code null} if it was not changed. */
    private final Integer previousIsolation;

    private LocalTxControl(Session session, Integer previousIsolation) {
        this.session = session;
        this.transaction = session.getTransaction();
        this.previousIsolation = previousIsolation;
    }

    /**
     * Opens a new session on the persistence unit and starts its transaction (D88 8.1): check that the unit is not
     * JTA, open the session, set the isolation level (the old level is kept), set read-only, begin. The JTA check comes
     * before the session is opened, so a rejected unit leaves nothing to close.
     * If a step fails, the isolation level is put back and the session is closed before the exception is thrown.
     *
     * @param emf     the persistence unit (a Hibernate session factory, or a wrapper that unwraps to one, such as
     *                Spring's)
     * @param options the isolation level and read-only
     * @return the control of the started transaction
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions
     */
    @SuppressWarnings("deprecation")    // connectionHandlingMode: deprecated in 7, its replacement is not in 6.6
    static LocalTxControl begin(EntityManagerFactory emf, TxOptions options) {
        SessionFactoryImplementor factory = emf.unwrap(SessionFactoryImplementor.class);
        // Hibernate also gives a JTA unit a transaction object (and starts a JTA transaction with it), so ask the
        // transaction coordinator instead of waiting for an exception
        if (isJta(factory)) throw new IllegalStateException(LqlMessage.TX_JTA_LOCAL.format());
        // called on SessionFactory: SessionFactoryImplementor.withOptions() returns another type in Hibernate 7
        // (SessionBuilderImplementor), so code compiled against 7 would not link on 6.6
        SessionFactory sessions = factory;
        Session session = sessions.withOptions()
                .connectionHandlingMode(PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_HOLD)
                .openSession();
        Integer previous = null;
        try {
            Isolation level = options.isolationLevel();
            if (level != null) previous = applyIsolation(session, level.jdbcLevel());
            if (options.isReadOnly()) {
                session.setDefaultReadOnly(true);
                session.setHibernateFlushMode(FlushMode.MANUAL);
            }
            LocalTxControl control = new LocalTxControl(session, previous);
            control.transaction.begin();
            return control;
        } catch (RuntimeException | Error e) {
            try {
                // with the session's transaction: one that was already begun is rolled back before the level is put back
                restoreAndClose(session, session.getTransaction(), previous);
            } catch (RuntimeException | Error cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    /**
     * Tells if the persistence unit runs JTA transactions: its transaction coordinator is the JTA one. This is the
     * coordinator that {@code hibernate.transaction.coordinator_class} (or the JPA transaction type) chose.
     *
     * @param factory the session factory
     * @return {@code true} for a JTA persistence unit
     */
    static boolean isJta(SessionFactoryImplementor factory) {
        TransactionCoordinatorBuilder builder = factory.getServiceRegistry().getService(TransactionCoordinatorBuilder.class);
        return builder != null && builder.isJta();
    }

    /**
     * Sets the isolation level of the session's connection, before the transaction starts (D88 4: applied on every
     * database tested).
     *
     * @param session the new session; this takes its connection, which it keeps until it is closed
     * @param level   the JDBC level
     * @return the level before, or {@code null} if it was already {@code level} (nothing to put back)
     */
    private static Integer applyIsolation(Session session, int level) {
        Integer[] previous = {null};
        session.doWork(c -> {
            int current = c.getTransactionIsolation();
            if (current == level) return;
            c.setTransactionIsolation(level);
            previous[0] = current;
        });
        return previous[0];
    }

    /** {@inheritDoc} */
    @Override
    public void commit() {
        transaction.commit();
    }

    /**
     * Rolls back the transaction. If the session was closed directly ({@code tx.entityManager().close()}, not
     * supported), see {@link #endClosedSession(EntityTransaction)}.
     */
    @Override
    public void rollback() {
        if (!session.isOpen()) {
            endClosedSession(transaction);
            return;
        }
        transaction.rollback();
    }

    /**
     * Ends the transaction of a session that the user closed directly, without throwing. With a JPA bootstrap (Spring,
     * {@code Persistence}) Hibernate only marks such a session closed while its transaction is active, and closes it
     * when the transaction ends (measured): without this rollback the session would keep its connection. The isolation
     * level cannot be put back on a closed session; that is left to the pool.
     *
     * @param transaction the transaction of the closed session, or {@code null}
     */
    private static void endClosedSession(EntityTransaction transaction) {
        try {
            if (transaction != null && transaction.isActive()) transaction.rollback();
        } catch (RuntimeException ignored) {
            // the session is gone already; a second error here would only hide the user's mistake
        }
    }

    /**
     * Rolls back if the transaction is still active (it should not be after a commit or a rollback, even a failed
     * one), puts the isolation level back on the connection and closes the session. The session is closed also when a
     * step before fails; the first failure is thrown. If the session was closed directly (not supported), only a
     * transaction that is still active is rolled back, without throwing; the pool must put the level back.
     */
    @Override
    public void release() {
        restoreAndClose(session, transaction, previousIsolation);
    }

    /**
     * Ends what is left of a session: rolls back an active transaction, puts the isolation level back, closes.
     * For a session that is already closed, only {@link #endClosedSession(EntityTransaction)} runs.
     *
     * @param session     the session
     * @param transaction its transaction (rolled back first if it is active), or {@code null}
     * @param previous    the level to put back, or {@code null} for none
     */
    private static void restoreAndClose(Session session, EntityTransaction transaction, Integer previous) {
        if (!session.isOpen()) {            // closed directly by the user
            endClosedSession(transaction);
            return;
        }
        Throwable failure = null;
        try {
            if (transaction != null && transaction.isActive()) transaction.rollback();
        } catch (RuntimeException | Error e) {
            failure = e;
        }
        if (previous != null) {
            try {
                // after the commit or rollback: Hibernate has set auto-commit back, no transaction is open
                session.doWork(c -> c.setTransactionIsolation(previous));
            } catch (RuntimeException | Error e) {
                failure = add(failure, e);
            }
        }
        try {
            session.close();
        } catch (RuntimeException | Error e) {
            failure = add(failure, e);
        }
        if (failure instanceof RuntimeException r) throw r;
        if (failure instanceof Error e) throw e;
    }

    /**
     * Keeps the first failure and adds a later one to it as suppressed.
     *
     * @param failure the first failure, or {@code null}
     * @param next    a later failure
     * @return the failure to throw
     */
    private static Throwable add(Throwable failure, Throwable next) {
        if (failure == null) return next;
        failure.addSuppressed(next);
        return failure;
    }

    /** {@inheritDoc} Local handles may move between threads one after another, so this does nothing. */
    @Override
    public void checkThread() {
        // no thread check in the local mode (D88 8.3)
    }

    /**
     * Returns the session of the transaction.
     *
     * @return the session; the handle runs every query with it
     */
    Session session() {
        return session;
    }
}
