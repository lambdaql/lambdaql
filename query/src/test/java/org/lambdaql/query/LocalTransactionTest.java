package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.FlushMode;
import org.hibernate.Hibernate;
import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.cfg.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.lambdaql.query.By.asc;

/**
 * The local mode of {@code QueryBuilder.begin()} (ROADMAP D88 8.1): every handle opens a new session with its own
 * local transaction, keeps one connection until it is closed, applies the isolation level before the transaction
 * starts and puts it back before the connection goes back to the pool.
 * <p>
 * The isolation tests run on every database ({@code -Dlql.db}). A level is judged by what the handle sees of a row
 * that another connection commits (design D88 4): a database whose default is {@code REPEATABLE_READ} is opened with
 * {@code READ_COMMITTED} (the new row becomes visible), the others with {@code SERIALIZABLE} (it stays invisible).
 */
@SpringBootTest(classes = LocalTransactionTest.Context.class)
@ActiveProfiles("test")
class LocalTransactionTest {

    @Autowired
    private EntityManagerFactory emf;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    private QueryBuilder qb;

    @BeforeEach
    void seed() {
        qb = new QueryBuilder(emf);
        inOtherTransaction(em -> {
            for (String e : List.of("Item", "Order", "Customer", "Archive", "VOrder", "IdOrder")) {
                em.createQuery("delete from " + e).executeUpdate();
            }
            for (int i = 1; i <= 3; i++) {
                Order o = new Order();
                o.setPrice(i * 10);
                o.setStatus((short) i);
                o.setActive(true);
                em.persist(o);
            }
        });
    }

    // ------------------------------------------------------------------ commit, rollback, new session

    @Test
    void beginCommit() {
        // @start region="tx-begin"
        try (TxQueryBuilder tx = qb.begin()) {
            tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
            // the handle sees its own change before the commit
            List<Order> changed = tx.from(Order.class).where(o -> o.getPrice() == 99).toList();
            assertEquals(1, changed.size());
            // JPA calls in the same transaction
            tx.entityManager().persist(new Customer(7, "c7", null));
            tx.commit();
        }
        // @end
        EntityManager other = emf.createEntityManager();
        try {
            assertEquals(1, new QueryBuilder(other).from(Order.class).where(o -> o.getPrice() == 99).count());
            assertEquals("c7", other.find(Customer.class, 7).getName());
        } finally {
            other.close();
        }
    }

    @Test
    void beginCloseRollsBack() {
        try (TxQueryBuilder tx = qb.begin()) {
            assertEquals(1, tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
            assertEquals(1, tx.from(Order.class).where(o -> o.getPrice() == 99).count());
        }   // closed without commit: rolled back
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 99).count());

