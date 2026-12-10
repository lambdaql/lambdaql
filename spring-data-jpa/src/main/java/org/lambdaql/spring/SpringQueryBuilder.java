package org.lambdaql.spring;

import jakarta.persistence.EntityManager;
import org.lambdaql.i18n.LqlMessage;
import org.lambdaql.query.QueryBuilder;
import org.lambdaql.query.TxOptions;
import org.lambdaql.query.TxQueryBuilder;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Objects;

/**
 * A {@link QueryBuilder} whose transaction handles are Spring transactions (the Spring mode, ROADMAP D88 8.2). The
 * {@code QueryBuilder} bean of lambdaQL's Spring Boot auto-configuration is this class; inject it as
 * {@code QueryBuilder}.
 * <p>
 * Its queries run with a Spring shared {@link EntityManager}, so they join the current {@code @Transactional}
 * transaction, as with {@code new QueryBuilder(sharedEntityManager)}. Only {@link #begin(TxOptions)} is different:
 * it starts a Spring {@code REQUIRES_NEW} transaction with the {@link PlatformTransactionManager} of the application
 * context, instead of opening a new session. Inside the handle, lambdaQL queries, Spring Data repositories and
 * {@code @Transactional(REQUIRED)} methods all run in the handle's transaction. A transaction that was running on the
 * thread is suspended until the handle ends. {@code transaction(...)} and {@code runTransaction(...)} use
 * {@code begin(TxOptions)}, so they run in the Spring mode too.
 * <p>
 * Rules of the Spring mode:
 * <ul>
 *   <li>The transaction manager must manage the persistence unit of the shared entity manager. If it does not (a
 *       {@code DataSourceTransactionManager}, or the {@code JpaTransactionManager} of another unit),
 *       {@code begin()} rolls back the transaction it started and fails with {@code LQL-4064}. With more than one
 *       persistence unit, give each builder the transaction manager of its unit
 *       ({@link #SpringQueryBuilder(EntityManager, PlatformTransactionManager)}).</li>
 *   <li>Use the handle only on the thread that opened it: Spring binds the transaction to that thread. On another
 *       thread its methods, and the queries built on it, fail with {@code LQL-4060}. For coroutines or WebFlux, use
 *       the local mode ({@code new QueryBuilder(emf)}).</li>
 *   <li>Use the handle only while its transaction is the current one of the thread. While a transaction started
 *       inside it is running (another handle, {@code @Transactional(REQUIRES_NEW)}, a {@code TransactionTemplate}),
 *       its methods and queries fail with {@code LQL-4063}, so no work runs in the other transaction by mistake.
 *       Code that joins the handle's transaction ({@code REQUIRED}) is fine.</li>
 *   <li>Close the handles of a thread in reverse order (try-with-resources does this). If a handle is closed while a
 *       handle opened after it is still open, lambdaQL rolls back the later handles first, then this one, and throws
 *       {@code LQL-4061}.</li>
 *   <li>With open-in-view and no transaction before the handle, Spring runs the handle's transaction on the
 *       request's entity manager (Spring's own REQUIRES_NEW behavior): the handle shares the request's persistence
 *       context, and its commit also writes the entities changed earlier in the request.</li>
 *   <li>A participant that marks the transaction rollback-only makes the commit roll back, and Spring throws
 *       {@code UnexpectedRollbackException}.</li>
 * </ul>
 * A {@code QueryBuilder} bean that you define yourself, or {@code new QueryBuilder(sharedEntityManager)}, uses the
 * local mode instead.
 *
 * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java">SpringTransactionTest</a>):
 * {@snippet class="org.lambdaql.spring.SpringTransactionTest" region="tx-spring"}
 */
public class SpringQueryBuilder extends QueryBuilder {

    private final EntityManager shared;

    /** The transaction managers to choose from at {@code begin()}, or {@code null} when {@link #manager} is given. */
    private final ObjectProvider<PlatformTransactionManager> transactionManagers;

    /** The transaction manager given to the constructor, or {@code null} to choose one at {@code begin()}. */
    private final PlatformTransactionManager manager;

