package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * The entry point of lambdaQL: {@code qb.from(...)}, {@code qb.update(...)}, {@code qb.insert(...)}, {@code qb.delete(...)}.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/SelectQueryTest.java">SelectQueryTest</a>):
 * {@snippet class="org.lambdaql.query.SelectQueryTest" region="to-list"}
 */
public class QueryBuilder implements Queries {
    private final QueryContext context;

    /**
     * Creates a builder that opens a new {@link EntityManager} for each query and closes it after.
     *
     * @param emf the entity manager factory
     */
    public QueryBuilder(EntityManagerFactory emf) {
        this.context = new QueryContext(emf, null);
    }

    /**
     * Creates a builder that runs every query with the given {@link EntityManager}.
     * With Spring, pass the shared transaction-bound entity manager.
     *
     * @param entityManager the entity manager to use
     */
    public QueryBuilder(EntityManager entityManager) {
        this.context = new QueryContext(entityManager.getEntityManagerFactory(), entityManager);
    }

    /**
     * Creates a builder on a given context: the query methods of a transaction handle.
     *
     * @param context the context; it runs every query with the handle's entity manager
     */
    QueryBuilder(QueryContext context) {
        this.context = context;
    }

    /**
     * Opens a transaction handle with the default options (ROADMAP D88): the default isolation level of the database,
     * not read-only. Same as {@code begin(TxOptions.of())}.
     * <p>
     * The handle always runs its own new transaction, apart from any transaction of the caller. Without Spring (a
     * builder made with {@code new QueryBuilder(emf)} or {@code new QueryBuilder(em)}) it opens a new session with a
     * local transaction. This handle is not tied to a thread, so it can move between threads one after another
     * (virtual threads, coroutines). With the {@code QueryBuilder} bean of lambdaQL's Spring Boot auto-configuration,
     * it starts a Spring REQUIRES_NEW transaction instead.
     * <p>
     * Always close the handle: use try-with-resources (Kotlin: {@code use}). Closing it without {@code commit()} rolls
     * back.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-begin"}
     *
     * @return the handle, in progress
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public TxQueryBuilder begin() {
        return begin(TxOptions.of());
    }

    /**
     * Opens a transaction handle with the given options (ROADMAP D88): the isolation level and read-only.
     * <p>
     * Without Spring (local mode) the steps are: open a new Hibernate session that keeps one connection until it is
     * closed, set the isolation level on that connection (the old level is kept), make the session read-only if asked,
     * then begin the transaction. When the handle is closed, the old isolation level is put back on the same
     * connection before the session is closed, so no changed connection goes back to the pool.
     * <p>
     * In a read-only transaction, the loaded entities are read-only, nothing is flushed, and UPDATE, INSERT, DELETE
     * and upsert fail with {@code LQL-4058} before any SQL is sent. If the database does not support the isolation
     * level, its own error is passed on as is.
     * <p>
     * The Spring module overrides this method; {@link #begin()} calls it. An override must return a handle made by
     * {@link #newTransaction(EntityManager, TxControl, TxOptions)}: only for such a handle can
     * {@link #transaction(TxOptions, TxWork)} and {@link #runTransaction(TxOptions, TxAction)} see that the work
     * already called {@code commit()} or {@code rollback()}. For any other handle they always call {@code commit()}
     * after the work.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/LocalTransactionTest.java">LocalTransactionTest</a>):
     * {@snippet class="org.lambdaql.query.LocalTransactionTest" region="tx-read-only"}
     *
     * @param options the isolation level and read-only; {@link TxOptions#of()} for the defaults
     * @return the handle, in progress
     * @throws NullPointerException  if {@code options} is null
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public TxQueryBuilder begin(TxOptions options) {
        java.util.Objects.requireNonNull(options, "options");
        LocalTxControl control = LocalTxControl.begin(context.factory(), options);
        try {
            return newTransaction(control.session(), control, options);
        } catch (RuntimeException | Error e) {
            try {
                control.release();          // rolls back the started transaction and closes the session
            } catch (RuntimeException | Error cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }

    /**
     * Runs work in a new transaction and returns its result (ROADMAP D88), with the default options. Same as
     * {@code transaction(TxOptions.of(), work)}.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
     * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-callback"}
     *
     * @param work the work; it gets the transaction handle
     * @param <R>  the result type
     * @param <E>  the checked exception the work can throw; Java finds it from the lambda, and it is
     *             {@code RuntimeException} when the work throws none (Kotlin cannot find it: use
     *             {@code begin().use { tx -> ... }} there)
     * @return the result of the work
     * @throws E                     the exception of the work, after the rollback
     * @throws NullPointerException  if {@code work} is null
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public <R, E extends Exception> R transaction(TxWork<R, E> work) throws E {
        return transaction(TxOptions.of(), work);
    }

    /**
     * Runs work in a new transaction and returns its result (ROADMAP D88). It opens a handle with
     * {@link #begin(TxOptions)}, runs the work, and then:
     * <ul>
     *   <li>If the work returns and the handle is still in progress, it commits. If the work already called
     *       {@code tx.commit()} or {@code tx.rollback()}, it does not commit again, and a rollback is not an error.</li>
     *   <li>If the work throws, it rolls back and throws the same exception. A failure of the rollback is added to it
     *       as a suppressed exception.</li>
     *   <li>It always closes the handle.</li>
     * </ul>
     * Because it uses {@code begin(TxOptions)}, it also runs as a Spring REQUIRES_NEW transaction with the
     * {@code QueryBuilder} bean of the Spring module.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
     * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-rollback-inside"}
     *
     * @param options the isolation level and read-only; {@link TxOptions#of()} for the defaults
     * @param work    the work; it gets the transaction handle
     * @param <R>     the result type
     * @param <E>     the checked exception the work can throw ({@code RuntimeException} when there is none)
     * @return the result of the work
     * @throws E                     the exception of the work, after the rollback
     * @throws NullPointerException  if {@code options} or {@code work} is null
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public <R, E extends Exception> R transaction(TxOptions options, TxWork<R, E> work) throws E {
        java.util.Objects.requireNonNull(work, "work");
        // try-with-resources does the rest: a failure rolls back in close() and a close failure becomes suppressed
        try (TxQueryBuilder tx = begin(options)) {
            R result = work.run(tx);
            // a handle that is not ours (a subclass of begin) is committed as is
            if (!(tx instanceof TxQueryBuilderImpl impl) || impl.inProgress()) tx.commit();
            return result;
        }
    }

    /**
     * Runs work in a new transaction and returns nothing (ROADMAP D88), with the default options. Same as
     * {@code runTransaction(TxOptions.of(), action)}. It has its own name because a one-parameter lambda would fit
     * both {@link TxWork} and {@link TxAction}.
     * <p>
     * The rules are the same as {@link #transaction(TxWork)}: commit when the work returns and the handle is still in
     * progress, roll back and rethrow the same exception when it throws, always close.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
     * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-run"}
     *
     * @param action the work; it gets the transaction handle
     * @param <E>    the checked exception the work can throw ({@code RuntimeException} when there is none)
     * @throws E                     the exception of the work, after the rollback
     * @throws NullPointerException  if {@code action} is null
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public <E extends Exception> void runTransaction(TxAction<E> action) throws E {
        runTransaction(TxOptions.of(), action);
    }

    /**
     * Runs work in a new transaction and returns nothing (ROADMAP D88). The rules are the same as
     * {@link #transaction(TxOptions, TxWork)}: commit when the work returns and the handle is still in progress, roll
     * back and rethrow the same exception when it throws (a rollback failure is added as suppressed), always close.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/TransactionCallbackTest.java">TransactionCallbackTest</a>):
     * {@snippet class="org.lambdaql.query.TransactionCallbackTest" region="tx-checked"}
     *
     * @param options the isolation level and read-only; {@link TxOptions#of()} for the defaults
     * @param action  the work; it gets the transaction handle
     * @param <E>     the checked exception the work can throw ({@code RuntimeException} when there is none)
     * @throws E                     the exception of the work, after the rollback
     * @throws NullPointerException  if {@code options} or {@code action} is null
     * @throws IllegalStateException {@code LQL-4059} if the persistence unit uses JTA transactions (local mode only)
     */
    public <E extends Exception> void runTransaction(TxOptions options, TxAction<E> action) throws E {
        java.util.Objects.requireNonNull(action, "action");
        transaction(options, tx -> {
            action.run(tx);
            return null;
        });
    }

