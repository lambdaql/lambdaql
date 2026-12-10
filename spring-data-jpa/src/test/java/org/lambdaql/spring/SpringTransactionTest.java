package org.lambdaql.spring;

import com.zaxxer.hikari.HikariDataSource;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.lambdaql.query.Isolation;
import org.lambdaql.query.QueryBuilder;
import org.lambdaql.query.SelectQuery;
import org.lambdaql.query.TxOptions;
import org.lambdaql.query.TxQueryBuilder;
import org.lambdaql.spring.boot.LambdaQlAutoConfiguration;
import org.lambdaql.spring.sample.Member;
import org.lambdaql.spring.sample.MemberRepository;
import org.lambdaql.spring.sample.SampleApplication;
import org.lambdaql.spring.sample.Team;
import org.lambdaql.spring.sample.TeamRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.EntityManagerProxy;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.NestedTestConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.UnexpectedRollbackException;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Spring mode of {@code QueryBuilder.begin()} (ROADMAP D88 8.2): the {@code QueryBuilder} bean of the
 * auto-configuration starts a Spring REQUIRES_NEW transaction with the {@code PlatformTransactionManager}, so the
 * handle's lambdaQL queries, Spring Data repositories and {@code @Transactional(REQUIRED)} code all run in it.
 * <p>
 * The handle is tied to the thread that opened it, and the handles of a thread must be closed in reverse order.
 * After any of these tests no Spring transaction resource is left on the thread.
 */
@SpringBootTest(classes = SampleApplication.class)
@ActiveProfiles("test")
class SpringTransactionTest {

    @Autowired
    private QueryBuilder qb;
    @Autowired
    private MemberRepository members;
    @Autowired
    private TeamRepository teams;
    // by name: the nested context with two transaction managers injects the fields of this class too
    @Autowired
    @Qualifier("transactionManager")
    private PlatformTransactionManager txManager;
    @Autowired
    private EntityManagerFactory emf;
    @Autowired
    private DataSource dataSource;

    @BeforeEach
    void seed() {
        members.deleteAll();
        teams.deleteAll();
        Team a = teams.save(new Team("A"));
        Team b = teams.save(new Team("B"));
        members.save(new Member("Kim", true, 3, a));
        members.save(new Member("Lee", true, 5, b));
        members.save(new Member("Park", false, null, a));
        members.save(new Member("Choi", true, 1, null));
    }

    // ------------------------------------------------------------------ Spring mode, repositories

    @Test
    void autoConfiguredBuilderIsSpringMode() {
        assertInstanceOf(SpringQueryBuilder.class, qb);
    }