    /**
     * Creates a Spring-mode builder. The auto-configuration does this; make one yourself only when you do not use
     * the auto-configuration.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java">SpringTransactionTest</a>):
     * {@snippet class="org.lambdaql.spring.SpringTransactionTest" region="tx-spring"}
     *
     * @param shared a Spring shared, transaction-bound entity manager (from {@code SharedEntityManagerCreator}, or
     *               injected with {@code @PersistenceContext}); every query runs with it
     * @param tm     the transaction managers of the application context; {@link #begin(TxOptions)} uses the only one,
     *               or the {@code @Primary} one. It must manage the transactions of {@code shared}'s persistence unit
     *               (if it does not, {@code begin()} fails with {@code LQL-4064}); for another persistence unit use
     *               {@link #SpringQueryBuilder(EntityManager, PlatformTransactionManager)}
     * @throws NullPointerException if an argument is null
     */
    public SpringQueryBuilder(EntityManager shared, ObjectProvider<PlatformTransactionManager> tm) {
        super(Objects.requireNonNull(shared, "shared"));
        this.shared = shared;
        this.transactionManagers = Objects.requireNonNull(tm, "tm");
        this.manager = null;
    }

    /**
     * Creates a Spring-mode builder whose {@link #begin(TxOptions)} always uses the given transaction manager. Use it
     * when the application has more than one persistence unit: the {@code @Primary} transaction manager manages only
     * one of them, so give the builder of each other unit that unit's own transaction manager.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/ManualJavaSpringTest.java">ManualJavaSpringTest</a>):
     * {@snippet class="org.lambdaql.spring.ManualJavaSpringTest" region="second-unit-query-builder"}
     *
     * @param shared a Spring shared, transaction-bound entity manager of the persistence unit (from
     *               {@code SharedEntityManagerCreator}, or injected with {@code @PersistenceContext}); every query
     *               runs with it
     * @param tm     the transaction manager of the same persistence unit (for example its {@code JpaTransactionManager});
     *               if it does not manage that unit, {@code begin()} fails with {@code LQL-4064}
     * @throws NullPointerException if an argument is null
     */
    public SpringQueryBuilder(EntityManager shared, PlatformTransactionManager tm) {
        super(Objects.requireNonNull(shared, "shared"));
        this.shared = shared;
        this.transactionManagers = null;
        this.manager = Objects.requireNonNull(tm, "tm");
    }

    /**
     * Opens a transaction handle that runs a Spring {@code REQUIRES_NEW} transaction (ROADMAP D88 8.2). The isolation
     * level is passed to the transaction definition ({@code setIsolationLevel}); read-only sets
     * {@code setReadOnly(true)}. Applying the level is left to the transaction manager: {@code JpaTransactionManager}
     * sets it on the connection and puts it back at the end; {@code JtaTransactionManager} rejects it by default
     * ({@code InvalidIsolationLevelException}). An error of the transaction manager is passed on as is.
     * <p>
     * The handle's queries run with the shared entity manager, which uses the handle's transaction while the handle is
     * in progress. In a read-only transaction, UPDATE, INSERT, DELETE and upsert fail with {@code LQL-4058} before any
     * SQL is sent.
     *
     * <p>Example (from the test <a href="https://github.com/lambdaql/lambdaql/blob/main/spring-data-jpa/src/test/java/org/lambdaql/spring/SpringTransactionTest.java">SpringTransactionTest</a>):
     * {@snippet class="org.lambdaql.spring.SpringTransactionTest" region="tx-spring"}
     *
     * @param options the isolation level and read-only; {@link TxOptions#of()} for the defaults
     * @return the handle, in progress; use it only on this thread
     * @throws NullPointerException  if {@code options} is null
     * @throws IllegalStateException {@code LQL-4062} if no transaction manager was given and the application context
     *                               has none, or more than one and none is {@code @Primary}; {@code LQL-4064} if the
     *                               transaction manager does not manage the shared entity manager's persistence unit
     *                               (the started transaction is rolled back first)
     */
    @Override
    public TxQueryBuilder begin(TxOptions options) {
        Objects.requireNonNull(options, "options");
        PlatformTransactionManager manager = this.manager != null ? this.manager : transactionManagers.getIfUnique();
        if (manager == null) throw new IllegalStateException(LqlMessage.TX_NO_TRANSACTION_MANAGER.format());
        SpringTxControl control = SpringTxControl.begin(manager, options, shared);
        try {
            return newTransaction(shared, control, options);
        } catch (RuntimeException | Error e) {
            try {
                control.rollback();
            } catch (RuntimeException | Error cleanup) {
                e.addSuppressed(cleanup);
            }
            throw e;
        }
    }
}