    /**
     * Makes a transaction handle on an entity manager whose transaction is already started (ROADMAP D88).
     * The queries of the handle run with {@code em}; in a read-only transaction, UPDATE, INSERT, DELETE and upsert
     * fail with {@code LQL-4058} before any SQL is sent. The handle keeps its state and leaves the commit, the
     * rollback, the clean-up and the thread check to {@code control}. It uses this builder's persistence unit (with its
     * sort and SARGable policies) and its analysis cache, so a lambda already analyzed here is not analyzed again.
     * <p>
     * This is for integration modules (the Spring module) that open their own kind of transaction in a subclass.
     * Ordinary users open handles with {@code begin()} instead.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/ControlledQueryBuilder.java">ControlledQueryBuilder</a>):
     * {@snippet class="org.lambdaql.query.ControlledQueryBuilder" region="new-transaction"}
     *
     * @param em      the entity manager of the transaction (for Spring, the shared transaction-bound entity manager)
     * @param control ends and cleans up the transaction
     * @param options the options; only {@link TxOptions#isReadOnly()} is used here, the isolation level is applied by
     *                the caller when it starts the transaction
     * @return the handle, in progress
     * @throws NullPointerException if an argument is null
     */
    protected final TxQueryBuilder newTransaction(EntityManager em, TxControl control, TxOptions options) {
        java.util.Objects.requireNonNull(em, "em");
        java.util.Objects.requireNonNull(control, "control");
        java.util.Objects.requireNonNull(options, "options");
        return new TxQueryBuilderImpl(context, em, control, options.isReadOnly());
    }

