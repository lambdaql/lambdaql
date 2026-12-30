package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import org.lambdaql.i18n.LqlMessage;

/**
 * The one implementation of {@link TxQueryBuilder} (ROADMAP D88 5.2). It keeps the state of the handle and runs the
 * queries with a {@link QueryContext} bound to the handle's {@link EntityManager}. Ending and cleaning up the
 * transaction is left to a {@link TxControl}, so the local mode and the Spring mode follow the same rules.
 * <p>
 * The same check runs at the entry methods and, through the context, at the start of every execution: a query object
 * built while the handle was open fails with {@code LQL-4057} after the handle has ended, before any SQL is sent.
 * Otherwise it would run without a transaction (local mode), or in the outer transaction that Spring resumes after
 * the handle's REQUIRES_NEW transaction (Spring mode).
 * <p>
 * The state is {@code volatile}: a handle may move between threads one after another (virtual threads, coroutines).
 * Using it from two threads at the same time is not supported.
 */
final class TxQueryBuilderImpl implements TxQueryBuilder {

    /** The states of D88 5.2. */
    private enum State {
        /** Queries run in the transaction. */
        ACTIVE,
        /** Committed or rolled back; only {@code close()} is allowed. */
        ENDED,
        /** Cleaned up; {@code close()} does nothing. */
        CLOSED
    }

    private final QueryBuilder queries;
    private final EntityManager entityManager;
    private final TxControl control;
    private volatile State state = State.ACTIVE;

    /**
     * Creates a handle in progress.
     *
     * @param parent        the context of the builder that opened the handle; the handle uses its persistence unit
     *                      and its analysis cache
     * @param entityManager the entity manager of the transaction; every query of the handle runs with it
     * @param control       ends and cleans up the transaction
     * @param readOnly      {@code true} for a read-only transaction: DML fails with {@code LQL-4058}
     */
    TxQueryBuilderImpl(QueryContext parent, EntityManager entityManager, TxControl control, boolean readOnly) {
        this.entityManager = entityManager;
        this.control = control;
        this.queries = new QueryBuilder(new QueryContext(parent, entityManager, readOnly, this::enter));
    }

    /** Tells if the handle can still run work: not ended by the handle, and not by the control by itself. */
    boolean inProgress() {
        return state == State.ACTIVE && !control.ended();
    }

    /**
     * Checks the thread, that the handle is in progress ({@code LQL-4057} if not), and that its transaction is the
     * current one of the thread ({@link TxControl#checkCurrent()}). Runs at every entry method except
     * {@code close()}, and before every execution of a query built on the handle.
     */
    private void enter() {
        control.checkThread();
        if (!inProgress()) throw new IllegalStateException(LqlMessage.TX_ENDED.format());
        control.checkCurrent();
    }

    /** {@inheritDoc} */
    @Override
    public void commit() {
        enter();
        state = State.ENDED;            // also when the commit fails (D88 5.2)
        control.commit();
    }

    /** {@inheritDoc} */
    @Override
    public void rollback() {
        enter();
        state = State.ENDED;
        control.rollback();
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        if (state == State.CLOSED) return;
        control.checkThread();
        boolean active = inProgress();              // not when the control has already rolled back by itself
        state = State.CLOSED;
        Throwable failure = null;
        if (active) {
            try {
                control.rollback();
            } catch (Throwable e) {
                failure = e;
            }
        }
        try {
            control.release();
        } catch (Throwable e) {
            if (failure == null) failure = e;
            else failure.addSuppressed(e);
        }
        if (failure instanceof RuntimeException r) throw r;
        if (failure instanceof Error e) throw e;
        if (failure != null) throw new IllegalStateException(LqlMessage.INTERNAL_ERROR.format(failure), failure);
    }

    /** {@inheritDoc} The control may give the entity manager behind the handle's one (see {@link TxControl#entityManager}). */
    @Override
    public EntityManager entityManager() {
        enter();
        return control.entityManager(entityManager);
    }

    /** {@inheritDoc} */
    @Override
    public <T> SelectQuery<T> from(Class<T> entityClass) {
        enter();
        return queries.from(entityClass);
    }

    /** {@inheritDoc} */
    @Override
    public <T> UpdateQuery<T> update(Class<T> entityClass) {
        enter();
        return queries.update(entityClass);
    }

    /** {@inheritDoc} */
    @Override
    public <T> DeleteQuery<T> delete(Class<T> entityClass) {
        enter();
        return queries.delete(entityClass);
    }

    /** {@inheritDoc} */
    @Override
    public <T> InsertQuery<T> insert(Class<T> entityClass) {
        enter();
        return queries.insert(entityClass);
    }

    /** {@inheritDoc} */
    @Override
    public <T> UpsertQuery<T> upsert(Class<T> entityClass) {
        enter();
        return queries.upsert(entityClass);
    }

    /** {@inheritDoc} */
    @Override
    public <P, R> ProcedureCall<R> call(Class<P> procs, Call<P, R> call) {
        enter();
        return queries.call(procs, call);
    }

    /** {@inheritDoc} */
    @Override
    public <P> ProcedureCall<Void> exec(Class<P> procs, Exec<P> call) {
        enter();
        return queries.exec(procs, call);
    }

    /** {@inheritDoc} */
    @Override
    public <R> ProcedureCall<R> call(FunctionCall<R> call) {
        enter();
        return queries.call(call);
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(ValueQuery<R> rows) {
        enter();
        return queries.from(rows);
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(UnionQuery<R> rows) {
        enter();
        return queries.from(rows);
    }

    /** {@inheritDoc} */
    @Override
    public <R> Cte<R> with(UnionQuery<R> rows) {
        enter();
        return queries.with(rows);
    }

    /** {@inheritDoc} */
    @Override
    public <R> Cte<R> with(ValueQuery<R> rows) {
        enter();
        return queries.with(rows);
    }

    /** {@inheritDoc} */
    @Override
    public <R> DerivedQuery<R> from(Cte<R> cte) {
        enter();
        return queries.from(cte);
    }
}