        // @start region="tx-rollback"
        try (TxQueryBuilder tx = qb.begin()) {
            tx.delete(Order.class).where(o -> o.getStatus() == 2).execute();
            tx.rollback();                  // nothing is deleted
        }
        // @end
        assertEquals(3, qb.from(Order.class).count());
    }

    @Test
    void beginIsNewSession() {
        EntityManager em = emf.createEntityManager();
        try {
            QueryBuilder own = new QueryBuilder(em);
            try (TxQueryBuilder tx = own.begin()) {
                assertNotSame(em, tx.entityManager());
                assertNotSame(em.unwrap(Session.class), tx.entityManager().unwrap(Session.class));
                assertTrue(tx.entityManager().getTransaction().isActive());
                assertFalse(em.getTransaction().isActive());
                tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
                tx.commit();
            }
            assertTrue(em.isOpen(), "the builder's own entity manager stays open");
            assertEquals(1, own.from(Order.class).where(o -> o.getPrice() == 99).count());
        } finally {
            em.close();
        }
    }

    @Test
    void handleSurvivesThreadSwitch() throws Exception {
        Set<Thread> threads = new HashSet<>();
        try (ExecutorService virtual = Executors.newVirtualThreadPerTaskExecutor()) {
            TxQueryBuilder tx = virtual.submit(() -> {
                threads.add(Thread.currentThread());
                return qb.begin();
            }).get();
            try {
                // one after another, each step on a new virtual thread
                long before = virtual.submit(() -> {
                    threads.add(Thread.currentThread());
                    return tx.from(Order.class).count();
                }).get();
                assertEquals(3, before);
                virtual.submit(() -> {
                    threads.add(Thread.currentThread());
                    tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
                    tx.commit();
                    return null;
                }).get();
            } finally {
                tx.close();
            }
        }
        assertEquals(3, threads.size(), "three different virtual threads");
        assertTrue(threads.stream().allMatch(Thread::isVirtual));
        assertEquals(1, qb.from(Order.class).where(o -> o.getPrice() == 99).count());
    }

    // ------------------------------------------------------------------ isolation level

    @Test
    void isolationApplied() {
        int defaultLevel = defaultIsolation();
        Isolation target = otherLevel(defaultLevel);
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().isolation(target))) {
            assertEquals(target.jdbcLevel(), isolationOf(tx.entityManager()));
            assertEquals(3, tx.from(Order.class).count());           // the first read fixes the snapshot
            inOtherTransaction(em -> {
                Order o = new Order();
                o.setPrice(40);
                o.setStatus((short) 4);
                em.persist(o);
            });
            // READ_COMMITTED sees the committed row; SERIALIZABLE keeps reading the snapshot
            long expected = target == Isolation.READ_COMMITTED ? 4 : 3;
            assertEquals(expected, tx.from(Order.class).count(), "default " + defaultLevel + ", handle " + target);
            tx.commit();
        }
    }

    @Test
    void isolationRestoredOnSameConnection() throws SQLException {
        int defaultLevel = defaultIsolation();
        Isolation target = otherLevel(defaultLevel);
        String sessionId;
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().isolation(target))) {
            sessionId = String.valueOf(tx.entityManager().createNativeQuery(sessionIdSql()).getSingleResult());
            assertEquals(target.jdbcLevel(), isolationOf(tx.entityManager()));
            tx.commit();
        }
        // take every connection of the pool: one of them is the connection the handle used
        int poolSize = dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class).getMaximumPoolSize();
        List<Connection> held = new ArrayList<>();
        try {
            Integer level = null;
            for (int i = 0; i < poolSize && level == null; i++) {
                Connection c = dataSource.getConnection();
                held.add(c);
                if (sessionId.equals(sessionId(c))) level = c.getTransactionIsolation();
            }
            assertNotNull(level, "the connection of session " + sessionId + " is back in the pool");
            assertEquals(defaultLevel, level);
        } finally {
            for (Connection c : held) c.close();
        }
    }

    /**
     * The pool of the Spring context (HikariCP) puts a changed isolation level back by itself, so the test above
     * would pass without lambdaQL. Here the session factory gets one physical connection again and again with no
     * reset: the level must be back to the default when the handle is closed, also after a failed commit.
     */
    @Test
    void isolationRestoredWithoutPoolReset() throws SQLException {
        seedCustomers();
        try (Connection pooled = dataSource.getConnection()) {
            Connection physical = pooled.unwrap(Connection.class);
            int defaultLevel = physical.getTransactionIsolation();
            Isolation target = otherLevel(defaultLevel);
            try (SessionFactory factory = sessionFactory(new SingleConnectionDataSource(physical, true))) {
                QueryBuilder single = new QueryBuilder(factory);
                try (TxQueryBuilder tx = single.begin(TxOptions.of().isolation(target))) {
                    assertEquals(target.jdbcLevel(), isolationOf(tx.entityManager()));
                    assertEquals(target.jdbcLevel(), physical.getTransactionIsolation());
                    tx.commit();
                }
                assertEquals(defaultLevel, physical.getTransactionIsolation(), "after commit");
                assertTrue(physical.getAutoCommit(), "after commit");

                try (TxQueryBuilder tx = single.begin(TxOptions.of().isolation(target))) {
                    tx.rollback();
                }
                assertEquals(defaultLevel, physical.getTransactionIsolation(), "after rollback");
                assertTrue(physical.getAutoCommit(), "after rollback");

                // neither commit nor rollback: close() rolls back, then cleans up
                try (TxQueryBuilder tx = single.begin(TxOptions.of().isolation(target))) {
                    assertEquals(target.jdbcLevel(), physical.getTransactionIsolation());
                    assertFalse(physical.getAutoCommit());
                }
                assertEquals(defaultLevel, physical.getTransactionIsolation(), "after close only");
                assertTrue(physical.getAutoCommit(), "after close only");

                // a failed commit: the customer id is taken, so the flush at commit fails
                TxQueryBuilder failing = single.begin(TxOptions.of().isolation(target));
                failing.entityManager().persist(new Customer(1, "taken", null));
                assertThrows(RuntimeException.class, failing::commit);
                failing.close();
                assertEquals(defaultLevel, physical.getTransactionIsolation(), "after a failed commit");
                assertTrue(physical.getAutoCommit());
            } finally {
                if (physical.getTransactionIsolation() != defaultLevel) physical.setTransactionIsolation(defaultLevel);
            }
        }
    }

    /**
     * Closing the handle's entity manager directly is not supported: the session gives its connection back without
     * lambdaQL's restore (the pool's reset is left). Closing the handle after it must still not fail, must not commit,
     * and must not keep a connection.
     */
    @Test
    void handleClosedAfterEntityManagerClosed() {
        TxQueryBuilder tx = qb.begin(TxOptions.of().isolation(otherLevel(defaultIsolation())));
        tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute();
        tx.entityManager().close();
        assertDoesNotThrow(tx::close);
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 99).count(), "not committed");
        assertEquals(0, activeConnections(), "no connection is kept");
    }

    /**
     * A begin that fails gives its connection back: the session is closed before the error is thrown. The failure is
     * an isolation level that the database rejects (Oracle accepts only READ_COMMITTED and SERIALIZABLE). A database
     * that accepts every level skips this test.
     */
    @Test
    void failedBeginReturnsConnection() {
        Isolation rejected = rejectedLevel();
        assumeTrue(rejected != null, "the database accepts every isolation level");
        assertThrows(RuntimeException.class, () -> qb.begin(TxOptions.of().isolation(rejected)));
        assertEquals(0, activeConnections(), "no connection is kept");
        // the pool still works
        try (TxQueryBuilder tx = qb.begin()) {
            assertEquals(3, tx.from(Order.class).count());
        }
        assertEquals(0, activeConnections());
    }

    // ------------------------------------------------------------------ read-only, stream, fetch

    @Test
    void readOnlyQueryWorks() {
        // @start region="tx-read-only"
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
            List<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
            assertEquals(3, rows.size());
            tx.commit();
        }
        // @end
        try (TxQueryBuilder tx = qb.begin(TxOptions.of().readOnly())) {
            Session session = tx.entityManager().unwrap(Session.class);
            assertEquals(FlushMode.MANUAL, session.getHibernateFlushMode());
            List<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toList();
            for (Order o : rows) assertTrue(session.isReadOnly(o));
            rows.getFirst().setPrice(77);                  // a read-only entity is not written
            IllegalStateException dml = assertThrows(IllegalStateException.class,
                    () -> tx.update(Order.class).set(o -> o.setPrice(99)).where(o -> o.getStatus() == 1).execute());
            assertTrue(dml.getMessage().contains("LQL-4058"), dml.getMessage());
            tx.commit();
        }
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 77).count());
    }

    @Test
    void streamInsideHandle() {
        seedCustomers();
        try (TxQueryBuilder tx = qb.begin()) {
            try (Stream<Order> rows = tx.from(Order.class).orderBy(o -> asc(o.getPrice())).toStream()) {
                Iterator<Order> it = rows.iterator();
                Order first = it.next();
                // while the cursor is open: a LAZY association and another query
                assertEquals("c1", first.getCustomer().getName());
                assertEquals(3, tx.from(Customer.class).count());
                int read = 1;
                while (it.hasNext()) {
                    assertNotNull(it.next().getId());
                    read++;
                }
                assertEquals(5, read);
            }
            tx.commit();
        }
    }

    @Test
    void collectionFetchInsideLocalHandle() {
        seedCustomers();
        try (TxQueryBuilder tx = qb.begin()) {
            SqlCapture.start();
            List<Customer> customers = tx.from(Customer.class)
                    .fetch(c -> c.getOrders())
                    .orderBy(c -> asc(c.getId()))
                    .toList();
            List<String> sql = SqlCapture.stop();
            assertEquals(2, sql.size(), "the main query and one query for the orders: " + sql);
            EntityManager em = tx.entityManager();
            for (Customer c : customers) {
                assertTrue(em.contains(c), "customer " + c.getId() + " belongs to the handle");
                assertTrue(Hibernate.isInitialized(c.getOrders()));
                for (Order o : c.getOrders()) assertTrue(em.contains(o), "order " + o.getId() + " belongs to the handle");
            }
            assertEquals(List.of(2, 0, 3), customers.stream().map(c -> c.getOrders().size()).toList());
            tx.commit();
        }
    }

    // ------------------------------------------------------------------ independence, JTA

    @Test
    void independentOfOuterTransaction() {
        EntityManager outer = emf.createEntityManager();
        outer.getTransaction().begin();
        try {
            QueryBuilder outerQb = new QueryBuilder(outer);
            Long firstId = outerQb.from(Order.class).where(o -> o.getStatus() == 1).select(o -> o.getId()).one().orElseThrow();
            // not committed: changed by primary key, so only this row is locked
            outerQb.update(Order.class).set(o -> o.setPrice(77)).where(o -> o.getId() == firstId).execute();
            assertEquals(1, outerQb.from(Order.class).where(o -> o.getPrice() == 77).count());
            try (TxQueryBuilder tx = outerQb.begin()) {
                assertEquals(0, tx.from(Order.class).where(o -> o.getPrice() == 77).count());
                // the handle writes another table: the same row would wait for the outer transaction forever
                tx.entityManager().persist(new Customer(10, "inner", null));
                tx.commit();
            }
        } finally {
            outer.getTransaction().rollback();
            outer.close();
        }
        assertEquals(1, qb.from(Customer.class).where(c -> c.getId() == 10).count(), "the handle committed");
        assertEquals(0, qb.from(Order.class).where(o -> o.getPrice() == 77).count(), "the outer transaction rolled back");
    }

    /**
     * Hibernate lets a JTA persistence unit start a local transaction object too, so {@code begin()} checks the kind of
     * transaction itself. A JTA transaction coordinator is enough for the check; no JTA transaction manager is needed.
     * Without one Hibernate cannot read the JDBC metadata at start, so the dialect is given and nothing connects.
     */
    @Test
    void jtaPersistenceUnitRejected() {
        try (SessionFactory factory = new Configuration()
                .setProperty("hibernate.connection.url", "jdbc:h2:mem:lql-jta-check")
                .setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
                .setProperty("hibernate.boot.allow_jdbc_metadata_access", "false")
                .setProperty("hibernate.transaction.coordinator_class", "jta")
                .buildSessionFactory()) {
            QueryBuilder jta = new QueryBuilder(factory);
            IllegalStateException e = assertThrows(IllegalStateException.class, jta::begin);
            assertTrue(e.getMessage().contains("LQL-4059"), e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Runs work in a new entity manager with its own transaction, and commits it. */
    private void inOtherTransaction(java.util.function.Consumer<EntityManager> work) {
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

    /** Writes 3 customers with 2, 0 and 3 orders (5 orders in all), after the 3 orders of {@link #seed()} are gone. */
    private void seedCustomers() {
        inOtherTransaction(em -> {
            em.createQuery("delete from Order").executeUpdate();
            int[] counts = {2, 0, 3};
            for (int c = 1; c <= 3; c++) {
                Customer customer = new Customer(c, "c" + c, null);
                em.persist(customer);
                for (int k = 1; k <= counts[c - 1]; k++) {
                    Order o = new Order(customer, "p" + c + k);
                    o.setPrice(c * 10 + k);
                    em.persist(o);
                }
            }
        });
    }

    /** The isolation level of a new connection of the pool. */
    private int defaultIsolation() {
        try (Connection c = dataSource.getConnection()) {
            return c.getTransactionIsolation();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The first isolation level that a connection of the pool rejects, tried on one connection of the pool and put
     * back after.
     *
     * @return the level, or {@code null} if the database accepts every level
     */
    private Isolation rejectedLevel() {
        try (Connection c = dataSource.getConnection()) {
            int before = c.getTransactionIsolation();
            try {
                for (Isolation level : Isolation.values()) {
                    try {
                        c.setTransactionIsolation(level.jdbcLevel());
                    } catch (SQLException rejected) {
                        return level;
                    }
                }
                return null;
            } finally {
                c.setTransactionIsolation(before);
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The connections of the Spring context's pool that are in use now. */
    private int activeConnections() {
        try {
            return dataSource.unwrap(com.zaxxer.hikari.HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A level other than the default whose effect is visible (design D88 4). */
    private static Isolation otherLevel(int defaultLevel) {
        return defaultLevel == Connection.TRANSACTION_REPEATABLE_READ ? Isolation.READ_COMMITTED : Isolation.SERIALIZABLE;
    }

    /** The isolation level of the connection of a session. */
    private static int isolationOf(EntityManager em) {
        return em.unwrap(Session.class).doReturningWork(Connection::getTransactionIsolation);
    }

    /** SQL that returns the database session of the connection. */
    private static String sessionIdSql() {
        return switch (System.getProperty("lql.db", "h2").toLowerCase(Locale.ROOT)) {
            case "postgresql" -> "select pg_backend_pid()";
            case "mysql", "mariadb" -> "select connection_id()";
            case "oracle" -> "select sys_context('USERENV','SID') from dual";
            default -> "select session_id()";
        };
    }

    private static String sessionId(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sessionIdSql())) {
            rs.next();
            return rs.getString(1);
        }
    }

    /**
     * A Hibernate session factory of its own on a given data source, with the test entities and the naming strategy of
     * the Spring context (the tables made by the Spring context are used, none are created).
     */
    private SessionFactory sessionFactory(DataSource source) {
        Configuration cfg = new Configuration().addAnnotatedClass(Order.class).addAnnotatedClass(Customer.class);
        cfg.getProperties().put("hibernate.connection.datasource", source);
        String naming = environment.getProperty("spring.jpa.properties.hibernate.physical_naming_strategy");
        if (naming != null) cfg.setProperty("hibernate.physical_naming_strategy", naming);
        return cfg.buildSessionFactory();
    }

    /** Minimal Spring context: the datasource chosen by application-test.yaml and the test entities. */
    @EnableAutoConfiguration
    @AutoConfigurationPackage(basePackages = "org.lambdaql.query")
    static class Context {
    }
}