    /**
     * Loads the parts that make the first query of a new JVM slow (ROADMAP D86): Hibernate's HQL parser (about 110 ms,
     * measured) and lambdaQL's lambda analysis (about 26 ms, measured). It analyzes a lambda on the first entity of the
     * persistence unit and lets Hibernate parse the HQL, without running it, so nothing is sent to the database. Call it
     * when the application starts; the Spring Boot module does it by itself (property {@code lambdaql.warm-up.enabled}).
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/query/src/test/java/org/lambdaql/query/QueryHintsTest.java">QueryHintsTest</a>):
     * {@snippet class="org.lambdaql.query.QueryHintsTest" region="warm-up"}
     */
    public void warmUp() {
        context.warmUp();
    }

    /** {@inheritDoc} */
    @Override
    public <T> SelectQuery<T> from(Class<T> entityClass) {
        return new SelectQuery<>(entityClass, context);
    }

    /** {@inheritDoc} */
    @Override
    public <T> UpdateQuery<T> update(Class<T> entityClass) {
        return new UpdateQuery<>(entityClass, context);
    }

    /** {@inheritDoc} */
    @Override
    public <T> DeleteQuery<T> delete(Class<T> entityClass) {
        return new DeleteQuery<>(entityClass, context);
    }

    /** {@inheritDoc} */
    @Override
    public <T> InsertQuery<T> insert(Class<T> entityClass) {
        return new InsertQuery<>(entityClass, context);
    }

    /** {@inheritDoc} */
    @Override
    public <T> UpsertQuery<T> upsert(Class<T> entityClass) {
        return new UpsertQuery<>(entityClass, context);
    }

    /** {@inheritDoc} */
    @Override
    @SuppressWarnings("unchecked")
    public <P, R> ProcedureCall<R> call(Class<P> procs, Call<P, R> call) {
        return new ProcedureCall<>(() -> (R) context.procedure(procs, call, true));
    }

    /** {@inheritDoc} */
    @Override
    public <P> ProcedureCall<Void> exec(Class<P> procs, Exec<P> call) {
        return new ProcedureCall<>(() -> {
            context.procedure(procs, call, false);
            return null;
        });
    }

    /** {@inheritDoc} */
    @Override
    @SuppressWarnings("unchecked")
    public <R> ProcedureCall<R> call(FunctionCall<R> call) {
        return new ProcedureCall<>(() -> (R) context.function(call));
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(ValueQuery<R> rows) {
        return new DerivedQuery<>(new DerivedSource(rows, null), context);
    }

    /** {@inheritDoc} */
    @Override
    public <R> Cte<R> with(ValueQuery<R> rows) {
        return new Cte<>(rows, "t");
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(UnionQuery<R> rows) {
        return new DerivedQuery<>(new DerivedSource(rows, null), context);
    }

    /** {@inheritDoc} */
    @Override
    public <R> Cte<R> with(UnionQuery<R> rows) {
        return new Cte<>(rows, "t");
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(Cte<R> cte) {
        return new DerivedQuery<>(cte.source, context);
    }
}