    @Test
    void springBeginCommitsWithRepository() {
        // @start region="tx-spring"
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            // a Spring Data repository joins the transaction of the handle
            members.save(new Member("Yoon", true, 2, null));
            tx.commit();
        }
        // @end
        assertEquals(9, grade("Kim"));
        assertTrue(members.byName("Yoon").isPresent());
        assertNoSpringTransaction();
    }

    @Test
    void springCloseRollsBackRepositoryToo() {
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            members.save(new Member("Yoon", true, 2, null));
            // the lambdaQL update and the repository insert are seen in the same transaction
            assertEquals(5, tx.from(Member.class).count());
        }
        assertEquals(3, grade("Kim"));
        assertFalse(members.byName("Yoon").isPresent());
        assertNoSpringTransaction();
    }

    @Test
    void entityManagerIsTransactionTarget() {
        try (TxQueryBuilder tx = qb.begin()) {
            EntityManager em = tx.entityManager();
            // the entity manager of the transaction, not the shared proxy
            assertFalse(em instanceof EntityManagerProxy);
            assertSame(EntityManagerFactoryUtils.getTransactionalEntityManager(emf), em);
            Member kim = tx.from(Member.class).where(m -> m.getName().equals("Kim")).one().orElseThrow();
            assertTrue(em.contains(kim));
            assertTrue(em.isJoinedToTransaction());
        }
    }

    @Test
    void requiresNewSurvivesOuterRollback() {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            EntityManager outer = EntityManagerFactoryUtils.getTransactionalEntityManager(emf);
            try (TxQueryBuilder tx = qb.begin()) {
                assertNotSame(outer, tx.entityManager());           // the outer transaction is suspended
                tx.update(Member.class).set(m -> m.setGrade(77)).where(m -> m.getName().equals("Kim")).execute();
                tx.commit();
            }
            // the outer transaction is resumed
            assertSame(outer, EntityManagerFactoryUtils.getTransactionalEntityManager(emf));
            qb.update(Member.class).set(m -> m.setGrade(88)).where(m -> m.getName().equals("Lee")).execute();
            status.setRollbackOnly();
        });
        assertEquals(77, grade("Kim"));
        assertEquals(5, grade("Lee"));
        assertNoSpringTransaction();
    }

    /**
     * Open-in-view (measured, D88 8.2): with an entity manager bound to the thread and no transaction, Spring's
     * {@code JpaTransactionManager} runs the REQUIRES_NEW transaction on the open-in-view entity manager. The handle
     * shares the request's persistence context, and its commit also flushes an entity changed before it was opened.
     * The binding is made the same way {@code OpenEntityManagerInViewInterceptor} makes it.
     */
    @Test
    void openInViewSharesPersistenceContext() {
        EntityManager osiv = emf.createEntityManager();
        TransactionSynchronizationManager.bindResource(emf, new EntityManagerHolder(osiv));
        try {
            Member lee = qb.from(Member.class).where(m -> m.getName().equals("Lee")).one().orElseThrow();
            assertTrue(osiv.contains(lee));
            lee.setGrade(42);                                       // changed outside any transaction
            try (TxQueryBuilder tx = qb.begin()) {
                assertSame(osiv, tx.entityManager());
                Member kim = tx.from(Member.class).where(m -> m.getName().equals("Kim")).one().orElseThrow();
                assertTrue(osiv.contains(kim));
                kim.setGrade(43);
                tx.commit();
            }
            // the open-in-view entity manager stays open and bound
            assertTrue(osiv.isOpen());
            assertSame(osiv, EntityManagerFactoryUtils.getTransactionalEntityManager(emf));
        } finally {
            TransactionSynchronizationManager.unbindResource(emf);
            osiv.close();
        }
        assertEquals(43, grade("Kim"));
        assertEquals(42, grade("Lee"));                              // flushed by the handle's commit
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ callbacks

    @Test
    void transactionCallbackUsesSpringMode() {
        long seen = qb.transaction(tx -> {
            members.save(new Member("Yoon", true, 2, null));
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            return tx.from(Member.class).count();
        });
        assertEquals(5, seen);
        assertEquals(9, grade("Kim"));
        assertTrue(members.byName("Yoon").isPresent());

        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> qb.runTransaction(tx -> {
            members.save(new Member("Seo", true, 2, null));
            tx.update(Member.class).set(m -> m.setGrade(10)).where(m -> m.getName().equals("Kim")).execute();
            throw new IllegalArgumentException("stop");
        }));
        assertEquals("stop", failure.getMessage());
        assertEquals(9, grade("Kim"));
        assertFalse(members.byName("Seo").isPresent());
        assertNoSpringTransaction();
    }

    @Test
    void springCallbackRollbackInsideSkipsCommit() {
        int changed = qb.transaction(tx -> {
            int n = tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            members.save(new Member("Yoon", true, 2, null));
            tx.rollback();
            return n;
        });
        assertEquals(1, changed);
        assertEquals(3, grade("Kim"));
        assertFalse(members.byName("Yoon").isPresent());
        assertNoSpringTransaction();
    }

    /**
     * Rollback-only (measured): a participant ({@code REQUIRED}) marks the handle's transaction rollback-only. The
     * callback still commits, and Spring rolls back and throws {@code UnexpectedRollbackException}, as with
     * {@code TransactionTemplate}.
     */
    @Test
    void rollbackOnlyParticipantRollsBackOnCommit() {
        UnexpectedRollbackException e = assertThrows(UnexpectedRollbackException.class, () -> qb.runTransaction(tx -> {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            new TransactionTemplate(txManager).executeWithoutResult(status -> {
                members.save(new Member("Yoon", true, 2, null));
                status.setRollbackOnly();
            });
        }));
        assertTrue(e.getMessage().contains("rollback-only"), e.getMessage());
        assertEquals(3, grade("Kim"));
        assertFalse(members.byName("Yoon").isPresent());
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ queries inside and after the handle

    @Test
    void collectionFetchInsideSpringHandle() {
        try (TxQueryBuilder tx = qb.begin()) {
            SqlCapture.start();
            List<Team> found = tx.from(Team.class).fetch(t -> t.getMembers()).toList();
            List<String> sql = SqlCapture.stop();
            assertEquals(2, sql.size(), "the main query and one query for the members: " + sql);
            EntityManager em = tx.entityManager();
            assertEquals(2, found.size());
            for (Team t : found) {
                assertTrue(em.contains(t), t.getName());
                assertTrue(Hibernate.isInitialized(t.getMembers()), t.getName());
                for (Member m : t.getMembers()) assertTrue(em.contains(m), m.getName());
            }
            assertEquals(3, found.stream().mapToInt(t -> t.getMembers().size()).sum());
            tx.commit();
        }
    }

    @Test
    void queryAfterSpringHandleEndsFails() {
        SelectQuery<Member> query;
        try (TxQueryBuilder tx = qb.begin()) {
            query = tx.from(Member.class).where(m -> m.getName().equals("Kim"));
            tx.commit();
        }
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, query::toList));
        // also when Spring has resumed an outer transaction: the query never runs in it
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            SelectQuery<Member> inner;
            try (TxQueryBuilder tx = qb.begin()) {
                inner = tx.from(Member.class).where(m -> m.getName().equals("Kim"));
            }
            assertCode("LQL-4057", assertThrows(IllegalStateException.class, inner::count));
        });
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ threads and close order

    @Test
    void wrongThreadQueryFails() throws Exception {
        try (TxQueryBuilder tx = qb.begin()) {
            SelectQuery<Member> built = tx.from(Member.class);
            assertCode("LQL-4060", onOtherThread(() -> tx.from(Member.class)));
            assertCode("LQL-4060", onOtherThread(tx::entityManager));
            assertCode("LQL-4060", onOtherThread(tx::commit));
            // a query object built on the opening thread is checked when it runs, too
            assertCode("LQL-4060", onOtherThread(built::toList));
            // the handle is still usable on its own thread
            assertEquals(4, tx.from(Member.class).count());
            tx.commit();
        }
        assertNoSpringTransaction();
    }

    @Test
    void wrongThreadCloseFails() throws Exception {
        TxQueryBuilder tx = qb.begin();
        try {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            assertCode("LQL-4060", onOtherThread(tx::close));
            assertEquals(1, tx.from(Member.class).where(m -> m.getGrade() == 9).count());
        } finally {
            tx.close();                                             // the opening thread rolls back and cleans up
        }
        assertEquals(3, grade("Kim"));
        assertNoSpringTransaction();
    }

    @Test
    void outOfOrderCloseCleansInnerFirst() {
        // by primary key: the two handles are two open transactions, and on MySQL and MariaDB (REPEATABLE READ) an
        // update by a column without an index locks every row it reads, so the second update would wait for the first
        long kim = members.byName("Kim").orElseThrow().getId();
        long lee = members.byName("Lee").orElseThrow().getId();
        TxQueryBuilder h1 = qb.begin();
        h1.update(Member.class).set(m -> m.setGrade(11)).where(m -> m.getId() == kim).execute();
        TxQueryBuilder h2 = qb.begin();
        h2.update(Member.class).set(m -> m.setGrade(22)).where(m -> m.getId() == lee).execute();

        assertCode("LQL-4061", assertThrows(IllegalStateException.class, h1::close));
        // the inner handle was rolled back and cleaned up first
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, () -> h2.from(Member.class)));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, h2::commit));
        h2.close();                                                 // does nothing now
        h1.close();
        assertNoSpringTransaction();
        assertEquals(3, grade("Kim"));
        assertEquals(5, grade("Lee"));

        // the thread is clean: the next handle works as usual
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(12)).where(m -> m.getName().equals("Kim")).execute();
            tx.commit();
        }
        assertEquals(12, grade("Kim"));
        assertNoSpringTransaction();
    }

    @Test
    void outOfOrderCommitFailsThenCloseUnwinds() {
        TxQueryBuilder h1 = qb.begin();
        h1.update(Member.class).set(m -> m.setGrade(11)).where(m -> m.getName().equals("Kim")).execute();
        TxQueryBuilder h2 = qb.begin();
        // h1 is not the current transaction: commit and rollback fail and change nothing
        assertCode("LQL-4063", assertThrows(IllegalStateException.class, h1::commit));
        assertCode("LQL-4063", assertThrows(IllegalStateException.class, h1::rollback));
        // close still unwinds: h2 first, then h1
        assertCode("LQL-4061", assertThrows(IllegalStateException.class, h1::close));
        assertCode("LQL-4057", assertThrows(IllegalStateException.class, h2::rollback));
        h2.close();
        assertNoSpringTransaction();
        assertEquals(3, grade("Kim"));
    }

    // ------------------------------------------------------------------ the handle must be the current transaction

    @Test
    void outerHandleFailsWhileInnerHandleOpen() {
        try (TxQueryBuilder h1 = qb.begin()) {
            SelectQuery<Member> built = h1.from(Member.class).where(m -> m.getName().equals("Kim"));
            try (TxQueryBuilder h2 = qb.begin()) {
                // without the check, these would run in h2's transaction and be rolled back with it
                assertCode("LQL-4063", assertThrows(IllegalStateException.class, () -> h1.update(Member.class)));
                assertCode("LQL-4063", assertThrows(IllegalStateException.class, built::toList));
                assertCode("LQL-4063", assertThrows(IllegalStateException.class, h1::entityManager));
                assertCode("LQL-4063", assertThrows(IllegalStateException.class, h1::commit));
                h2.from(Member.class).count();
            }
            // h2 is closed: h1 is the current transaction again
            assertEquals(1, built.toList().size());
            h1.update(Member.class).set(m -> m.setGrade(11)).where(m -> m.getName().equals("Kim")).execute();
            h1.commit();
        }
        assertEquals(11, grade("Kim"));
        assertNoSpringTransaction();
    }

    @Test
    void outerHandleFailsInsideSpringTransaction() {
        try (TxQueryBuilder tx = qb.begin()) {
            TransactionTemplate requiresNew = new TransactionTemplate(txManager);
            requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            requiresNew.executeWithoutResult(status -> assertCode("LQL-4063", assertThrows(IllegalStateException.class,
                    () -> tx.update(Member.class).set(m -> m.setGrade(11)).where(m -> m.getName().equals("Kim")).execute())));
            TransactionTemplate notSupported = new TransactionTemplate(txManager);
            notSupported.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
            notSupported.executeWithoutResult(status -> assertCode("LQL-4063",
                    assertThrows(IllegalStateException.class, () -> tx.from(Member.class).count())));
            // code that joins the handle's transaction (REQUIRED) may use the handle
            new TransactionTemplate(txManager).executeWithoutResult(status ->
                    tx.update(Member.class).set(m -> m.setGrade(12)).where(m -> m.getName().equals("Kim")).execute());
            tx.commit();
        }
        assertEquals(12, grade("Kim"));
        assertNoSpringTransaction();
    }

    /**
     * A Spring transaction started with Spring's API inside a handle must end before the handle is closed. This pins
     * the measured result of closing the handle first: {@code close()} does not fail, but it also unbinds the inner
     * transaction's resources from the thread, so the inner commit fails and the inner entity manager keeps its
     * connection. lambdaQL does not check this case (no clean-up keeps both transactions right).
     */
    @Test
    void closeWithOpenInnerSpringTransaction() {
        TxQueryBuilder h1 = qb.begin();
        TransactionStatus inner = txManager.getTransaction(
                new DefaultTransactionDefinition(TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        EntityManager innerEm = EntityManagerFactoryUtils.getTransactionalEntityManager(emf);
        try {
            assertDoesNotThrow(h1::close);
            assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty(), "the inner resources are unbound");
            assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
            IllegalStateException commit = assertThrows(IllegalStateException.class, () -> txManager.commit(inner));
            assertTrue(commit.getMessage().startsWith("No value for key"), commit.toString());
            assertEquals(1, activeConnections(), "the inner entity manager keeps its connection");
        } finally {
            // the test cleans up what the misuse left: the inner entity manager and anything left on the thread
            if (innerEm.isOpen()) {
                if (innerEm.getTransaction().isActive()) innerEm.getTransaction().rollback();
                innerEm.close();
            }
            TransactionSynchronizationManager.getResourceMap().keySet()
                    .forEach(TransactionSynchronizationManager::unbindResourceIfPossible);
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.clearSynchronization();
            }
            TransactionSynchronizationManager.clear();
        }
        assertEquals(0, activeConnections());
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ transaction manager of the unit

    /**
     * The {@code @Primary} transaction manager does not manage the builder's persistence unit: a
     * {@code DataSourceTransactionManager} next to the {@code JpaTransactionManager}, in a bean factory of their own (no
     * extra application context). {@code begin()} rolls back the transaction it started and fails with
     * {@code LQL-4064}; nothing stays on the thread and no connection is kept.
     */
    @Test
    void unmanagedUnitFails() {
        DefaultListableBeanFactory managers = new DefaultListableBeanFactory();
        RootBeanDefinition jdbc = new RootBeanDefinition(DataSourceTransactionManager.class,
                () -> new DataSourceTransactionManager(dataSource));
        jdbc.setPrimary(true);
        managers.registerBeanDefinition("jdbcTransactionManager", jdbc);
        managers.registerSingleton("transactionManager", txManager);
        EntityManager shared = SharedEntityManagerCreator.createSharedEntityManager(emf);
        QueryBuilder builder = new SpringQueryBuilder(shared, managers.getBeanProvider(PlatformTransactionManager.class));
        assertInstanceOf(DataSourceTransactionManager.class,
                managers.getBeanProvider(PlatformTransactionManager.class).getIfUnique());

        assertCode("LQL-4064", assertThrows(IllegalStateException.class, builder::begin));
        assertCode("LQL-4064", assertThrows(IllegalStateException.class, () -> builder.runTransaction(tx -> {
        })));
        assertNoSpringTransaction();
        assertEquals(0, activeConnections());

        // the same with the manager given to the builder
        QueryBuilder given = new SpringQueryBuilder(shared, new DataSourceTransactionManager(dataSource));
        assertCode("LQL-4064", assertThrows(IllegalStateException.class, given::begin));
        assertNoSpringTransaction();
        assertEquals(0, activeConnections());
    }

    /** A builder given its unit's own transaction manager uses it, whatever the {@code @Primary} one is. */
    @Test
    void builderWithItsUnitsManager() {
        QueryBuilder builder = new SpringQueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf), txManager);
        try (TxQueryBuilder tx = builder.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
            members.save(new Member("Yoon", true, 2, null));
            tx.commit();
        }
        assertEquals(9, grade("Kim"));
        assertTrue(members.byName("Yoon").isPresent());
        try (TxQueryBuilder tx = builder.begin()) {
            tx.update(Member.class).set(m -> m.setGrade(1)).where(m -> m.getName().equals("Kim")).execute();
        }
        assertEquals(9, grade("Kim"));
        assertNoSpringTransaction();
        assertEquals(0, activeConnections());
    }

    /**
     * The auto-configuration's builder method called outside Spring (no bean factory was set): the builder has no
     * transaction manager, so its queries work and {@code begin()} fails with {@code LQL-4062}.
     */
    @Test
    void autoConfigurationOutsideSpring() {
        QueryBuilder builder = new LambdaQlAutoConfiguration().lambdaQlQueryBuilder(emf);
        assertInstanceOf(SpringQueryBuilder.class, builder);
        assertEquals(4, builder.from(Member.class).count());
        assertCode("LQL-4062", assertThrows(IllegalStateException.class, builder::begin));
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ options

    @Test
    void isolationWithJpaTransactionManager() {
        int defaultLevel = defaultIsolation();
        Isolation target = otherLevel(defaultLevel);
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().isolation(target))) {
            assertEquals(target.jdbcLevel(), isolationOf(tx.entityManager()));
            assertEquals(4, tx.from(Member.class).count());        // the first read fixes the snapshot
            inOtherTransaction(em -> em.persist(new Member("Other", true, 1, null)));
            // READ_COMMITTED sees the committed row; SERIALIZABLE keeps reading the snapshot
            long expected = target == Isolation.READ_COMMITTED ? 5 : 4;
            assertEquals(expected, tx.from(Member.class).count(), "default " + defaultLevel + ", handle " + target);
            tx.commit();
        }
        assertNoSpringTransaction();
    }

    @Test
    void readOnlySpringRejectsDml() {
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
            assertEquals(4, tx.from(Member.class).count());
            assertCode("LQL-4058", assertThrows(IllegalStateException.class, () ->
                    tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute()));
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            tx.commit();
        }
        assertEquals(3, grade("Kim"));
        assertNoSpringTransaction();
    }

    // ------------------------------------------------------------------ other contexts

    /** Two transaction managers, none of them {@code @Primary}: Spring mode cannot choose. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {SampleApplication.class, TwoTransactionManagers.class})
    @ActiveProfiles("test")
    class NoUniqueTransactionManager {

        @Autowired
        private QueryBuilder builder;

        @Test
        void noUniqueTransactionManagerFails() {
            assertInstanceOf(SpringQueryBuilder.class, builder);
            assertCode("LQL-4062", assertThrows(IllegalStateException.class, builder::begin));
            assertCode("LQL-4062", assertThrows(IllegalStateException.class, () -> builder.runTransaction(tx -> {
            })));
            assertNoSpringTransaction();
        }
    }

    /** A {@code QueryBuilder} bean of the user: the auto-configuration steps back, and {@code begin()} is local. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {SampleApplication.class, UserQueryBuilder.class})
    @ActiveProfiles("test")
    class UserDefinedBuilder {

        @Autowired
        private QueryBuilder builder;
        @Autowired
        private MemberRepository repository;

        @Test
        void userDefinedBuilderIsLocalMode() {
            assertFalse(builder instanceof SpringQueryBuilder);
            long kim = repository.byName("Kim").orElseThrow().getId();
            try (TxQueryBuilder tx = builder.begin()) {
                // a new session with a local transaction: nothing is bound to the thread
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                assertFalse(tx.entityManager() instanceof EntityManagerProxy);
                assertInstanceOf(Session.class, tx.entityManager());
                // by primary key: the repository's insert below is another transaction, and on MySQL and MariaDB
                // (REPEATABLE READ) an update by a column without an index locks every row and gap it reads
                tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getId() == kim).execute();
                // the repository does not join the handle: it commits by itself
                repository.save(new Member("Yoon", true, 2, null));
            }
            assertTrue(repository.byName("Yoon").isPresent());
            assertEquals(3, repository.byName("Kim").orElseThrow().getGrade());
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class TwoTransactionManagers {

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory emf) {
            return new JpaTransactionManager(emf);
        }

        @Bean
        PlatformTransactionManager otherTransactionManager(EntityManagerFactory emf) {
            return new JpaTransactionManager(emf);
        }
    }

    /** Two transaction managers, one of them {@code @Primary}: Spring mode uses that one. */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {SampleApplication.class, PrimaryTransactionManager.class})
    @ActiveProfiles("test")
    class PrimaryManager {

        @Autowired
        private QueryBuilder builder;
        @Autowired
        private PrimaryTransactionManager managers;

        @Test
        void primaryTransactionManagerIsUsed() {
            // the repositories use the bean named "transactionManager" (the other one), so count from here
            int primaryBefore = managers.primary.begun.get();
            int otherBefore = managers.other.begun.get();
            try (TxQueryBuilder tx = builder.begin()) {
                tx.update(Member.class).set(m -> m.setGrade(9)).where(m -> m.getName().equals("Kim")).execute();
                tx.commit();
            }
            assertEquals(1, managers.primary.begun.get() - primaryBefore);
            assertEquals(0, managers.other.begun.get() - otherBefore);
            assertEquals(9, grade("Kim"));
            assertNoSpringTransaction();
        }
    }

    /**
     * Isolation level restore (measured): the context's data source hands out one physical connection again and
     * again, with no pool that resets a changed level. After a Spring-mode handle with another level, the next
     * transaction on that connection must see the default level again.
     */
    @Nested
    @NestedTestConfiguration(NestedTestConfiguration.EnclosingConfiguration.OVERRIDE)
    @SpringBootTest(classes = {SampleApplication.class, SingleConnection.class})
    @ActiveProfiles("test")
    class IsolationRestore {

        @Autowired
        private QueryBuilder builder;
        @Autowired
        private DataSource single;
        @Autowired
        @Qualifier("transactionManager")
        private PlatformTransactionManager manager;
        @Autowired
        private EntityManagerFactory factory;

        @Test
        void isolationRestoredAfterSpringHandle() throws SQLException {
            Connection physical = single.getConnection();          // the one connection; closing it does nothing
            int defaultLevel = physical.getTransactionIsolation();
            Isolation target = otherLevel(defaultLevel);
            try (TxQueryBuilder tx = builder.begin(TxOptions.of().isolation(target))) {
                assertEquals(target.jdbcLevel(), isolationOf(tx.entityManager()));
                assertEquals(target.jdbcLevel(), physical.getTransactionIsolation());
                tx.commit();
            }
            assertEquals(defaultLevel, physical.getTransactionIsolation(), "after commit");
            // close without commit: rolled back, then restored
            try (TxQueryBuilder tx = builder.begin(TxOptions.of().isolation(target))) {
                assertEquals(target.jdbcLevel(), physical.getTransactionIsolation());
            }
            assertEquals(defaultLevel, physical.getTransactionIsolation(), "after close");
            // the next transaction on the same connection has the default level
            int next = new TransactionTemplate(manager).execute(status ->
                    isolationOf(EntityManagerFactoryUtils.getTransactionalEntityManager(factory)));
            assertEquals(defaultLevel, next);
            assertNoSpringTransaction();
        }
    }

    /** Two JPA transaction managers; the second one is {@code @Primary}. Each counts the transactions it began. */
    @Configuration(proxyBeanMethods = false)
    static class PrimaryTransactionManager {

        final CountingTransactionManager primary;
        final CountingTransactionManager other;

        PrimaryTransactionManager(EntityManagerFactory emf) {
            primary = new CountingTransactionManager(emf);
            other = new CountingTransactionManager(emf);
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return other;
        }

        @Bean
        @Primary
        PlatformTransactionManager primaryTransactionManager() {
            return primary;
        }
    }

    /** A JPA transaction manager that counts the transactions it began. */
    static class CountingTransactionManager extends JpaTransactionManager {

        final AtomicInteger begun = new AtomicInteger();

        CountingTransactionManager(EntityManagerFactory emf) {
            super(emf);
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            begun.incrementAndGet();
            super.doBegin(transaction, definition);
        }
    }

    /**
     * A data source with one physical connection, made from the {@code spring.datasource} properties (no pool, so a
     * changed isolation level is not reset by a pool).
     */
    @Configuration(proxyBeanMethods = false)
    static class SingleConnection {

        @Bean(destroyMethod = "destroy")
        SingleConnectionDataSource dataSource(Environment env) {
            SingleConnectionDataSource ds = new SingleConnectionDataSource(env.getRequiredProperty("spring.datasource.url"),
                    env.getProperty("spring.datasource.username", "sa"), env.getProperty("spring.datasource.password", ""),
                    true);
            ds.setDriverClassName(env.getRequiredProperty("spring.datasource.driver-class-name"));
            return ds;
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class UserQueryBuilder {

        @Bean
        QueryBuilder userQueryBuilder(EntityManagerFactory emf) {
            return new QueryBuilder(SharedEntityManagerCreator.createSharedEntityManager(emf));
        }
    }

    // ------------------------------------------------------------------ helpers

    private int grade(String name) {
        Integer grade = members.byName(name).orElseThrow().getGrade();
        return grade == null ? -1 : grade;
    }

    /** Nothing of a Spring transaction is left on the thread. */
    private static void assertNoSpringTransaction() {
        assertTrue(TransactionSynchronizationManager.getResourceMap().isEmpty(),
                TransactionSynchronizationManager.getResourceMap().toString());
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        assertFalse(TransactionSynchronizationManager.isSynchronizationActive());
    }

    private static void assertCode(String code, Throwable e) {
        assertTrue(e.getMessage() != null && e.getMessage().startsWith("[" + code + "]"), code + " expected: " + e);
    }

    /** Runs work on a new thread and returns what it threw, or fails if it threw nothing. */
    private static Throwable onOtherThread(ThrowingRunnable work) throws InterruptedException {
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                work.run();
            } catch (Throwable e) {
                thrown.set(e);
            }
        });
        t.start();
        t.join();
        Throwable e = thrown.get();
        if (e == null) throw new AssertionError("no exception on the other thread");
        return e;
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** Runs work in a new entity manager with its own resource-local transaction, apart from Spring, and commits. */
    private void inOtherTransaction(Consumer<EntityManager> work) {
        EntityManager em = emf.createEntityManager();
        try {
            em.getTransaction().begin();
            work.accept(em);
            em.getTransaction().commit();
        } finally {
            if (em.getTransaction().isActive()) em.getTransaction().rollback();
            em.close();
        }
    }

    /** The connections of the context's pool that are in use now. */
    private int activeConnections() {
        try {
            return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The isolation level of a new connection of the pool. */
    private int defaultIsolation() {
        try (Connection c = dataSource.getConnection()) {
            return c.getTransactionIsolation();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A level other than the default whose effect is visible (design D88 4). */
    private static Isolation otherLevel(int defaultLevel) {
        return defaultLevel == Connection.TRANSACTION_REPEATABLE_READ ? Isolation.READ_COMMITTED : Isolation.SERIALIZABLE;
    }

    /** The isolation level of the connection of an entity manager. */
    private static int isolationOf(EntityManager em) {
        return em.unwrap(Session.class).doReturningWork(Connection::getTransactionIsolation);
    }
}
