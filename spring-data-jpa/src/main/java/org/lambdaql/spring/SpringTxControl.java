package org.lambdaql.spring;

import jakarta.persistence.EntityManager;
import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.query.Isolation;
import org.lambdaql.query.TxControl;
import org.lambdaql.query.TxOptions;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.EntityManagerProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The transaction of a Spring-mode handle (ROADMAP D88 8.2): a Spring REQUIRES_NEW transaction started with a
 * {@link PlatformTransactionManager}. Spring binds its resources (the entity manager, the connection) to the thread
 * that started it, and suspends the transaction that was running there until this one ends.
 * <p>
 * Because of that binding, the handle may be used only on the thread that opened it ({@link #checkThread()},
 * {@code LQL-4060}), and only while its transaction is the current one of the thread ({@link #checkCurrent()},
 * {@code LQL-4063}): the handle's queries run with the Spring shared entity manager, which always uses the
 * transaction bound to the thread at the moment. If another transaction was started inside the handle (another
 * handle, {@code @Transactional(REQUIRES_NEW)}, a {@code TransactionTemplate}), the handle fails until that one ends,
 * instead of running its work there.
 * <p>
 * The handles of a thread must also be closed in reverse order. Spring itself does not check the order: ending an
 * earlier transaction while a later one is still running would unbind the later one's resources and leave the thread
 * in a wrong state. So this class keeps the open handles of each thread on a stack. When a handle that is not the
 * last one opened is closed, the handles opened after it are rolled back first (from the last one), then the handle
 * itself is rolled back, and {@code LQL-4061} is thrown. The handles rolled back this way report {@link #ended()}, so
 * their own methods fail with {@code LQL-4057} and their {@code close()} does nothing. ({@code commit()} and
 * {@code rollback()} of such a handle already fail with {@code LQL-4063}, so only {@code close()} gets here.)
 * <p>
 * A transaction that a participant marked rollback-only (for example {@code @Transactional(REQUIRED)} code that
 * failed) is left to Spring: {@link #commit()} passes the status to {@link PlatformTransactionManager#commit}, which
 * rolls back and throws {@code UnexpectedRollbackException}, as with {@code TransactionTemplate}.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java">SpringTransactionTest</a>):
 * {@snippet class="org.lambdaql.spring.SpringTransactionTest" region="tx-spring"}
 */
final class SpringTxControl implements TxControl {

    /** The Spring-mode transactions of each thread that have not ended yet, the last one opened on top. */
    private static final ThreadLocal<Deque<SpringTxControl>> OPEN = new ThreadLocal<>();

    private final PlatformTransactionManager manager;
    private final TransactionStatus status;
    private final Thread owner;

    /** The Spring shared entity manager that the handle's queries use. */
    private final EntityManager shared;

    /** The entity manager of this transaction: the target of {@link #shared} right after the transaction started. */
    private final EntityManager target;

    /** Set when an earlier handle of the thread was ended first and this transaction was rolled back with it. */
    private volatile boolean ended;

    private SpringTxControl(PlatformTransactionManager manager, TransactionStatus status, Thread owner,
                            EntityManager shared, EntityManager target) {
        this.manager = manager;
        this.status = status;
        this.owner = owner;
        this.shared = shared;
        this.target = target;
    }

    /**
     * Starts a REQUIRES_NEW transaction on the current thread, records the entity manager that the shared entity
     * manager uses in it, and puts the transaction on the thread's stack.
     * <p>
     * That entity manager must be in the new transaction ({@link EntityManager#isJoinedToTransaction()}). It is not
     * when the transaction manager does not manage the shared entity manager's persistence unit: for example a
     * {@code DataSourceTransactionManager}, or the {@code JpaTransactionManager} of another unit. Spring then still
     * binds an entity manager to the thread (a new one, outside any transaction), so the handle's selects would run
     * outside the transaction, its DML would fail, and its commit would write nothing. In that case, and when no
     * entity manager can be found at all, the started transaction is rolled back (Spring releases what it bound to
     * the thread) and {@code LQL-4064} is thrown.
     *
     * @param manager the transaction manager
     * @param options the isolation level (passed to the transaction definition) and read-only
     * @param shared  the Spring shared entity manager of the handle's queries
     * @return the control of the started transaction
     * @throws IllegalStateException {@code LQL-4064} if the transaction manager does not manage the shared entity
     *                               manager's persistence unit
     */
    static SpringTxControl begin(PlatformTransactionManager manager, TxOptions options, EntityManager shared) {
        DefaultTransactionDefinition definition = new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Isolation level = options.isolationLevel();
        if (level != null) definition.setIsolationLevel(level.jdbcLevel());
        if (options.isReadOnly()) definition.setReadOnly(true);
        TransactionStatus status = manager.getTransaction(definition);
        EntityManager target;
        try {
            target = current(shared);
            // JpaTransactionManager has begun the entity manager's own transaction; with JtaTransactionManager the
            // new entity manager joined the JTA transaction when it was created. Any other entity manager is outside
            // the transaction that was started.
            if (target == null || !joined(target)) {
                throw new IllegalStateException(LqlMessage.TX_UNMANAGED_UNIT.format());
            }
        } catch (RuntimeException | Error e) {
            try {
                manager.rollback(status);
            } catch (RuntimeException | Error cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
        SpringTxControl control = new SpringTxControl(manager, status, Thread.currentThread(), shared, target);
        Deque<SpringTxControl> open = OPEN.get();
        if (open == null) {
            open = new ArrayDeque<>();
            OPEN.set(open);
        }
        open.push(control);
        return control;
    }

    /**
     * Commits with the transaction manager. If the transaction was marked rollback-only, Spring rolls back and throws.
     * The handle has already called {@link #checkCurrent()}, so no handle opened later is still open.
     */
    @Override
    public void commit() {
        takeFromStack();
        manager.commit(status);
    }

    /**
     * Rolls back with the transaction manager. From {@code close()}, handles opened later may still be open: they are
     * rolled back first, then this transaction, and {@code LQL-4061} is thrown.
     *
     * @throws IllegalStateException {@code LQL-4061} if handles opened later on this thread were still open
     */
    @Override
    public void rollback() {
        takeFromStack();
        manager.rollback(status);
    }

    /**
     * Spring has already cleaned up when the transaction ended, so normally there is nothing left. A transaction that
     * has not ended (this should not happen) is rolled back.
     */
    @Override
    public void release() {
        if (status.isCompleted()) return;
        takeFromStack();
        manager.rollback(status);
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException {@code LQL-4060} on a thread other than the one that opened the handle
     */
    @Override
    public void checkThread() {
        if (Thread.currentThread() != owner) throw new IllegalStateException(LqlMessage.TX_WRONG_THREAD.format());
    }

    /**
     * {@inheritDoc}
     * Only a rollback done by lambdaQL because an earlier handle was ended first counts; a rollback-only mark does not.
     */
    @Override
    public boolean ended() {
        return ended;
    }

    /**
     * {@inheritDoc}
     *
     * @throws IllegalStateException {@code LQL-4063} if the shared entity manager now uses another entity manager
     *                               than the one of this transaction, or none (a transaction started inside the
     *                               handle, or a {@code NOT_SUPPORTED} scope, is running)
     */
    @Override
    public void checkCurrent() {
        EntityManager now;
        try {
            now = current(shared);
        } catch (RuntimeException e) {
            now = null;
        }
        if (now != target) throw new IllegalStateException(LqlMessage.TX_NOT_CURRENT.format());
    }

    /**
     * Returns the entity manager of the handle's transaction (the one Spring Data repositories use inside the handle),
     * not the shared proxy. {@link #checkCurrent()} has already checked that it is the current one. With open-in-view
     * and no transaction before the handle, Spring runs the transaction on the open-in-view entity manager, so that
     * one is returned.
     *
     * @param queries the Spring shared entity manager of the handle
     * @return the entity manager of the handle's transaction
     */
    @Override
    public EntityManager entityManager(EntityManager queries) {
        return target;
    }

    /**
     * Returns the entity manager that a Spring shared entity manager uses now on this thread.
     *
     * @param shared the shared entity manager (or, if it is not a Spring proxy, any entity manager of the unit)
     * @return the entity manager bound to the thread, or {@code null} if none is
     */
    private static EntityManager current(EntityManager shared) {
        if (shared instanceof EntityManagerProxy proxy) {
            try {
                return proxy.getTargetEntityManager();
            } catch (IllegalStateException none) {
                return null;
            }
        }
        return EntityManagerFactoryUtils.getTransactionalEntityManager(shared.getEntityManagerFactory());
    }

    /**
     * Tells if an entity manager is in a transaction. A Spring proxy is asked through its native entity manager: the
     * proxy of an application-managed entity manager (for example the open-in-view one) answers only for a transaction
     * it joined by itself, not for the one {@code JpaTransactionManager} began on it.
     *
     * @param em the entity manager of the new transaction
     * @return {@code true} if its native entity manager is joined to a transaction
     */
    private static boolean joined(EntityManager em) {
        EntityManager target = em instanceof EntityManagerProxy proxy ? proxy.getTargetEntityManager() : em;
        return target.isJoinedToTransaction();
    }

    /**
     * Takes this transaction off the thread's stack before it ends. If handles opened later are still on the stack,
     * rolls them back (the last one first), then rolls back this transaction, and throws {@code LQL-4061}.
     *
     * @throws IllegalStateException {@code LQL-4061} after the clean-up, if handles opened later were still open
     */
    private void takeFromStack() {
        Deque<SpringTxControl> open = OPEN.get();
        if (open == null || !open.contains(this)) return;
        if (open.peek() == this) {
            open.pop();
            if (open.isEmpty()) OPEN.remove();
            return;
        }
        IllegalStateException order = new IllegalStateException(LqlMessage.TX_CLOSE_ORDER.format());
        while (open.peek() != this) {
            SpringTxControl later = open.pop();
            later.ended = true;
            rollback(later, order);
        }
        open.pop();
        if (open.isEmpty()) OPEN.remove();
        ended = true;
        rollback(this, order);
        throw order;
    }

    /**
     * Rolls back a transaction during the clean-up; a failure is added to the order error. Spring removes the
     * transaction's resources from the thread also when the rollback fails.
     *
     * @param control the transaction
     * @param order   the {@code LQL-4061} error that will be thrown
     */
    private static void rollback(SpringTxControl control, IllegalStateException order) {
        try {
            if (!control.status.isCompleted()) control.manager.rollback(control.status);
        } catch (RuntimeException | Error e) {
            order.addSuppressed(e);
        }
    }
}
